package org.floodlight.replay;

import android.Manifest;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.hardware.camera2.CameraCharacteristics;
import android.os.Debug;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.util.SizeF;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import androidx.activity.ComponentActivity;
import androidx.activity.EdgeToEdge;
import androidx.activity.SystemBarStyle;
import androidx.annotation.OptIn;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.Camera;
import androidx.camera.camera2.interop.Camera2CameraInfo;
import androidx.camera.camera2.interop.ExperimentalCamera2Interop;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import com.google.common.util.concurrent.ListenableFuture;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.floodlight.replay.capture.LiveCapturePipeline;
import org.floodlight.replay.commands.TypedCommandSession;
import org.floodlight.replay.earcons.Earcon;
import org.floodlight.replay.hazards.HazardRuleDiagnostic;
import org.floodlight.replay.live.AlertVoice;
import org.floodlight.replay.live.LivePanel;
import org.floodlight.replay.output.WarningDispatchCoordinator;
import org.floodlight.replay.perception.PerceptionWorker;
import org.floodlight.replay.integration.IntegratedDiagnostic;
import org.floodlight.replay.integration.SyntheticChainDiagnostic;
import org.floodlight.replay.modelio.TypedModelDiagnostic;

/** Synthetic replay, supervised sensor diagnostics and experimental live AI; foreground only. */
public final class MainActivity extends ComponentActivity {
    private static final int CAMERA_REQUEST = 1;
    private static final int AUDIO_REQUEST = 2;
    private static final int LIVE_REQUEST = 3;
    private final LiveCapturePipeline liveCapture = new LiveCapturePipeline();
    private final WarningDispatchCoordinator warningDispatch = new WarningDispatchCoordinator();
    private final SourceHealth cameraHealth = new SourceHealth(500);
    private final SourceHealth audioHealth = new SourceHealth(500);
    private final ExecutorService cameraExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService fixtureExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService audioStopExecutor = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private ProcessCameraProvider cameraProvider;
    private ImageAnalysis imageAnalysis;
    private AudioProbe audioProbe;
    private ToneProbe toneProbe;
    private LivePanel livePanel;
    private boolean resumed;
    private DiagnosticApplication sessions;
    private TextView status;
    private TextView details;
    private TextView cameraStatus;
    private TextView audioStatus;
    private TextView outputStatus;
    private TextView captureStatus;
    private TextView captureMetrics;
    private Button captureToggle;
    private long lastMetricsMs = -1;

    private final Runnable watchdog = new Runnable() {
        @Override public void run() {
            if (!resumed) return;
            long now = SystemClock.elapsedRealtime();
            if (cameraHealth.check(now)) renderCamera();
            if (audioHealth.check(now)) renderAudio();
            if (lastMetricsMs < 0 || now < lastMetricsMs || now-lastMetricsMs >= 1000) {
                lastMetricsMs = now; renderCaptureMetrics(now);
            }
            livePanel.tick();
            handler.postDelayed(this, livePanel.isOn() ? 80 : 250);
        }
    };

