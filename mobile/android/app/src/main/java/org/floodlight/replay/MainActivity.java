package org.floodlight.replay;

import android.Manifest;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.hardware.camera2.CameraCharacteristics;
import android.media.AudioManager;
import android.os.Debug;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.util.SizeF;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import kotlin.Unit;
import kotlin.jvm.functions.Function1;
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
import org.floodlight.replay.notices.Notices;
import org.floodlight.replay.output.WarningDispatchCoordinator;
import org.floodlight.replay.capture.ExternalCamera;
import org.floodlight.replay.capture.StillCamera;
import org.floodlight.replay.capture.VideoSource;
import org.floodlight.replay.pace.PacePanel;
import org.floodlight.replay.route.RoutePanel;
import org.floodlight.replay.tools.Buzz;
import org.floodlight.replay.tools.ToolsPanel;
import org.floodlight.replay.voice.Spoken;
import org.floodlight.replay.voice.VoicePanel;
import org.floodlight.replay.ui.AppShell;
import org.floodlight.replay.ui.Ui;
import org.floodlight.replay.perception.PerceptionWorker;
import org.floodlight.replay.integration.IntegratedDiagnostic;
import org.floodlight.replay.integration.SyntheticChainDiagnostic;
import org.floodlight.replay.modelio.TypedModelDiagnostic;

