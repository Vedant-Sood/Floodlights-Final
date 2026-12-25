package org.floodlight.replay.capture

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import java.io.EOFException
import java.io.InputStream

/**
 * The place to plug in a clip-on camera, whatever it connects by. An implementation opens its
 * own connection and delivers JPEG pictures; [JpegStream] splits a byte stream into pictures.
 * None is included yet, so the phone's back camera is used.
 */
interface VideoSource {
    val name: String
    /** Horizontal and vertical view in degrees, or null when unknown. */
    val fieldOfView: Pair<Double, Double>?
    /** Returns at once and delivers on any one thread until [stop]. */
    fun start(frames: Frames)
    fun stop()

    interface Frames {
        /** [delayMs] is how old the picture is on arrival. Late pictures are rejected, so do not guess low. */
        fun picture(jpeg: ByteArray, delayMs: Long)
        fun failed()
    }
}

/** Finds whole JPEG pictures in a stream, skipping headers and other bytes between them. */
class JpegStream(input: InputStream, private val maxBytes: Int = 4_000_000) {
    private val input = input.buffered()
    private var data = ByteArray(65536)
    private var size = 0

    /** Null at the end of the stream. A picture that is too large is an error. */
    fun next(): ByteArray? = try { read() } catch (_: EOFException) { null }

    private fun byte(): Int {
        val value = input.read()
        if (value < 0) throw EOFException()
        return value
    }
    private fun keep(): Int {
        val value = byte()
        check(size < maxBytes) { "picture too large" }
        if (size == data.size) data = data.copyOf(minOf(maxBytes, size * 2))
        data[size++] = value.toByte()
        return value
    }

    private fun read(): ByteArray {
        var last = 0
        while (true) { val b = byte(); if (last == 0xFF && b == 0xD8) break; last = b }
        size = 2; data[0] = 0xFF.toByte(); data[1] = 0xD8.toByte()
        var marker = nextMarker()
        while (true) {
            if (marker == 0xD9) return data.copyOf(size)
            if (marker == 0x01 || marker in 0xD0..0xD8) { marker = nextMarker(); continue }
            // Segment lengths are followed, so an embedded thumbnail does not end the picture.
            val length = keep() * 256 + keep()
            repeat(maxOf(0, length - 2)) { keep() }
            marker = if (marker == 0xDA) endOfScan() else nextMarker()
        }
    }
    private fun nextMarker(): Int {
        while (keep() != 0xFF) Unit
        while (true) { val b = keep(); if (b != 0xFF) return b }
    }
    private fun endOfScan(): Int {
        while (true) { val b = nextMarker(); if (b != 0 && b !in 0xD0..0xD7) return b }
    }
}

/** Feeds a [VideoSource] to the same pipeline as the phone's camera. */
class ExternalCamera(
    private val source: VideoSource, private val generation: Long,
    private val pipeline: LiveCapturePipeline, private val received: (Long) -> Unit, private val failed: () -> Unit,
) {
    @Volatile private var open = false
    @Volatile var latest: ByteArray? = null
        private set

    fun start() {
        open = true
        source.start(object : VideoSource.Frames {
            override fun picture(jpeg: ByteArray, delayMs: Long) {
                if (!open) return
                val receipt = SystemClock.elapsedRealtime()
                latest = jpeg
                received(receipt)
                if (delayMs < 0 || !pipeline.wantsExternal(generation)) return
                val picture = decode(jpeg, 1920) ?: return
                val bgr = Pixels.of(picture).bgr()
                try { pipeline.external(generation, receipt, (receipt - delayMs) * 1_000_000, picture.width, picture.height, bgr) }
                finally { bgr.fill(0); picture.recycle() }
            }
            override fun failed() { if (open) this@ExternalCamera.failed() }
        })
    }
    fun stop() { open = false; latest = null; source.stop() }

    companion object {
        /** Halves a picture until its long side fits. */
        fun decode(jpeg: ByteArray, longest: Int): Bitmap? {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)
            if (options.outWidth <= 0 || options.outHeight <= 0) return null
            var shrink = 1
            while (maxOf(options.outWidth, options.outHeight) / shrink > longest) shrink *= 2
            return BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = shrink })
        }
    }
}

/** Packed 0xAARRGGBB pixels, held in memory only. */
class Pixels(val width: Int, val height: Int, val argb: IntArray) {
    init { require(width > 0 && height > 0 && argb.size == width * height) }
    fun bgr() = ByteArray(argb.size * 3).also { out ->
        for (i in argb.indices) { val p = argb[i]; out[3 * i] = p.toByte(); out[3 * i + 1] = (p shr 8).toByte(); out[3 * i + 2] = (p shr 16).toByte() }
    }
    companion object {
        fun of(picture: Bitmap): Pixels = Pixels(picture.width, picture.height, IntArray(picture.width * picture.height).also {
            picture.getPixels(it, 0, picture.width, 0, 0, picture.width, picture.height)
        })
    }
}