    @Override public void onCreate(Bundle state) {
        // Android 15 draws behind the system bars; do the same everywhere and pad for them below.
        SystemBarStyle bars = SystemBarStyle.light(Color.TRANSPARENT, 0x80000000);
        EdgeToEdge.enable(this, bars, bars);
        super.onCreate(state);
        sessions = (DiagnosticApplication) getApplication();
        ScrollView scroll = new ScrollView(this);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (20 * getResources().getDisplayMetrics().density);
        layout.setPadding(padding, padding, padding, padding);
        scroll.addView(layout);
        ViewCompat.setOnApplyWindowInsetsListener(scroll, (view, insets) -> {
            Insets edges = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            view.setPadding(edges.left, edges.top, edges.right, edges.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        TextView title = new TextView(this);
        title.setText("Floodlight offline replay and sensor checks");
        title.setTextSize(24);
        if (android.os.Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        layout.addView(title);
        TextView scope = new TextView(this);
        scope.setText("Experimental. Live AI is off until you start it, and it can miss hazards. No crossing guidance. Use only stationary and supervised, away from traffic. Continue using your cane or guide dog.");
        scope.setTextSize(18);
        layout.addView(scope);
        livePanel = new LivePanel(this, layout, liveCapture, handler, new LivePanel.Host() {
            @Override public void startSensors() { startLiveSensors(); }
            @Override public void stopSensors() { MainActivity.this.stopSensors(); }
            @Override public void keepScreenOn(boolean on) {
                if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                renderCaptureMode();
            }
        }, earcon -> {
            EarconSound sound = new EarconSound(earcon);
            return new AlertVoice.Tone() {
                @Override public boolean start() { return sound.start(); }
                @Override public void stop() { sound.stop(); }
                @Override public void release() { sound.release(); }
            };
        });
        Button run = button(layout, "Run offline replay");
        status = statusView(layout);
        status.setText("Ready to run synthetic replay.");
        details = new TextView(this);
        details.setTextSize(16);
        layout.addView(details);
        run.setOnClickListener(view -> runReplay());
        Button decisionReplay = button(layout, "Run synthetic decision replay");
        TextView decisionStatus = statusView(layout);
        decisionStatus.setText("Synthetic decision replay not started.");
        decisionReplay.setOnClickListener(view -> {
            try (InputStreamReader input = new InputStreamReader(
                    getAssets().open("decision-replay.csv"), StandardCharsets.UTF_8)) {
                boolean matches = SyntheticDecisionReplay.run(input).equals(asset("decision-expected.csv"));
                decisionStatus.setText(matches
                        ? "Synthetic decision replay passed: matches desktop subset. No live alerts."
                        : "Synthetic decision replay failed: output differs from desktop subset.");
            } catch (IOException | RuntimeException failure) {
                decisionStatus.setText("Synthetic decision replay failed: fixture could not be processed.");
            }
        });

        Button integrated = button(layout, "Run integrated synthetic diagnostic");
        TextView integratedStatus = statusView(layout);
        integratedStatus.setText("Integrated synthetic diagnostic not started.");
        integrated.setOnClickListener(view -> {
            try {
                integratedStatus.setText(IntegratedDiagnostic.run()
                        ? "Integrated synthetic diagnostic passed. No sensors, models or audible output used."
                        : "Integrated synthetic diagnostic failed.");
            } catch (RuntimeException failure) {
                integratedStatus.setText("Integrated synthetic diagnostic failed.");
            }
        });

        Button typed = button(layout, "Run generated model-I/O fixture (fake sessions)");
        TextView typedStatus = statusView(layout);
        typedStatus.setText("Generated model-I/O fixture not started. Fake sessions only.");
        typed.setOnClickListener(view -> {
            typed.setEnabled(false);
            typedStatus.setText("Running generated inputs and fake sessions. No sensors or output used.");
            fixtureExecutor.execute(() -> {
                boolean passed;
                try { passed = TypedModelDiagnostic.run(); }
                catch (RuntimeException failure) { passed = false; }
                final boolean result = passed;
                handler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    typedStatus.setText(result
                            ? "Generated model-I/O fixture passed. Fake sessions only; real models were not used."
                            : "Generated model-I/O fixture failed. Fake sessions only; real models were not used.");
                    typed.setEnabled(true);
                });
            });
        });

        Button chain = button(layout, "Run synthetic audio chain (no sensors)");
        TextView chainStatus = statusView(layout);
        chainStatus.setText("Synthetic audio chain not started. Generated data and fake sessions only.");
        chain.setOnClickListener(view -> {
            chain.setEnabled(false);
            chainStatus.setText("Running synthetic audio chain. No sensors, real models or audio output.");
            fixtureExecutor.execute(() -> {
                boolean passed;
                try { passed = SyntheticChainDiagnostic.run(); }
                catch (RuntimeException failure) { passed = false; }
                final boolean result = passed;
                handler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    chainStatus.setText(result
                            ? "Synthetic audio chain passed, including loss and range rejection. No sensors, real models or audio output; live operation unverified."
                            : "Synthetic audio chain failed. No sensors, real models or audio output; live operation unverified.");
                    chain.setEnabled(true);
                });
            });
        });

        Button rules = button(layout, "Run generated hazard rule check");
        TextView rulesStatus = statusView(layout);
        rulesStatus.setText("Generated hazard rule check not started.");
        rules.setOnClickListener(view -> {
            String phrases;
            try { phrases = HazardRuleDiagnostic.run(); } catch (RuntimeException failure) { phrases = null; }
            rulesStatus.setText(phrases == null
                    ? "Generated hazard rule check failed."
                    : "Generated hazard rule check passed. Invented boxes, not live alerts. Example wording: " + phrases);
        });

        captureToggle = button(layout, "Enable memory-only capture checks");
        captureStatus = statusView(layout);
        captureStatus.setText("Capture pipeline: off. Inference and spoken warnings unavailable.");
        captureMetrics = new TextView(this);
        captureMetrics.setTextSize(16);
        captureMetrics.setText("Receipt metrics not yet available. Capture clocks unverified.");
        layout.addView(captureMetrics);
        captureToggle.setOnClickListener(view -> {
            if (!resumed) return;
            if (livePanel.isOn()) { captureStatus.setText("Stop live AI before changing the capture checks."); return; }
            liveCapture.setEnabled(!liveCapture.isEnabled());
            renderCaptureMode();
            renderCaptureMetrics(SystemClock.elapsedRealtime());
        });

        Button camera = button(layout, "Check camera");
        cameraStatus = statusView(layout);
        cameraStatus.setText("Camera: not started.");
        Button audio = button(layout, "Check microphone");
        audioStatus = statusView(layout);
        audioStatus.setText("Microphone: not started.");
        Button stop = button(layout, "Stop sensor checks");
        Button tone = button(layout, "Play test tone");
        outputStatus = statusView(layout);
        outputStatus.setText("Audio: test tone not started.");
        toneProbe = new ToneProbe(this, handler, message -> outputStatus.setText(message),
                sessions::markToneReleaseFailed);
        tone.setOnClickListener(view -> {
            if (sessions.toneReleaseFailed()) outputStatus.setText("Audio: output release failed. Force stop Floodlight in app settings before retrying.");
            else toneProbe.start();
        });
        addPractice(layout);
        addCommands(layout);
        camera.setOnClickListener(view -> requestSensor(CAMERA_REQUEST));
        audio.setOnClickListener(view -> requestSensor(AUDIO_REQUEST));
        stop.setOnClickListener(view -> { livePanel.stop(); stopSensors(); });
        setContentView(scroll);
    }

