package org.floodlight.replay.live

import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.atan
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tan
import org.floodlight.replay.audio.AudioWindow
import org.floodlight.replay.audio.events.FixtureAudioCategory
import org.floodlight.replay.audio.events.FixtureLabelScore
import org.floodlight.replay.audio.events.PersistenceOutcome
import org.floodlight.replay.audio.events.SoundRule
import org.floodlight.replay.audio.events.SyntheticAudioPersistence
import org.floodlight.replay.hazards.HazardSeverity
import org.floodlight.replay.hazards.ObservedTrack
import org.floodlight.replay.hazards.VisionHazards
import org.floodlight.replay.hazards.VisionRules
import org.floodlight.replay.hazards.clockHour
import org.floodlight.replay.pace.Ranger
import org.floodlight.replay.perception.LiveBackends
import org.floodlight.replay.perception.NsAudioWorker
import org.floodlight.replay.perception.PerceptionWorker
import org.floodlight.replay.perception.PerceptionWorker.Status
import org.floodlight.replay.perception.Pcm16Ingress
import org.floodlight.replay.perception.Pcm16Ingress.MappingState
import org.floodlight.replay.terrain.GroundObjectTracker
import org.floodlight.replay.terrain.SyntheticTerrainClassification
import org.floodlight.replay.terrain.SyntheticTerrainKind
import org.floodlight.replay.tracking.Association
import org.floodlight.replay.tracking.BoxSample
import org.floodlight.replay.tracking.Detection
import org.floodlight.replay.tracking.FrameStatus
import org.floodlight.replay.tracking.ReplayTracker
import org.floodlight.replay.vision.Box

/** What the screen shows. Null or old values are reported as unavailable, never as clear. */
data class LiveSnapshot(
    val vision: Status?, val visionAgeMs: Long, val objects: List<String>, val visionMs: Long, val visionFps: Double,
    val issue: FrameIssue?, val cameraStable: Boolean,
    val depth: Status?, val depthAgeMs: Long, val depthMs: Long, val terrain: List<String>,
    val audio: Status?, val audioAgeMs: Long, val audioMs: Long, val sounds: List<String>, val audioRestarts: Int,
    /** Every sample was exactly zero for [LiveSession.SILENT_MS]. Some working microphones do this for a moment in a very quiet room. */
    val silent: Boolean = false,
    val visionFault: Fault? = null, val depthFault: Fault? = null, val audioFault: Fault? = null,
    /** Loudness of the last sound window, 0 for the loudest possible. */
    val soundDb: Int = -120,
    /** Android says that it gives the app only silence. */
    val blocked: Boolean = false,
)

/**
 * Connects borrowed camera and microphone data to the models and the ported hazard rules.
 * Pixels and samples stay in memory and are overwritten after use. Experimental: results are
 * uncertain, and no output here says that a path or crossing is safe.
 */