/** Synthetic replay, supervised sensor diagnostics and experimental live AI; foreground only. */
public final class MainActivity extends ComponentActivity {
    private static final int CAMERA_REQUEST = 1;
    private static final int AUDIO_REQUEST = 2;
    private static final int LIVE_REQUEST = 3;
    private static final int LOCATION_REQUEST = 4;
    private static final int ROUTE_FILE = 5;
    private static final int PICTURE_REQUEST = 6;
    private static final int VOICE_REQUEST = 7;
    private static final String SETTINGS = "Settings", CHECKS = "Checks", PACE = "Your pace";
    private static final String ASSIST = "Assist", NOTICES = "Open-source notices";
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
    LivePanel livePanel; // Also read by the phone tests.
    private RoutePanel routePanel;
    private PacePanel pacePanel;
    private ToolsPanel toolsPanel;
    VoicePanel voicePanel;
    private boolean voiceMicrophone;
    private StillCamera stillCamera;
    private ExternalCamera externalCamera;
    private Runnable afterPermission;
    private boolean assistOn, routeOn, paceOn, toolOn;
    private Ui ui;
    private AppShell shell;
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
            routePanel.tick();
            toolsPanel.tick();
            handler.postDelayed(this, livePanel.isOn() ? 80 : 250);
        }
    };

    @Override public void onCreate(Bundle state) {
        // Android 15 draws behind the system bars; do the same everywhere and pad for them below.
        SystemBarStyle bars = SystemBarStyle.dark(Color.TRANSPARENT);
        EdgeToEdge.enable(this, bars, bars);
        super.onCreate(state);
        sessions = (DiagnosticApplication) getApplication();
        ui = new Ui(this);
        shell = new AppShell(ui);
        LinearLayout assist = shell.page(ASSIST, R.drawable.ic_watch);
        LinearLayout tools = shell.page("Tools", R.drawable.ic_tools);
        LinearLayout route = shell.page("Route", R.drawable.ic_route);
        LinearLayout settings = shell.page(SETTINGS, R.drawable.ic_settings);
        LinearLayout pace = shell.page(PACE, 0);
        LinearLayout layout = shell.page(CHECKS, 0);
        LinearLayout notices = shell.page(NOTICES, 0);
        Buzz buzz = new Buzz(this);
        stillCamera = new StillCamera(this, cameraExecutor, handler);
        ui.heading(assist, "Floodlight", 32f, 0);
        ui.text(assist, "Experimental obstacle and sound alerts", 17f, Ui.SOFT, false, 0);
        ui.heading(settings, SETTINGS, 32f, 0);
        ui.button(settings, "Measure my pace", false, 12).setOnClickListener(view -> shell.show(PACE));
        ui.button(settings, "Open checks for testers", false, 12).setOnClickListener(view -> shell.show(CHECKS));
        ui.heading(layout, CHECKS, 32f, 0);
        ui.button(layout, "Back to settings", false, 12).setOnClickListener(view -> shell.show(SETTINGS));
        pacePanel = new PacePanel(this, ui, pace, handler, buzz, new PacePanel.Host() {
            @Override public void say(String text) { livePanel.tell(text); livePanel.updateRanger(); }
            @Override public void withLocation(Function1<? super Boolean, Unit> action) { askLocation(action); }
            @Override public void active(boolean on) { paceOn = on; keepAwake(); }
            @Override public void done() { shell.show(ASSIST); }
        });
        ui.text(layout, "Replays and sensor checks for testers. They use made-up data unless they name the camera or microphone.", 17f, Ui.SOFT, false, 4);
        livePanel = new LivePanel(this, ui, assist, settings, liveCapture, handler, new LivePanel.Host() {
            @Override public void startSensors(boolean sound) { startLiveSensors(sound); }
            @Override public void stopSensors() { MainActivity.this.stopSensors(); }
            @Override public boolean mayRestart(boolean camera) {
                // Taking a picture pauses the live camera for a while.
                return resumed && (camera ? granted(Manifest.permission.CAMERA) && !sessions.cameraReleaseFailed() && !stillCamera.getBusy()
                        : granted(Manifest.permission.RECORD_AUDIO) && !sessions.microphone.hasFailed());
            }
            @Override public boolean microphoneBlocked() { AudioProbe probe = audioProbe; return probe != null && probe.silenced; }
            @Override public boolean sensorBroken(boolean camera) { return camera ? sessions.cameraReleaseFailed() : sessions.microphone.hasFailed(); }
            @Override public void switchSensor(boolean camera, boolean on) {
                if (on) startSensor(camera ? CAMERA_REQUEST : AUDIO_REQUEST);
                else if (camera) stopCamera();
                else stopAudio();
            }
            @Override public void keepScreenOn(boolean on) {
                assistOn = on;
                keepAwake();
                renderCaptureMode();
            }
            @Override public Double paceM() { return pacePanel.getPaceM(); }
            @Override public double phoneHeightM() { return pacePanel.getHeightM(); }
        }, earcon -> {
            EarconSound sound = new EarconSound(earcon);
            return new AlertVoice.Tone() {
                @Override public boolean start() { return sound.start(); }
                @Override public void stop() { sound.stop(); }
                @Override public void release() { sound.release(); }
            };
        }, buzz);
        toolsPanel = new ToolsPanel(this, ui, tools, handler, livePanel, buzz, new ToolsPanel.Host() {
            @Override public void picture(Function1<? super Bitmap, Unit> done) { takePicture(done); }
            @Override public void active(boolean on) { toolOn = on; keepAwake(); }
        });
        routePanel = new RoutePanel(this, ui, route, handler, new RoutePanel.Host() {
            @Override public void chooseFile() {
                // Any type: few apps label map or GPX files correctly.
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), ROUTE_FILE);
            }
            @Override public void withLocation(Function1<? super Boolean, Unit> action) { askLocation(action); }
            @Override public void say(String text) { livePanel.tell(text, 8000, "route"); }
            @Override public void hush() { livePanel.cancel("route"); }
            @Override public void buzz() { buzz.warn(); }
            @Override public Double paceM() { return pacePanel.getPaceM(); }
            @Override public void active(boolean on) { routeOn = on; keepAwake(); }
        });
        ui.text(assist, "Use it only while standing or sitting still, with someone beside you and away from traffic. It gives no crossing advice. Keep using your cane or guide dog.", 16f, Ui.SOFT, false, 20);
        voicePanel = new VoicePanel(this, ui, shell.getDock(), handler, buzz, livePanel, toolsPanel, routePanel, pacePanel, new VoicePanel.Host() {
            @Override public void microphone(Function1<? super Boolean, Unit> ready) { askMicrophone(ready); }
            @Override public void done() { if (voiceMicrophone) { voiceMicrophone = false; if (!livePanel.isOn() || livePanel.getCameraOnly()) stopAudio(); } }
            @Override public void show(String page) { shell.show(page); }
        });
        if (state == null) handler.postDelayed(() -> { if (resumed) voicePanel.welcome(); }, 1200);
        ui.heading(settings, "Spoken commands", 22f, 24);
        ui.text(ui.card(settings, 12, Ui.SURFACE), "This is an early version. It often mishears, especially accents it does not know, so check what it says it heard. Hold the volume up button, press a headset button, or select Speak a command. The phone ticks when it is listening. " + Spoken.HELP, 17f, Ui.SOFT, false, 0);
        addPractice(settings);
        addCommands(settings);
        ui.heading(settings, "Privacy", 22f, 24);
        ui.text(ui.card(settings, 12, Ui.SURFACE), "Pictures and sound stay in this phone's memory and are discarded right away. Nothing seen or heard is saved, and the app has no internet permission. If you allow speech, words to be spoken go to this phone's separate speech app, including text read from pages. Location is used only while route guidance or an outdoor pace measurement runs. Your settings, pace length and phone height are saved on this phone.", 17f, Ui.SOFT, false, 0);
        ui.button(settings, NOTICES, false, 24).setOnClickListener(view -> shell.show(NOTICES));
        Notices.fill(ui, notices, NOTICES, () -> shell.show(SETTINGS));
        Button run = button(layout, "Run offline replay");
        status = statusView(layout);
        status.setText("Ready to run synthetic replay.");
        details = ui.text(layout, "", 16f, Ui.SOFT, false, 0);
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
        captureMetrics = ui.text(layout, "Receipt metrics not yet available. Capture clocks unverified.", 16f, Ui.SOFT, false, 0);
        captureToggle.setOnClickListener(view -> {
            if (!resumed) return;
            if (livePanel.isOn()) { captureStatus.setText("Stop Assist before changing the capture checks."); return; }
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
        camera.setOnClickListener(view -> requestSensor(CAMERA_REQUEST));
        audio.setOnClickListener(view -> requestSensor(AUDIO_REQUEST));
        stop.setOnClickListener(view -> { livePanel.stop(); stopSensors(); });
        shell.show(state != null ? state.getString("page", ASSIST) : pacePanel.getNeeded() ? PACE : ASSIST);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                String page = shell.getCurrent();
                if (page.equals(CHECKS) || page.equals(PACE) || page.equals(NOTICES)) shell.show(SETTINGS);
                else if (!page.equals(ASSIST)) shell.show(ASSIST);
                else moveTaskToBack(true);
            }
        });
        setContentView(shell.getRoot());
    }

    private void addPractice(LinearLayout settings) {
        TextView label = ui.heading(settings, "Practice alert sound", 22f, 24);
        LinearLayout layout = ui.card(settings, 12, Ui.SURFACE);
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

    private void addCommands(LinearLayout settings) {
        TypedCommandSession commands = new TypedCommandSession(
                () -> cameraStatus.getText() + " " + audioStatus.getText() + " " + outputStatus.getText(),
                () -> toneProbe.stopIfPlaying(" by command.") | livePanel.silence(),
                () -> livePanel.isOn() ? livePanel.describe() : "Live hazard detection is unavailable.");
        TextView label = ui.heading(settings, "Typed command", 22f, 24);
        LinearLayout layout = ui.card(settings, 12, Ui.SURFACE);
        EditText entry = new EditText(this);
        entry.setId(View.generateViewId());
        entry.setSingleLine(true);
        entry.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        entry.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        entry.setSaveEnabled(false);
        entry.setMinimumHeight((int) (48 * getResources().getDisplayMetrics().density));
        layout.addView(entry);
        label.setLabelFor(entry.getId());
        Button send = button(layout, "Send command");
        TextView reply = statusView(layout);
        reply.setText("Type help for commands. Spoken commands have their own button.");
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
        return ui.button(layout, text, false, 16);
    }

    private TextView statusView(LinearLayout layout) {
        return ui.status(layout, "", 18f, 8);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("page", shell.getCurrent());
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
        livePanel.stop("Stopped", "Assist stops when you leave the app.");
        routePanel.stop("Guidance stopped because you left the app.");
        toolsPanel.stop("");
        pacePanel.stop("Stopped because you left the app.");
        voicePanel.stop();
        stillCamera.cancel();
        livePanel.silence();
        liveCapture.setEnabled(false);
        renderCaptureMode();
        stopSensors();
        toneProbe.stopIfPlaying(" when the app left the foreground.");
        super.onPause();
    }

    @Override protected void onDestroy() {
        livePanel.destroy();
        routePanel.destroy();
        toolsPanel.destroy();
        voicePanel.destroy();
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

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == ROUTE_FILE && resultCode == RESULT_OK && data != null && data.getData() != null) routePanel.chosen(data.getData());
    }

    private void askMicrophone(Function1<? super Boolean, Unit> ready) {
        if (granted(Manifest.permission.RECORD_AUDIO)) { startVoiceAudio(ready, 20); return; }
        afterPermission = () -> { if (granted(Manifest.permission.RECORD_AUDIO)) startVoiceAudio(ready, 20); else ready.invoke(false); };
        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, VOICE_REQUEST);
    }

    private boolean listening() {
        SourceHealth.State now = audioHealth.state();
        return now == SourceHealth.State.STARTING || now == SourceHealth.State.ACTIVE || now == SourceHealth.State.DEGRADED;
    }

    /** Waits briefly when the microphone is still closing after an earlier use. */
    private void startVoiceAudio(Function1<? super Boolean, Unit> ready, int tries) {
        if (!listening()) { startSensor(AUDIO_REQUEST); if (listening()) voiceMicrophone = true; }
        if (listening()) ready.invoke(true);
        else if (tries > 0 && resumed) handler.postDelayed(() -> startVoiceAudio(ready, tries - 1), 100);
        else ready.invoke(false);
    }

    /** Holding volume up, or a headset button, starts a spoken command. A short press still changes the volume. */
    @Override public boolean onKeyDown(int code, KeyEvent event) {
        if (code == KeyEvent.KEYCODE_VOLUME_UP) { event.startTracking(); return true; }
        if (code == KeyEvent.KEYCODE_HEADSETHOOK || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            if (event.getRepeatCount() == 0) voicePanel.press();
            return true;
        }
        return super.onKeyDown(code, event);
    }
    @Override public boolean onKeyLongPress(int code, KeyEvent event) {
        if (code != KeyEvent.KEYCODE_VOLUME_UP) return super.onKeyLongPress(code, event);
        voicePanel.press();
        return true;
    }
    @Override public boolean onKeyUp(int code, KeyEvent event) {
        if (code != KeyEvent.KEYCODE_VOLUME_UP) return super.onKeyUp(code, event);
        if (event.isTracking() && !event.isCanceled())
            ((AudioManager) getSystemService(AUDIO_SERVICE)).adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI);
        return true;
    }

    private void askLocation(Function1<? super Boolean, Unit> action) {
        if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) { action.invoke(true); return; }
        afterPermission = () -> action.invoke(granted(Manifest.permission.ACCESS_FINE_LOCATION));
        requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, LOCATION_REQUEST);
    }

    private void takePicture(Function1<? super Bitmap, Unit> done) {
        if (sessions.videoSource != null) {
            if (externalCamera != null) { byte[] jpeg = externalCamera.getLatest(); done.invoke(jpeg == null ? null : ExternalCamera.Companion.decode(jpeg, 2600)); }
            else done.invoke(null);
        } else if (granted(Manifest.permission.CAMERA)) stillCamera.take(done);
        else {
            afterPermission = () -> { if (granted(Manifest.permission.CAMERA)) stillCamera.take(done); else done.invoke(null); };
            requestPermissions(new String[]{Manifest.permission.CAMERA}, PICTURE_REQUEST);
        }
    }

    private void keepAwake() {
        if (assistOn || routeOn || paceOn || toolOn) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == LOCATION_REQUEST || requestCode == PICTURE_REQUEST || requestCode == VOICE_REQUEST) {
            Runnable next = afterPermission; afterPermission = null;
            if (next != null) next.run();
            return;
        }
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

    private void startLiveSensors(boolean sound) {
        if (!sound) {
            if (granted(Manifest.permission.CAMERA)) startGrantedSensors();
            else requestPermissions(new String[]{Manifest.permission.CAMERA}, LIVE_REQUEST);
        } else if (granted(Manifest.permission.CAMERA) && granted(Manifest.permission.RECORD_AUDIO)) startGrantedSensors();
        else requestPermissions(new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO}, LIVE_REQUEST);
    }

    /** Each sensor works without the other; a denied one is reported as unavailable. */
    private void startGrantedSensors() {
        if (granted(Manifest.permission.CAMERA)) startSensor(CAMERA_REQUEST);
        else cameraStatus.setText("Camera: permission denied; check unavailable.");
        if (livePanel.getCameraOnly()) return;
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
        livePanel.setPhoneCamera(sessions.videoSource == null);
        if (sessions.videoSource != null) { startExternal(sessions.videoSource, token); return; }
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

    private void startExternal(VideoSource source, long token) {
        kotlin.Pair<Double, Double> view = source.getFieldOfView();
        livePanel.cameraFov(view == null ? Double.NaN : view.getFirst(), view == null ? Double.NaN : view.getSecond());
        externalCamera = new ExternalCamera(source, token, liveCapture, receipt -> {
            if (cameraHealth.received(token, receipt)) handler.post(() -> { if (cameraHealth.isCurrent(token)) renderCamera(); });
            return Unit.INSTANCE;
        }, () -> {
            handler.post(() -> { if (cameraHealth.fail(token)) { releaseCamera(); renderCamera(); } });
            return Unit.INSTANCE;
        });
        try { externalCamera.start(); }
        catch (RuntimeException failure) { if (cameraHealth.fail(token)) renderCamera(); releaseCamera(); }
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
                voicePanel.samples(samples, count);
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

    private void stopSensors() { stopCamera(); stopAudio(); }

    private void stopCamera() {
        boolean cameraStarted = cameraHealth.state() != SourceHealth.State.STOPPED;
        cameraHealth.stop();
        liveCapture.cameraStop();
        livePanel.cameraStopped();
        boolean cameraReleased = releaseCamera();
        if (!cameraReleased || sessions.cameraReleaseFailed()) cameraStatus.setText("Camera: release failed. Force stop Floodlight in app settings and check the camera indicator.");
        else if (cameraStarted) cameraStatus.setText("Camera: stopped. Restart the check when ready.");
    }

    private void stopAudio() {
        boolean audioStarted = audioHealth.state() != SourceHealth.State.STOPPED;
        audioHealth.stop();
        liveCapture.audioStop();
        livePanel.audioStopped();
        if (audioProbe != null) audioProbe.stop();
        if (sessions.microphone.hasFailed()) audioStatus.setText("Microphone: release failed. Force stop Floodlight in app settings and check the microphone indicator.");
        else if (audioStarted) audioStatus.setText(audioProbe == null
                ? "Microphone: stopped. Restart the check when ready."
                : "Microphone: stopping; waiting for capture release.");
    }

    private boolean releaseCamera() {
        liveCapture.cameraStop();
        livePanel.cameraStopped();
        if (externalCamera != null) {
            try { externalCamera.stop(); } catch (RuntimeException failure) { sessions.markCameraReleaseFailed(); }
            externalCamera = null;
        }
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