    private void addPractice(LinearLayout layout) {
        TextView label = new TextView(this);
        label.setText("Practice alert sound");
        label.setTextSize(18);
        layout.addView(label);
        Spinner choice = new Spinner(this);
        choice.setId(View.generateViewId());
        choice.setMinimumHeight((int) (48 * getResources().getDisplayMetrics().density));
        ArrayAdapter<Earcon> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, Earcon.values());
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        choice.setAdapter(adapter);
        layout.addView(choice);
        label.setLabelFor(choice.getId());
        Button play = button(layout, "Play practice sound");
        TextView meaning = statusView(layout);
        meaning.setText("Practice only. Live hazard detection is inactive.");
        play.setOnClickListener(view -> {
            Earcon earcon = (Earcon) choice.getSelectedItem();
            meaning.setText((livePanel.isOn() ? "Practice only. " : "Practice only. Live hazard detection is inactive. ") + earcon.getMeaning());
            if (sessions.toneReleaseFailed()) outputStatus.setText("Audio: output release failed. Force stop Floodlight in app settings before retrying.");
            else toneProbe.start("practice sound", EarconSound.durationMs(earcon), () -> new EarconSound(earcon));
        });
    }

    private void addCommands(LinearLayout layout) {
        TypedCommandSession commands = new TypedCommandSession(
                () -> cameraStatus.getText() + " " + audioStatus.getText() + " " + outputStatus.getText(),
                () -> toneProbe.stopIfPlaying(" by command.") | livePanel.silence(),
                () -> livePanel.isOn() ? livePanel.describe() : "Live hazard detection is unavailable.");
        TextView label = new TextView(this);
        label.setText("Typed command");
        label.setTextSize(18);
        layout.addView(label);
        EditText entry = new EditText(this);
        entry.setId(View.generateViewId());
        entry.setSingleLine(true);
        entry.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        entry.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        entry.setSaveEnabled(false);
        layout.addView(entry);
        label.setLabelFor(entry.getId());
        Button send = button(layout, "Send command");
        TextView reply = statusView(layout);
        reply.setText("Type help for commands. Voice commands are unavailable.");
        Runnable submit = () -> {
            reply.setText(commands.reply(entry.getText().toString()));
            entry.setText("");
        };
        send.setOnClickListener(view -> submit.run());
        entry.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEND && (event == null || event.getAction() != KeyEvent.ACTION_DOWN)) return false;
            submit.run();
            return true;
        });
    }

    private Button button(LinearLayout layout, String text) {
        Button button = new Button(this);
        button.setText(text);
        layout.addView(button);
        return button;
    }

    private TextView statusView(LinearLayout layout) {
        TextView view = new TextView(this);
        view.setTextSize(18);
        view.setAccessibilityLiveRegion(ViewGroup.ACCESSIBILITY_LIVE_REGION_POLITE);
        layout.addView(view);
        return view;
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        warningDispatch.foreground();
        if (sessions.cameraReleaseFailed()) cameraStatus.setText("Camera: release failed. Force stop Floodlight in app settings and check the camera indicator.");
        if (sessions.microphone.hasFailed()) audioStatus.setText("Microphone: release failed. Force stop Floodlight in app settings and check the microphone indicator.");
        else if (audioProbe == null && sessions.microphone.isBusy())
            audioStatus.setText("Microphone: previous check may still be stopping. Select Check microphone to retry.");
        if (sessions.toneReleaseFailed()) outputStatus.setText("Audio: output release failed. Force stop Floodlight in app settings before retrying.");
        handler.post(watchdog);
    }

    @Override protected void onPause() {
        resumed = false;
        warningDispatch.background();
        handler.removeCallbacks(watchdog);
        livePanel.stop("Live AI: stopped when the app left the foreground.");
        liveCapture.setEnabled(false);
        renderCaptureMode();
        stopSensors();
        toneProbe.stopIfPlaying(" when the app left the foreground.");
        super.onPause();
    }

    @Override protected void onDestroy() {
        livePanel.destroy();
        fixtureExecutor.shutdownNow();
        cameraExecutor.shutdown();
        audioStopExecutor.shutdown();
        super.onDestroy();
    }

    private void requestSensor(int kind) {
        String permission = kind == CAMERA_REQUEST ? Manifest.permission.CAMERA : Manifest.permission.RECORD_AUDIO;
        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) {
            startSensor(kind);
        } else {
            if (kind == CAMERA_REQUEST) cameraStatus.setText("Camera: permission requested.");
            else audioStatus.setText("Microphone: permission requested.");
            requestPermissions(new String[]{permission}, kind);
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == LIVE_REQUEST) { if (livePanel.isOn()) startGrantedSensors(); return; }
        if (requestCode != CAMERA_REQUEST && requestCode != AUDIO_REQUEST) return;
        if (results.length == 0 || results[0] != PackageManager.PERMISSION_GRANTED) {
            if (requestCode == CAMERA_REQUEST) cameraStatus.setText("Camera: permission denied; check unavailable.");
            else audioStatus.setText("Microphone: permission denied; check unavailable.");
        } else {
            if (requestCode == CAMERA_REQUEST) cameraStatus.setText("Camera: permission granted. Select Check camera to start.");
            else audioStatus.setText("Microphone: permission granted. Select Check microphone to start.");
        }
    }

    private boolean granted(String permission) {
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED;
    }

    private void startLiveSensors() {
        if (granted(Manifest.permission.CAMERA) && granted(Manifest.permission.RECORD_AUDIO)) startGrantedSensors();
        else requestPermissions(new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO}, LIVE_REQUEST);
    }

    /** Each sensor works without the other; a denied one is reported as unavailable. */
    private void startGrantedSensors() {
        if (granted(Manifest.permission.CAMERA)) startSensor(CAMERA_REQUEST);
        else cameraStatus.setText("Camera: permission denied; check unavailable.");
        if (granted(Manifest.permission.RECORD_AUDIO)) startSensor(AUDIO_REQUEST);
        else audioStatus.setText("Microphone: permission denied; check unavailable.");
    }

    @OptIn(markerClass = ExperimentalCamera2Interop.class)
    private static double fieldOfView(Camera2CameraInfo info, boolean horizontal) {
        SizeF size = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
        float[] focal = info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
        if (size == null || focal == null || focal.length == 0 || focal[0] <= 0) return Double.NaN;
        return Math.toDegrees(2 * Math.atan((horizontal ? size.getWidth() : size.getHeight()) / (2 * focal[0])));
    }

    private void startSensor(int kind) {
        if (!resumed) return;
        String permission = kind == CAMERA_REQUEST ? Manifest.permission.CAMERA : Manifest.permission.RECORD_AUDIO;
        if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED) {
            if (kind == CAMERA_REQUEST) cameraStatus.setText("Camera: permission unavailable.");
            else audioStatus.setText("Microphone: permission unavailable.");
            return;
        }
        if (kind == CAMERA_REQUEST) startCamera(); else startAudio();
    }

    @OptIn(markerClass = ExperimentalCamera2Interop.class)
    private void startCamera() {
        if (sessions.cameraReleaseFailed()) {
            cameraStatus.setText("Camera: release failed. Force stop Floodlight in app settings and check the camera indicator.");
            return;
        }
        if (cameraHealth.state() != SourceHealth.State.STOPPED && cameraHealth.state() != SourceHealth.State.FAILED) return;
        final long token = cameraHealth.start(SystemClock.elapsedRealtime());
        liveCapture.cameraStart(token);
        livePanel.cameraStarted(token);
        renderCamera();
        try {
            ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(this);
            future.addListener(() -> {
                if (!resumed || !cameraHealth.isCurrent(token)) return;
                try {
                    cameraProvider = future.get();
                    imageAnalysis = new ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build();
                    imageAnalysis.setAnalyzer(cameraExecutor, image -> {
                        try {
                            if (!cameraHealth.isCurrent(token)) return;
                            long receipt = SystemClock.elapsedRealtime();
                            boolean changed = cameraHealth.received(token, receipt);
                            LiveCapturePipeline.Plane[] planes = null;
                            if (liveCapture.isEnabled()) {
                                ImageProxy.PlaneProxy[] source = image.getPlanes();
                                if (source.length == 3) {
                                    planes = new LiveCapturePipeline.Plane[3];
                                    for (int i=0; i<3; i++) planes[i] = new LiveCapturePipeline.Plane(
                                            source[i].getBuffer(), source[i].getRowStride(), source[i].getPixelStride());
                                }
                            }
                            Rect crop = image.getCropRect();
                            liveCapture.camera(token, receipt, image.getImageInfo().getTimestamp(), image.getWidth(), image.getHeight(),
                                    crop.left, crop.top, crop.right, crop.bottom, image.getImageInfo().getRotationDegrees(),
                                    image.getFormat() == ImageFormat.YUV_420_888, planes);
                            if (changed) handler.post(() -> { if (cameraHealth.isCurrent(token)) renderCamera(); });
                        } catch (RuntimeException failure) {
                            if (cameraHealth.fail(token)) handler.post(() -> {
                                if (cameraHealth.isState(token, SourceHealth.State.FAILED)) {
                                    boolean released = releaseCamera();
                                    if (released) renderCamera();
                                    else cameraStatus.setText("Camera: release failed. Force stop Floodlight in app settings and check the camera indicator.");
                                }
                            });
                        } finally { image.close(); }
                    });
                    Camera bound = cameraProvider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, imageAnalysis);
                    try {
                        Camera2CameraInfo info=Camera2CameraInfo.from(bound.getCameraInfo());
                        livePanel.cameraFov(fieldOfView(info, true), fieldOfView(info, false));
                        Integer source=info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE);
                        liveCapture.cameraTimestampSource(token, source == null ? null : source == CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME);
                    } catch (RuntimeException ignored) { liveCapture.cameraTimestampSource(token, null); }
                } catch (Exception failure) {
                    if (cameraHealth.fail(token)) renderCamera();
                    if (!releaseCamera()) cameraStatus.setText("Camera: release failed. Force stop Floodlight in app settings and check the camera indicator.");
                }
            }, ContextCompat.getMainExecutor(this));
        } catch (RuntimeException failure) {
            if (cameraHealth.fail(token)) renderCamera();
            if (!releaseCamera()) cameraStatus.setText("Camera: release failed. Force stop Floodlight in app settings and check the camera indicator.");
        }
    }

    private void startAudio() {
        if (sessions.microphone.hasFailed()) {
            audioStatus.setText("Microphone: release failed. Force stop Floodlight in app settings and check the microphone indicator.");
            return;
        }
        SourceHealth.State state = audioHealth.state();
        if (state == SourceHealth.State.STARTING || state == SourceHealth.State.ACTIVE ||
                state == SourceHealth.State.DEGRADED) return;
        if (audioProbe != null || sessions.microphone.isBusy()) {
            audioStatus.setText("Microphone: previous check may still be stopping. Select Check microphone to retry.");
            return;
        }
        final long token = audioHealth.start(SystemClock.elapsedRealtime());
        AudioProbe probe = new AudioProbe(token, audioStopExecutor, new AudioProbe.Listener() {
            @Override public void onReceipt(long generation, long timeMs, short[] samples, int count,
                                            long readStartFrame, long timestampFrame, long timestampNs) {
                if (!audioHealth.isCurrent(generation)) return;
                boolean changed = audioHealth.received(generation, timeMs);
                liveCapture.audio(generation, timeMs, samples, count, readStartFrame, timestampFrame, timestampNs);
                if (!liveCapture.inferenceEnabled()) liveCapture.audioMappingStatus(generation, readStartFrame + count, timestampFrame, timestampNs, SystemClock.elapsedRealtimeNanos());
                if (changed) handler.post(() -> { if (audioHealth.isCurrent(generation)) renderAudio(); });
            }
            @Override public void onFailure(long generation) {
                if (audioHealth.fail(generation)) {
                    liveCapture.audioStop(generation);
                    handler.post(() -> {
                        if (audioHealth.isState(generation, SourceHealth.State.FAILED)) renderAudio();
                    });
                }
            }
            @Override public void onClosed(AudioProbe closed, boolean released) {
                sessions.microphone.release(closed, released);
                handler.post(() -> {
                    if (audioProbe != closed) return;
                    audioProbe = null;
                    if (!released) {
                        audioStatus.setText("Microphone: release failed. Force stop Floodlight in app settings and check the microphone indicator.");
                    } else if (audioHealth.state() == SourceHealth.State.STOPPED) {
                        audioStatus.setText("Microphone: stopped. Restart the check when ready.");
                    }
                });
            }
        });
        if (!sessions.microphone.acquire(probe)) {
            audioHealth.stop();
            audioStatus.setText(sessions.microphone.hasFailed()
                    ? "Microphone: release failed. Force stop Floodlight in app settings and check the microphone indicator."
                    : "Microphone: previous check may still be stopping. Select Check microphone to retry.");
            return;
        }
        audioProbe = probe;
        liveCapture.audioStart(token);
        livePanel.audioStarted(token);
        renderAudio();
        new Thread(probe, "floodlight-microphone-check").start();
    }

    private void stopSensors() {
        boolean cameraStarted = cameraHealth.state() != SourceHealth.State.STOPPED;
        boolean audioStarted = audioHealth.state() != SourceHealth.State.STOPPED;
        cameraHealth.stop();
        audioHealth.stop();
        liveCapture.cameraStop();
        liveCapture.audioStop();
        livePanel.cameraStopped();
        livePanel.audioStopped();
        boolean cameraReleased = releaseCamera();
        if (audioProbe != null) audioProbe.stop();
        if (!cameraReleased || sessions.cameraReleaseFailed()) cameraStatus.setText("Camera: release failed. Force stop Floodlight in app settings and check the camera indicator.");
        else if (cameraStarted) cameraStatus.setText("Camera: stopped. Restart the check when ready.");
        if (sessions.microphone.hasFailed()) audioStatus.setText("Microphone: release failed. Force stop Floodlight in app settings and check the microphone indicator.");
        else if (audioStarted) audioStatus.setText(audioProbe == null
                ? "Microphone: stopped. Restart the check when ready."
                : "Microphone: stopping; waiting for capture release.");
    }

    private boolean releaseCamera() {
        liveCapture.cameraStop();
        livePanel.cameraStopped();
        ImageAnalysis analysis = imageAnalysis;
        imageAnalysis = null;
        if (analysis == null) return true;
        boolean released = true;
        try { analysis.clearAnalyzer(); } catch (RuntimeException failure) { released = false; }
        try {
            if (cameraProvider != null) cameraProvider.unbind(analysis);
        } catch (RuntimeException failure) { released = false; }
        if (!released) sessions.markCameraReleaseFailed();
        return released;
    }

    private void renderCaptureMode() {
        boolean enabled = liveCapture.isEnabled();
        captureToggle.setText(enabled ? "Disable memory-only capture checks" : "Enable memory-only capture checks");
        captureStatus.setText(liveCapture.inferenceEnabled()
                ? "Capture data is going to live AI in memory, then discarded."
                : enabled
                ? "Memory-only capture checks enabled. Start camera or microphone checks separately. Data is discarded; inference and spoken warnings unavailable."
                : "Capture pipeline: off. Inference and spoken warnings unavailable.");
    }

    private void renderCaptureMetrics(long nowMs) {
        warningDispatch.observeStatus(liveCapture.inferenceEnabled() ? null : PerceptionWorker.Status.UNAVAILABLE);
        LiveCapturePipeline.Snapshot s = liveCapture.snapshot(nowMs);
        Runtime runtime = Runtime.getRuntime();
        long managed = Math.max(0, runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024);
        long nativeMb = Math.max(0, Debug.getNativeHeapAllocatedSize()) / (1024 * 1024);
        String cameraAge = s.cameraAgeMs < 0 ? "unavailable" : s.cameraAgeMs + " ms";
        String audioAge = s.audioAgeMs < 0 ? "unavailable" : s.audioAgeMs + " ms";
        captureMetrics.setText(String.format(Locale.US,
                "Receipt rate %.1f fps; camera receipt age %s; microphone receipt age %s. Frame check %s; audio check %s. Memory-only copies: frames %d, audio blocks %d; skipped frames %d; rejected frames %d, audio blocks %d. Managed heap %d MiB; native heap %d MiB. Last camera timestamps ordered: %s; latest audio timestamp anchor seen: %s. Audio window aggregation held until clock alignment is verified. Camera2 REALTIME source reported: %s. Camera clock domain and audio timestamp alignment unverified; capture age unavailable. Fresh inference FPS and decision or dispatch latency unavailable. Process memory unavailable; native heap is not process memory. %s",
                s.receiptFps, cameraAge, audioAge, s.cameraCheck, s.audioCheck, s.cameraCopied, s.audioCopied, s.cameraDropped,
                s.cameraInvalid, s.audioInvalid, managed, nativeMb, s.cameraSourceOrdered ? "yes" : "unverified", s.audioTimestampSeen ? "yes" : "no", s.cameraRealtimeReported == null ? "unknown" : s.cameraRealtimeReported ? "yes" : "no",
                liveCapture.inferenceEnabled() ? "Live AI results are in their own section." : "Live AI is off; inference and spoken warnings unavailable."));
    }

    private void renderCamera() { cameraStatus.setText(describe("Camera", cameraHealth.state())); }
    private void renderAudio() { audioStatus.setText(describe("Microphone", audioHealth.state())); }

    private static String describe(String source, SourceHealth.State state) {
        switch (state) {
            case STARTING: return source + ": starting check; waiting for input.";
            case ACTIVE: return source + ": receiving data; quality is not verified. No hazard alerts are available.";
            case DEGRADED: return source + ": no recent input; check degraded. No hazard alerts are available.";
            case FAILED: return source + ": check failed. No hazard alerts are available.";
            default: return source + ": stopped.";
        }
    }

    private String asset(String name) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                getAssets().open(name), StandardCharsets.UTF_8))) {
            StringBuilder text = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) text.append(line).append('\n');
            return text.toString();
        }
    }

    private void runReplay() {
        try (InputStreamReader input = new InputStreamReader(getAssets().open("replay.csv"), StandardCharsets.UTF_8)) {
            String output = Replay.run(input);
            String boundaryOutput;
            try (InputStreamReader boundaries = new InputStreamReader(
                    getAssets().open("replay-boundaries.csv"), StandardCharsets.UTF_8)) {
                boundaryOutput = Replay.run(boundaries);
            }
            boolean matches = output.equals(asset("expected.csv")) &&
                    boundaryOutput.equals(asset("expected-boundaries.csv"));
            status.setText(matches ? "Replay passed: matches desktop fixture." : "Replay failed: output differs from desktop fixture.");
            details.setText("Source, capture milliseconds, processing milliseconds, decision:\n" + output +
                    "Boundary fixture:\n" + boundaryOutput);
        } catch (IOException | RuntimeException error) {
            status.setText("Replay failed: fixture could not be processed.");
            details.setText(error.getClass().getSimpleName());
        }
    }
}