class LiveSession(
    private val inference: LiveInference,
    private val soundLabels: List<Pair<Int, String>>,
    private val clockNs: () -> Long,
) : AutoCloseable {
    private val lock = Any()
    private val clockMs = { clockNs() / 1_000_000 }
    val stats = Stats()
    private var chosen: LiveAlert? = null // Guarded by lock.
    private val visionThread = Lane("floodlight-detector", 1) { stats.objectsRejected.incrementAndGet(); synchronized(lock) { vision = Status.FAILED } }
    private val depthThread = Lane("floodlight-depth", 1) { stats.depthRejected.incrementAndGet(); synchronized(lock) { depthStatus = Status.FAILED } }
    private val audioThread = Lane("floodlight-sound", 6) { stats.soundRejected.incrementAndGet(); synchronized(lock) { audioStatus = Status.FAILED } }
    private val detector = LiveBackends.detector(clockMs, VISION_AGE_MS, inference::detect)
    private val depth = LiveBackends.depth(clockMs, DEPTH_AGE_MS, inference::depth)
    private var windowDb = -120.0
    private var soundDb = -120 // Guarded by lock.
    private val sound = LiveBackends.audio(clockNs, AUDIO_AGE_MS * 1_000_000) { pcm ->
        var energy = 0.0
        for (x in pcm) energy += x * x
        windowDb = 20 * log10(max(1e-6, sqrt(energy / pcm.size)))
        inference.classify(pcm)
    }
    private val closed = AtomicBoolean()
    @Volatile private var cameraGeneration = -1L
    @Volatile private var audioGeneration = -1L
    @Volatile private var hfov = Double.NaN to Double.NaN
    @Volatile var depthEnabled = true
    /** Set when the pace is known; adds distances in paces to phrases. */
    @Volatile var ranger: Ranger? = null
    @Volatile private var viewV = 55.0
    private class Seen(val label: String, val box: Box, val angle: Double, val distance: String?)
    private var seen: List<Seen> = emptyList()
    private var firstMs = -1L

    // Detector thread only.
    private var visionSource = -1L
    private val tracker = ReplayTracker()
    private val histories = mutableMapOf<Long, ArrayDeque<BoxSample>>()
    private val stability = CameraStability()
    private var rules = VisionHazards()
    @Volatile private var rulesFov = 70.0
    /** On for the phone's own camera, whose pictures always differ a little. */
    @Volatile var watchFrozen = true
    private val copies = FrozenPicture()
    @Volatile private var frozen = false
    @Volatile private var frameMs = -1L
    // Depth thread only.
    private var depthSource = -1L
    private var depthTurn = -1L
    /** Counts restarts of the floor checks; [depthOff] while they are switched off after failures. */
    @Volatile private var depthRun = 0L
    @Volatile private var depthOff = false
    private val terrain = terrainRules()
    private val standing = GroundObjectTracker()
    @Volatile private var nextDepthMs = 0L
    // Sound thread only.
    private var soundSource = -1L
    @Volatile private var blockMs = -1L
    private val ingress = Pcm16Ingress()
    private var baseFrame = -1L
    private var baseNs = -1L
    private var nextFrame = -1L
    private val persistence = SyntheticAudioPersistence(0.35, AUDIO_AGE_MS, rules = SOUND_RULES, kept = 12)
    private var windowNumber = 0L

    // Guarded by lock.
    private val arbiter = AlertArbiter()
    private val fusion = SoundFusion(AUDIO_AGE_MS)
    private var boxes: List<Box> = emptyList()
    private var boxesMs = -1L
    private var vision: Status? = null
    private var visionAt = -1L
    private var visionTook = 0L
    private var objects: List<String> = emptyList()
    private val completions = ArrayDeque<Long>()
    private var issue: FrameIssue? = null
    private var issueSince = -1L
    private var steady = false
    private var depthStatus: Status? = null
    private var depthAt = -1L
    private var depthTook = 0L
    private var terrainText: List<String> = emptyList()
    private var audioStatus: Status? = null
    private var audioAt = -1L
    private var audioTook = 0L
    private var sounds: List<String> = emptyList()
    private var audioRestarts = 0
    private var silent = false
    private var zeroSinceMs = -1L
    @Volatile var microphoneBlocked = false
    private var outputUntilNs = 0L

    fun cameraStart(generation: Long, landscapeHfovDeg: Double, landscapeVfovDeg: Double) {
        hfov = landscapeHfovDeg to landscapeVfovDeg
        cameraGeneration = generation
    }
    fun audioStart(generation: Long) { audioGeneration = generation; synchronized(lock) { audioRestarts = 0 } }

    /** Results already queued for a stopped source are dropped. */
    fun cameraStop() {
        cameraGeneration = -1; frameMs = -1
        synchronized(lock) {
            vision = null; visionAt = -1; objects = emptyList(); seen = emptyList(); firstMs = -1; completions.clear(); issue = null; issueSince = -1; steady = false
            depthStatus = null; depthAt = -1; terrainText = emptyList(); boxes = emptyList(); boxesMs = -1
            // Losing one sense must not drop what the other one already noticed, or an answer.
            arbiter.forget { it !in SOUND_KEYS && !it.startsWith(AlertVoice.ANSWER) }
        }
    }
    fun audioStop() {
        audioGeneration = -1; blockMs = -1
        synchronized(lock) { fusion.clear(); audioStatus = null; audioAt = -1; sounds = emptyList(); silent = false; zeroSinceMs = -1; arbiter.forget { it in SOUND_KEYS } }
    }
    /** Switches only the floor checks. Switching on starts them afresh, and older results are dropped. */
    fun floorChecks(on: Boolean) {
        depthRun++; depthOff = !on; nextDepthMs = 0
        synchronized(lock) { depthStatus = null; depthAt = -1; terrainText = emptyList() }
    }

    /** A refusal is counted here because the refused frame is never copied or passed on. */
    fun wantsFrame(): Boolean = visionThread.idle().also {
        if (cameraGeneration >= 0) frameMs = clockMs() // The camera works, even if this frame is not used.
        if (!it && cameraGeneration >= 0) { stats.offered.incrementAndGet(); stats.skipped.incrementAndGet() }
    }

    /** [captureNs] must be in the elapsed-realtime clock; the caller passes -1 when that is unknown. */
    fun frame(generation: Long, captureNs: Long, rotation: Int, width: Int, height: Int, bgr: ByteArray) {
        if (closed.get() || generation != cameraGeneration) return
        stats.offered.incrementAndGet()
        frameMs = clockMs()
        if (captureNs <= 0 || captureNs > clockNs()) {
            stats.objectsRejected.incrementAndGet()
            synchronized(lock) { vision = Status.UNAVAILABLE; depthStatus = Status.UNAVAILABLE }
            return
        }
        val captureMs = captureNs / 1_000_000
        val taken = visionThread.offer({ bgr.clone() }) { copy ->
            try { look(generation, captureMs, rotation, width, height, copy) } finally { copy.fill(0) }
        }
        if (!taken) stats.skipped.incrementAndGet()
        val turn = depthRun
        if (depthEnabled && !depthOff && clockMs() >= nextDepthMs) depthThread.offer({ bgr.clone() }) { copy ->
            try { measure(generation, turn, captureMs, width, height, copy) } finally { copy.fill(0) }
        }
    }

    private fun look(source: Long, captureMs: Long, rotation: Int, width: Int, height: Int, bgr: ByteArray) {
        if (source != cameraGeneration) { stats.objectsRejected.incrementAndGet(); return }
        if (source != visionSource) {
            detector.restart(detector.generation()); tracker.restart(); histories.clear(); stability.reset(); visionSource = source
        }
        val started = clockMs()
        val thumb = GrayThumb.of(width, height, bgr)
        val problem = frameIssue(thumb)
        // Old pictures sent again are not a view of what is there now. A covered lens is its own problem.
        frozen = watchFrozen && copies.check(bgr, captureMs) && problem == null
        if (frozen) {
            stats.objectsRejected.incrementAndGet()
            synchronized(lock) { if (source == cameraGeneration) { vision = Status.STALE; visionAt = -1 } }
            return
        }
        val result = detector.camera(detector.generation(), captureMs, width, height, bgr)
        val now = clockMs()
        stats.objectWork.add(now - started); stats.objectAge.add(now - captureMs)
        val found = result.evidence?.detections?.map { inference.label(it.classId) to it }
        val hazards = mutableListOf<LiveAlert>()
        var stable = false
        val current = found?.map { (_, d) -> Box(d.left.toDouble(), d.top.toDouble(), d.right.toDouble(), d.bottom.toDouble()) }.orEmpty()
        if (found != null) {
            stable = stability.stable(thumb, current, captureMs) && problem == null
            val fov = (if (rotation == 90 || rotation == 270) hfov.second else hfov.first).takeIf { it > 20 && it < 150 } ?: 70.0
            if (fov != rulesFov) { rulesFov = fov; rules = VisionHazards(VisionRules(hfovDeg = fov)) }
            viewV = (if (rotation == 90 || rotation == 270) hfov.first else hfov.second).takeIf { it > 20 && it < 150 } ?: 55.0
            val tracks = observe(captureMs, found.mapIndexed { i, (label, _) -> Detection(label, current[i]) })
            for (raw in rules.evaluate(width, height, captureMs, tracks, stable)) {
                val hazard = fusion.apply(raw, now)
                val severity = if (hazard.severity == HazardSeverity.CRITICAL) AlertSeverity.CRITICAL else AlertSeverity.WARNING
                val box = tracks.first { it.id == hazard.trackId }.history.last().box
                val label = tracks.first { it.id == hazard.trackId }.label
                hazards.add(LiveAlert(withDistance(hazard.phrase(), distance(captureMs, label, box, width, height)), severity, hazard.dedupeKey, captureMs, hazard.expiresMs, hazard.approximateDistanceM))
            }
        }
        val around = if (found == null) emptyList() else
            (found.mapIndexed { i, (label, _) -> label to current[i] } + inference.small.map { it.label to Box(it.left, it.top, it.right, it.bottom) })
                .map { (label, box) -> Seen(label, box, angle((box.left + box.right) / 2), distance(captureMs, label, box, width, height)) }
        synchronized(lock) {
            if (source != cameraGeneration) { stats.objectsRejected.incrementAndGet(); return }
            vision = result.status
            visionTook = now - started
            if (found == null) { stats.objectsRejected.incrementAndGet(); return }
            stats.objectResult(now)
            visionAt = captureMs; steady = stable
            boxes = current; boxesMs = captureMs
            seen = around; if (firstMs < 0) firstMs = now
            completions.addLast(now)
            while (now - completions.first() > 5000) completions.removeFirst()
            objects = found.take(6).map { (label, d) ->
                val x = (d.left + d.right) / 2.0
                "$label ${(d.score * 100).roundToInt()} percent, ${side(x)}"
            }
            if (problem == null) { issue = null; issueSince = -1 }
            else {
                if (issueSince < 0) issueSince = captureMs
                if (captureMs - issueSince >= 1000) issue = problem
            }
            hazards.forEach { arbiter.submit(it, it.captureMs) }
        }
    }

    private fun angle(x: Double) = Math.toDegrees(atan((2 * x - 1) * tan(Math.toRadians(rulesFov / 2))))
    private fun distance(captureMs: Long, label: String, box: Box, width: Int, height: Int): String? =
        ranger?.words(captureMs, box, label in VisionHazards.ON_FLOOR, rules.sizeRange(box, label, width, height), rulesFov, viewV)
    private fun withDistance(phrase: String, distance: String?) = if (distance == null) phrase else "${phrase.removeSuffix(".")}, $distance."
    private fun name(label: String) = VisionHazards.NAMES[label] ?: label.replaceFirstChar(Char::uppercase)

    /** Up to six recognized things from left to right, or null before there is a fresh result. */
    fun scene(): String? = synchronized(lock) {
        if (vision != Status.READY || visionAt < 0 || clockMs() - visionAt > 2 * VISION_AGE_MS) return null
        issue?.let { return it.text }
        val things = seen.sortedByDescending { (it.box.right - it.box.left) * (it.box.bottom - it.box.top) }.take(6).sortedBy { it.angle }
            .map { withDistance("${name(it.label)}, ${clockHour(it.angle)} o'clock.", it.distance) }
        val floor = if (depthAt >= 0 && clockMs() - depthAt <= 2 * DEPTH_AGE_MS) terrainText.map { "$it." } else emptyList()
        if (things.isEmpty() && floor.isEmpty()) "Nothing recognized. That does not mean the way is clear." else (things + floor).joinToString(" ")
    }
    fun lookForSmall(on: Boolean) { inference.wantSmall = on }
    /** How long results have been arriving. */
    fun readyForMs(): Long = synchronized(lock) { if (firstMs < 0) 0 else clockMs() - firstMs }

    /** Where the largest match is, or null when it is not in a fresh picture. */
    fun locate(label: String): String? = synchronized(lock) {
        if (vision != Status.READY || clockMs() - visionAt > 2 * VISION_AGE_MS) return null
        val best = seen.filter { it.label == label }.maxByOrNull { (it.box.right - it.box.left) * (it.box.bottom - it.box.top) } ?: return null
        val across = when { best.angle < -15 -> "left"; best.angle < -5 -> "slightly left"; best.angle > 15 -> "right"; best.angle > 5 -> "slightly right"; else -> "straight ahead" }
        val middle = (best.box.top + best.box.bottom) / 2
        val level = if (middle < 0.25) ", high" else if (middle > 0.75) ", low" else ""
        withDistance("${name(label)} $across$level.", best.distance)
    }

    private fun side(x: Double) = when { x < 0.4 -> "left"; x > 0.6 -> "right"; else -> "ahead" }

    /** Keeps the last eight boxes of each track, and reports only tracks seen more than once. */
    private fun observe(captureMs: Long, detections: List<Detection>): List<ObservedTrack> {
        val frame = tracker.frame(tracker.generation, captureMs, detections)
        if (frame.status != FrameStatus.OBSERVED && frame.status != FrameStatus.CAPACITY) {
            tracker.restart(); histories.clear(); return emptyList()
        }
        histories.values.removeAll { captureMs - it.last().captureMs > 700 }
        return frame.observations.mapNotNull { seen ->
            val history = histories.getOrPut(seen.trackId) { ArrayDeque() }
            history.addLast(BoxSample(captureMs, seen.detection.box))
            if (history.size > 8) history.removeFirst()
            if (seen.association != Association.MATCHED) null
            else ObservedTrack((seen.trackId % Int.MAX_VALUE).toInt(), seen.detection.category, history)
        }
    }

    private fun measure(source: Long, turn: Long, captureMs: Long, width: Int, height: Int, bgr: ByteArray) {
        if (source != cameraGeneration || turn != depthRun) return
        if (source != depthSource || turn != depthTurn) { depth.restart(depth.generation()); terrain.restart(); standing.restart(); depthSource = source; depthTurn = turn }
        val started = clockMs()
        val result = depth.camera(depth.generation(), captureMs, width, height, bgr)
        val now = clockMs()
        stats.depthWork.add(now - started); stats.depthAge.add(now - captureMs)
        // Leave the processor free for the detector between depth frames. Three pictures in a row
        // are needed for a warning, and a gap of over 1000 ms (900 ms for unnamed objects) starts the count again.
        nextDepthMs = now + (now - started).coerceIn(50, 250)
        val plane = result.evidence?.copyRelativeDepth()
        // Without boxes from about the same moment, a person cannot be told from an obstacle.
        val near = synchronized(lock) { boxes.takeIf { vision == Status.READY && boxesMs >= 0 && kotlin.math.abs(captureMs - boxesMs) <= VISION_AGE_MS } }
        val seen = if (plane == null || near == null) terrain.missing(terrain.generation, now)
            else terrain.observe(terrain.generation, captureMs, now, 54, 96, plane, near)
        if (plane == null || near == null) standing.restart()
        val thing = plane?.takeIf { near != null }?.let { standing.observe(54, 96, it, near.orEmpty(), captureMs) }?.takeIf { seen.persistent.isEmpty() }
        synchronized(lock) {
            if (source != cameraGeneration || turn != depthRun) return
            depthStatus = result.status; depthTook = now - started
            if (plane == null) { stats.depthRejected.incrementAndGet(); terrainText = emptyList(); return }
            depthAt = captureMs
            // Before the first object result nothing is stale yet; there is just nothing to pair with.
            if (near != null) stats.depthAccepted.incrementAndGet() else if (boxesMs >= 0) stats.depthRejected.incrementAndGet()
            if (near == null) { depthStatus = if (boxesMs < 0) Status.PENDING else Status.STALE; terrainText = emptyList(); return }
            terrainText = seen.persistent.map(::terrainPhrase) +
                listOfNotNull(thing?.let { "Something on the floor, ${side(it.center)}" })
            if (vision != Status.READY || issue != null) return
            for (kind in seen.persistent) arbiter.submit(LiveAlert("${terrainPhrase(kind)}, ${clockHour(0.0)} o'clock.",
                AlertSeverity.WARNING, "${kind.name.lowercase()}:12", captureMs, captureMs + 3000), captureMs)
            if (thing != null) {
                val away = ranger?.takeIf { thing.base.isFinite() }?.words(captureMs, Box(thing.left, 0.0, thing.right, thing.base.coerceIn(0.01, 1.0)), true, null, rulesFov, viewV)
                arbiter.submit(LiveAlert(withDistance("Obstacle, ${clockHour(angle(thing.center))} o'clock.", away),
                    AlertSeverity.WARNING, "obstacle:floor", captureMs, captureMs + 3000), captureMs)
            }
        }
    }

    private fun terrainPhrase(kind: SyntheticTerrainKind) = when (kind) {
        SyntheticTerrainKind.DROP_OFF -> "Possible drop"
        SyntheticTerrainKind.HEAD_HEIGHT -> "Head-height obstacle"
        SyntheticTerrainKind.OBSTACLE -> "Obstacle"
        SyntheticTerrainKind.STAIRS_DOWN -> "Stairs down"
        SyntheticTerrainKind.STAIRS_UP -> "Stairs up"
    }

    /** The anchor pairs a frame position with elapsed-realtime nanoseconds, or is negative. */
    fun audio(generation: Long, samples: ShortArray, count: Int, startFrame: Long, anchorFrame: Long, anchorNs: Long) {
        if (closed.get() || generation != audioGeneration || count !in 1..1600 || count > samples.size) return
        val receiptNs = clockNs()
        blockMs = receiptNs / 1_000_000
        val accepted = audioThread.offer({ samples.copyOf(count) }) { copy ->
            try { hear(generation, copy, startFrame, anchorFrame, anchorNs, receiptNs) } finally { copy.fill(0) }
        }
        if (!accepted) audioThread.offer({ ShortArray(0) }) { if (generation == audioGeneration) restartSound() }
    }

    private fun hear(source: Long, pcm: ShortArray, startFrame: Long, anchorFrame: Long, anchorNs: Long, receiptNs: Long) {
        if (source != audioGeneration) return
        if (source != soundSource) { soundSource = source; baseFrame = -1 }
        if (anchorFrame < 0 || anchorNs <= 0) {
            if (baseFrame < 0) { heardNothing(source, Status.UNAVAILABLE); return }
        } else {
            val mapped = anchorNs + (startFrame - anchorFrame) * SAMPLE_NS
            // A gap in the frames or a drifting clock starts a new, re-anchored stream.
            if (baseFrame >= 0 && (startFrame != nextFrame ||
                    kotlin.math.abs(mapped - (baseNs + (startFrame - baseFrame) * SAMPLE_NS)) > DRIFT_NS)) restartSound()
            if (baseFrame < 0) {
                // Never place samples in the future; reading them slightly early only makes them look older.
                val first = minOf(mapped, receiptNs - pcm.size * SAMPLE_NS) - 2_000_000
                if (first < 0 || !sound.restart(sound.generation())) return
                persistence.restart(); windowNumber = 0
                ingress.reset(sound.generation(), MappingState.CALLER_ASSERTED_EXACT, MappingState.CALLER_ASSERTED_EXACT, first)
                baseFrame = startFrame; baseNs = first; nextFrame = startFrame
            }
        }
        val offset = startFrame - baseFrame
        nextFrame = startFrame + pcm.size
        val offered = ingress.offer(sound.generation(), offset, pcm, pcm.size, baseNs + offset * SAMPLE_NS, receiptNs)
        if (offered.status == Pcm16Ingress.Status.PENDING) return
        val block = offered.block
        if (block == null) { restartSound(); return }
        val started = clockMs()
        val result = block.use { sound.audio(it, MappingState.CALLER_ASSERTED_EXACT, MappingState.CALLER_ASSERTED_EXACT) }
        val took = clockMs() - started
        if (result.status != Status.PENDING) stats.soundWork.add(took)
        when (result.status) {
            Status.PENDING -> return
            Status.READY -> interpret(source, result.evidence!!, took)
            else -> { stats.soundRejected.incrementAndGet(); heardNothing(source, result.status); restartSound() }
        }
    }

    private fun heardNothing(source: Long, why: Status) = synchronized(lock) { if (source == audioGeneration) audioStatus = why }
    private fun restartSound() {
        baseFrame = -1
        synchronized(lock) { audioRestarts++; sounds = emptyList() }
    }

    private fun interpret(source: Long, evidence: NsAudioWorker.Evidence, tookMs: Long) {
        val scores = evidence.copyScores()
        val now = clockMs()
        val end = evidence.windowEndNs / 1_000_000
        stats.soundAccepted.incrementAndGet(); stats.soundAge.add(now - end)
        val own = synchronized(lock) { evidence.windowStartNs < outputUntilNs }
        if (own) persistence.resetEvidence(persistence.generation, now, true)
        val labels = soundLabels.map { (index, name) -> FixtureLabelScore(name, scores[index].toDouble().coerceIn(0.0, 1.0)) }
        val seen = if (own) null else persistence.submitLabels(
            AudioWindow(persistence.generation, windowNumber++, evidence.windowStartNs / 1_000_000, end), now, now, labels, windowDb)
        if (seen?.outcome == PersistenceOutcome.INVALID_CLOCK) { persistence.restart(); windowNumber = 0 }
        synchronized(lock) {
            if (source != audioGeneration) return
            audioStatus = if (own) Status.BUSY else Status.READY
            audioTook = tookMs; audioAt = end
            if (own || windowDb > -120) zeroSinceMs = -1 else if (zeroSinceMs < 0) zeroSinceMs = end
            silent = zeroSinceMs >= 0 && end - zeroSinceMs >= SILENT_MS; soundDb = windowDb.roundToInt()
            sounds = if (own) emptyList() else labels.filter { it.score >= 0.2 }.sortedByDescending { it.score }.take(3)
                .map { "${it.label} ${(it.score * 100).roundToInt()} percent" }
            val events = seen?.snapshot?.events.orEmpty()
            fusion.heard(events.map { SoundCue(it.category, end) })
            for (event in events) arbiter.submit(LiveAlert(soundPhrase(event.category),
                AlertSeverity.WARNING, soundKey(event.category), end, end + 3000), end)
        }
    }

    private fun soundPhrase(category: FixtureAudioCategory) = when (category) {
        FixtureAudioCategory.HORN -> "Horn."
        FixtureAudioCategory.SIREN -> "Siren."
        FixtureAudioCategory.ALARM -> "Alarm."
        FixtureAudioCategory.SHOUT -> "Shout."
        FixtureAudioCategory.GLASS_BREAK -> "Glass breaking."
        FixtureAudioCategory.ENGINE_INTENSIFYING -> "Engine sound getting louder."
    }

    fun announce(alert: LiveAlert) = synchronized(lock) { arbiter.submit(alert, clockMs()) }
    fun cancel(prefix: String) = synchronized(lock) { arbiter.cancel(prefix) }
    fun missed(alert: LiveAlert) = synchronized(lock) { arbiter.missed(alert, clockMs()) }
    fun nextAlert(playing: AlertSeverity?): LiveAlert? = synchronized(lock) {
        arbiter.pop(clockMs(), playing)?.also {
            // Repeats of a warning that was not heard would make the first ones look slow.
            if (!it.key.startsWith(AlertVoice.ANSWER)) { chosen = it.takeIf { !arbiter.again }; if (!arbiter.again) stats.alertChosen.add(clockMs() - it.captureMs) }
        }
    }
    /** The app asked for the tone or the speech of [alert]. Only hazard alerts are timed. */
    fun started(alert: LiveAlert, speech: Boolean) = synchronized(lock) {
        if (alert === chosen) (if (speech) stats.speechCall else stats.toneCall).add(clockMs() - alert.captureMs)
    }

    /** Microphone windows that overlap the app's own sounds are ignored. */
    fun outputActive(active: Boolean) = synchronized(lock) { outputUntilNs = if (active) Long.MAX_VALUE else clockNs() + 300_000_000 }

    fun snapshot(): LiveSnapshot = synchronized(lock) {
        val now = clockMs()
        fun age(at: Long) = if (at < 0) -1 else now - at
        val visionAge = age(visionAt); val depthAge = age(depthAt); val audioAge = age(audioAt)
        // A source that stops during the app's own sound must not stay "busy".
        fun live(status: Status?, age: Long, limit: Long) = if ((status == Status.READY || status == Status.BUSY) && (age < 0 || age > limit)) Status.STALE else status
        val span = if (completions.size > 1) completions.last() - completions.first() else 0
        // Display limits allow for the gap until the next result arrives.
        val v = live(vision, visionAge, 2 * VISION_AGE_MS); val d = if (depthOff) Status.FAILED else live(depthStatus, depthAge, 2 * DEPTH_AGE_MS)
        val a = live(audioStatus, audioAge, 2 * AUDIO_AGE_MS)
        LiveSnapshot(v, visionAge, if (v == Status.READY) objects else emptyList(), visionTook,
            if (span > 0 && v == Status.READY) (completions.size - 1) * 1000.0 / span else 0.0, issue, steady,
            d, depthAge, depthTook, if (d == Status.READY) terrainText else emptyList(),
            a, audioAge, audioTook, if (a == Status.READY) sounds else emptyList(), audioRestarts, silent && a == Status.READY,
            visionFault(v, now), depthFault(d, v, now), audioFault(a, now), soundDb, microphoneBlocked && audioStatus != null)
    }

    private fun arrives(lastMs: Long, now: Long, limit: Long) = lastMs >= 0 && now - lastMs <= limit
    private fun visionFault(shown: Status?, now: Long) = when {
        visionThread.runningMs(now) > STUCK_MS -> Fault.STUCK
        shown == Status.READY -> null
        frozen -> Fault.DOWN
        // A slow model is busy most of the time, so this comes before the check for being busy.
        shown == Status.STALE && arrives(frameMs, now, 2 * VISION_AGE_MS) -> Fault.SLOW
        !visionThread.idle() -> Fault.HOLD
        else -> Fault.DOWN
    }
    private fun depthFault(shown: Status?, seeing: Status?, now: Long) = when {
        depthThread.runningMs(now) > STUCK_MS -> Fault.STUCK
        // Without a camera result there is nothing to compare the floor with.
        !depthEnabled || seeing != Status.READY || shown == Status.PENDING -> Fault.HOLD
        shown == Status.READY -> null
        depthOff -> Fault.DOWN
        !depthThread.idle() -> Fault.HOLD
        shown == Status.STALE -> Fault.SLOW
        else -> Fault.DOWN
    }
    private fun audioFault(shown: Status?, now: Long) = when {
        audioThread.runningMs(now) > STUCK_MS -> Fault.STUCK
        shown == Status.READY -> null
        shown == Status.BUSY -> Fault.HOLD
        !arrives(blockMs, now, 2 * AUDIO_AGE_MS) -> Fault.DOWN
        shown == Status.STALE -> Fault.SLOW
        else -> Fault.DOWN
    }

    /** Runs [afterwards] once every running inference has returned, so sessions can be freed. */
    fun close(afterwards: () -> Unit) {
        if (!closed.compareAndSet(false, true)) return
        cameraStop(); audioStop()
        val lanes = listOf(visionThread, depthThread, audioThread)
        lanes.forEach { it.shutdown() }
        unfreed.incrementAndGet()
        Thread({ lanes.forEach { it.await() }; try { afterwards() } finally { unfreed.decrementAndGet() } }, "floodlight-live-cleanup").start()
    }
    override fun close() = close {}
    internal fun idle(except: Supervisor.Part? = null) =
        listOf(visionThread, depthThread, audioThread).withIndex().all { (i, lane) -> i == except?.ordinal || lane.idle() }

    /** One thread with a small bounded backlog; extra work is refused, not queued. */
    private inner class Lane(name: String, private val limit: Int, private val failed: () -> Unit) {
        private val executor: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, name) }
        private val waiting = AtomicInteger()
        @Volatile private var startedMs = -1L
        /** How long the current piece of work has taken so far. */
        fun runningMs(now: Long) = startedMs.let { if (it < 0) 0 else now - it }
        fun <T> offer(copy: () -> T, work: (T) -> Unit): Boolean {
            if (waiting.incrementAndGet() > limit) { waiting.decrementAndGet(); return false }
            return try {
                val value = copy()
                executor.execute {
                    startedMs = clockMs()
                    try { work(value) } catch (_: RuntimeException) { failed() } catch (_: OutOfMemoryError) { failed() }
                    finally { startedMs = -1; waiting.decrementAndGet() }
                }
                true
            } catch (_: RejectedExecutionException) { waiting.decrementAndGet(); false
            } catch (_: OutOfMemoryError) { waiting.decrementAndGet(); false }
        }
        fun idle() = waiting.get() == 0
        fun shutdown() = executor.shutdown()
        /** Freeing a model that is still running would crash, so a stuck one is kept in memory instead. */
        fun await() { while (!executor.awaitTermination(30, TimeUnit.SECONDS)) Unit }
    }

    companion object {
        const val VISION_AGE_MS = 600L
        const val DEPTH_AGE_MS = 750L
        /** As in the desktop app, which allows for one dropped depth result. */
        const val DEPTH_GAP_MS = 1000L
        const val AUDIO_AGE_MS = 600L
        const val SILENT_MS = 60_000L
        /** Chosen on real recordings for one window every 240 ms; see MODELS.md. */
        val SOUND_RULES = FixtureAudioCategory.entries.associateWith {
            when (it) {
                FixtureAudioCategory.HORN -> SoundRule(3, 2, 0.25, 0.8)
                FixtureAudioCategory.SIREN -> SoundRule(4, 3, 0.35, 0.8)
                else -> SoundRule(4, 3, 0.35)
            }
        }
        internal fun terrainRules() = SyntheticTerrainClassification(DEPTH_AGE_MS, DEPTH_GAP_MS)
        private fun soundKey(category: FixtureAudioCategory) = "${category.name.lowercase()}:unknown"
        private val SOUND_KEYS = FixtureAudioCategory.entries.map(::soundKey).toSet()
        /** Far longer than any useful result, even on a slow phone. */
        const val STUCK_MS = 10_000L
        /** Closed sessions whose models are still in memory because one of them has not returned. */
        val unfreed = AtomicInteger()
        private const val SAMPLE_NS = 62_500L
        private const val DRIFT_NS = 40_000_000L
    }
}
