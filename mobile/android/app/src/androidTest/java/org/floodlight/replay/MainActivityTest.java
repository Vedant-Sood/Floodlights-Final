package org.floodlight.replay;

import android.Manifest;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.test.ActivityInstrumentationTestCase2;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.List;
import org.floodlight.replay.earcons.Earcon;

/** Exercises the actual launcher activity and OS permissions on Android. */
@SuppressWarnings("deprecation")
public class MainActivityTest extends ActivityInstrumentationTestCase2<MainActivity> {
    /** Generous because software-emulated devices take over ten seconds to show a system prompt. */
    private static final long WAIT_MS = 60000;

    public MainActivityTest() { super(MainActivity.class); }

    private Object speechBefore;
    private boolean cameraOnlyBefore;
    private boolean speakBefore, skippedBefore, knownBefore;
    private float paceBefore, heightBefore;
    private android.content.SharedPreferences settings() {
        return getInstrumentation().getTargetContext().getSharedPreferences("settings", android.content.Context.MODE_PRIVATE);
    }
    /** Tests start with speech off and give the owner's choice back afterwards. */
    @Override protected void setUp() throws Exception {
        super.setUp();
        // The previous test's microphone check may still be closing; the app would say so.
        DiagnosticApplication app = (DiagnosticApplication) getInstrumentation().getTargetContext().getApplicationContext();
        for (int i = 0; i < 100 && app.microphone.isBusy(); i++) SystemClock.sleep(50);
        speakBefore = settings().getBoolean("speak-alerts", false);
        speechBefore = settings().getAll().get("speech-ok"); cameraOnlyBefore = settings().getBoolean("camera-only", false);
        paceBefore = settings().getFloat("pace-m", 0); heightBefore = settings().getFloat("phone-height-m", 0);
        skippedBefore = settings().getBoolean("pace-skipped", false); knownBefore = settings().getBoolean("voice-known", false);
        settings().edit().putBoolean("speech-ok", true).putBoolean("camera-only", false).putBoolean("speak-alerts", false).remove("pace-m").remove("phone-height-m").putBoolean("pace-skipped", true).putBoolean("voice-known", true).commit();
        app.videoSource = null;
    }
    @Override protected void tearDown() throws Exception {
        super.tearDown();
        android.content.SharedPreferences.Editor edit = settings().edit().putBoolean("speak-alerts", speakBefore).putBoolean("camera-only", cameraOnlyBefore).putBoolean("pace-skipped", skippedBefore).putBoolean("voice-known", knownBefore);
        if (paceBefore > 0) edit.putFloat("pace-m", paceBefore); else edit.remove("pace-m");
        if (heightBefore > 0) edit.putFloat("phone-height-m", heightBefore); else edit.remove("phone-height-m");
        if (speechBefore == null) edit.remove("speech-ok"); else edit.putBoolean("speech-ok", (Boolean) speechBefore);
        edit.commit();
        ((DiagnosticApplication) getInstrumentation().getTargetContext().getApplicationContext()).videoSource = null;
    }

    public void testPracticeRouteRunsToItsEndWithoutLocation() throws Throwable {
        View root = getActivity().getWindow().getDecorView();
        click(root, "Start guidance");
        assertNotNull(findText(root, "Choose where to go first."));
        click(root, "Practice with a made-up route");
        assertNotNull(findText(root, "Practice only. Made-up route and positions."));
        waitForText(root, "In about 20 meters. Possible crossing nearby. Pause and assess independently.");
        waitForText(root, "You are off the route. It is about 20 meters to the east.");
        waitForText(root, "Back on the route.");
        waitForText(root, "Destination nearby. Verify independently.");
        assertNotNull(findText(root, "Location is off."));
        assertNotNull(findText(root, "Start guidance"));
    }

    /** A made-up city grid of 40,000 corners, read with the phone's own XML parser. */
    public void testPlansOnALargeMap() throws Exception {
        final int side = 200;
        StringBuilder xml = new StringBuilder("<?xml version='1.0' encoding='UTF-8'?><osm version='0.6'>");
        for (int i = 0; i < side * side; i++)
            xml.append("<node id='").append(i + 1).append("' lat='").append(i / side * 0.0005).append("' lon='").append(i % side * 0.0005).append("'/>");
        for (int way = 0; way < 2 * side; way++) {
            xml.append("<way id='").append(way + 1).append("'>");
            for (int k = 0; k < side; k++) xml.append("<nd ref='").append((way < side ? way * side + k : k * side + way - side) + 1).append("'/>");
            xml.append("<tag k='highway' v='residential'/><tag k='name' v='Street ").append(way).append("'/></way>");
        }
        long start = SystemClock.elapsedRealtime();
        org.floodlight.replay.route.OsmMap map = org.floodlight.replay.route.OsmMap.Companion.read(
                new java.io.ByteArrayInputStream(xml.append("</osm>").toString().getBytes("UTF-8")));
        long read = SystemClock.elapsedRealtime();
        org.floodlight.replay.route.Route route = map.plan(new org.floodlight.replay.route.Point(0, 0), new org.floodlight.replay.route.Point(0.05, 0.05));
        report("large_map", "read " + (read - start) + " ms, planned " + (SystemClock.elapsedRealtime() - read) + " ms");
        assertNotNull(route);
        assertEquals(11120, route.getTotalM(), 60);
        assertFalse(map.search("street 7", null).isEmpty());
    }

    /** The phone's own voice speaks into a private file, which is then recognized. No microphone is involved. */
    public void testRecognizesSpokenCommands() throws Exception {
        android.content.Context app = getInstrumentation().getTargetContext();
        String[] names = app.getAssets().list("models");
        if (names == null || !java.util.Arrays.asList(names).contains("voice-encoder.onnx")) return;
        java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(1);
        int[] result = {-1};
        android.speech.tts.TextToSpeech voice = new android.speech.tts.TextToSpeech(app, status -> { result[0] = status; ready.countDown(); });
        java.io.File file = new java.io.File(app.getCacheDir(), "voice-test.wav");
        try {
            if (!ready.await(10, java.util.concurrent.TimeUnit.SECONDS) || result[0] != 0) return;
            voice.setLanguage(java.util.Locale.US);
            org.floodlight.replay.voice.Spoken spoken = new org.floodlight.replay.voice.Spoken(
                    java.util.Arrays.asList("chair", "cup", "cell phone"), java.util.Arrays.asList("bathroom", "hallway", "kitchen"));
            long opening = SystemClock.elapsedRealtime();
            org.floodlight.replay.voice.Ears ears = new org.floodlight.replay.voice.Ears(app, spoken.phrases());
            long first = SystemClock.elapsedRealtime() - opening; ears.close();
            opening = SystemClock.elapsedRealtime();
            ears = new org.floodlight.replay.voice.Ears(app, spoken.phrases());
            report("voice_models", "opened in " + first + " ms, then in " + (SystemClock.elapsedRealtime() - opening) + " ms");
            String[][] wanted = {{"Read text", "READ"}, {"Find my cup", "FIND"}, {"Find the bathroom", "FIND"}, {"What room is this", "ROOM"},
                    {"Describe what is around me", "DESCRIBE"}, {"Stop", "STOP"}, {"Take me to the library", "GO_TO"}, {"Help", "HELP"},
                    {"Start guidance", "START_GUIDANCE"}, {"Stop guidance", "STOP_GUIDANCE"}, {"Yes", "YES"}};
            StringBuilder report = new StringBuilder(); int right = 0, sure = 0;
            for (String[] pair : wanted) {
                java.util.concurrent.CountDownLatch written = new java.util.concurrent.CountDownLatch(1);
                voice.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() {
                    @Override public void onStart(String id) { }
                    @Override public void onDone(String id) { written.countDown(); }
                    @Override public void onError(String id) { }
                });
                voice.synthesizeToFile(pair[0], null, file, pair[0]);
                assertTrue("the phone's voice did not answer", written.await(15, java.util.concurrent.TimeUnit.SECONDS));
                float[] sound = wav(file);
                long start = SystemClock.elapsedRealtime();
                org.floodlight.replay.voice.Heard heard = ears.hear(sound);
                assertNotNull("the list recognizer did not run", heard.getSecond());
                org.floodlight.replay.voice.Command command = spoken.parse(heard.getFirst());
                if (org.floodlight.replay.voice.Spoken.Companion.sure(command, spoken.parseList(heard.getSecond()))) sure++;
                report.append(heard.getFirst()).append(" | ").append(heard.getSecond()).append(" (").append(SystemClock.elapsedRealtime() - start).append(" ms) / ");
                if (command.getAction().name().equals(pair[1])) right++;
            }
            ears.close();
            report("spoken_commands", right + " of " + wanted.length + ", " + sure + " without a question: " + report);
            assertTrue(report.toString(), right >= wanted.length - 1);
        } finally { voice.shutdown(); file.delete(); }
    }

    /** Mono 16-bit sound at any rate, as 16 kHz. */
    private static float[] wav(java.io.File file) throws java.io.IOException {
        java.nio.ByteBuffer data = java.nio.ByteBuffer.wrap(java.nio.file.Files.readAllBytes(file.toPath())).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int rate = data.getInt(24), start = 12;
        while (data.getInt(start) != 0x61746164) start += 8 + data.getInt(start + 4);
        int count = (data.limit() - start - 8) / 2;
        float[] out = new float[Math.min(96000, (int) ((long) count * 16000 / rate))];
        for (int i = 0; i < out.length; i++) {
            double at = (double) i * rate / 16000; int k = Math.min((int) at, count - 2); double part = at - k;
            out[i] = (float) ((data.getShort(start + 8 + 2 * k) * (1 - part) + data.getShort(start + 10 + 2 * k) * part) / 32768);
        }
        return out;
    }

    public void testSpokenWordsRunCommands() throws Throwable {
        MainActivity activity = getActivity();
        View root = activity.getWindow().getDecorView();
        assertTrue(findText(root, "Speak a command").isShown());
        say(activity, "Open settings.");
        assertTrue(findText(root, "Measure my pace").isShown()); assertNotNull(findText(root, "Settings page."));
        say(activity, "Measure my pace"); assertTrue(findText(root, "Your pace is not measured yet.").isShown());
        say(activity, "7 meters."); assertNotNull(findText(root, "Your pace is about 70 centimeters."));
        say(activity, "Take me to the library"); assertNotNull(startsWith(root, "First choose a map file"));
        say(activity, "Find my keys"); assertNotNull(startsWith(root, "I cannot look for keys yet."));
        say(activity, "Is it safe to cross?"); assertNotNull(startsWith(root, "I heard: Is it safe to cross?"));
        say(activity, "Stop."); assertNotNull(findText(root, "Stopped."));
    }
    private void say(MainActivity activity, String words) throws Throwable { say(activity, words, words); }
    private void say(MainActivity activity, String words, String listed) throws Throwable { runTestOnUiThread(() -> activity.voicePanel.heard(words, listed)); }

    /** Typed words. Commands that start or stop something wait for a yes when the recognizers disagree. */
    public void testUnsureCommandsAskFirst() throws Throwable {
        MainActivity activity = getActivity();
        View root = activity.getWindow().getDecorView();
        String question = "Did you say: turn on spoken alerts? Give another command and say yes or no.";
        android.widget.Switch speak = (android.widget.Switch) findText(root, "Speak alerts");
        say(activity, "Turn on spoken alerts.", "turn off spoken alerts");
        assertNotNull(findText(root, question)); assertFalse(speak.isChecked());
        say(activity, "No.");
        assertNotNull(findText(root, "Okay, I did nothing. Say the command again.")); assertFalse(speak.isChecked());
        say(activity, "Yes.");
        assertNotNull(startsWith(root, "There is no question to answer.")); assertFalse(speak.isChecked());
        say(activity, "Burn on spoke and alert.", "turn on spoken alerts");
        assertNotNull(findText(root, question)); assertFalse("acted on one recognizer", speak.isChecked());
        say(activity, "No.");
        assertFalse(speak.isChecked());
        say(activity, "Turn on spoken alerts.", null);
        assertNotNull(findText(root, question));
        say(activity, "Open settings.");
        say(activity, "Yes.");
        assertFalse("an old question was answered", speak.isChecked());
        say(activity, "Turn on spoken alerts.", "");
        say(activity, "Yes.");
        assertTrue(speak.isChecked()); assertNotNull(findText(root, "Spoken alerts are on."));
        say(activity, "Turn off spoken alerts.");
        assertFalse(speak.isChecked());
    }

    /** Presses the button in a quiet moment. Silence must end by itself and close the microphone. */
    /**
     * Skipped unless debug.floodlight.listen holds a number of commands. A computer speaks each one
     * after "listen_ready", so this uses the real microphone. Commands run and are then stopped.
     */
    public void testHearsCommandsSpokenAloudWhenRequested() throws Throwable {
        String wanted = property("debug.floodlight.listen");
        MainActivity activity = getActivity();
        if (wanted.isEmpty() || wanted.equals("0") || !modelsPackaged(activity)) return;
        for (String name : new String[] {"RECORD_AUDIO", "CAMERA"}) shell("pm grant org.floodlight.replay android.permission." + name);
        View root = activity.getWindow().getDecorView();
        for (int i = 0; i < Math.min(400, Integer.parseInt(wanted)); i++) {
            runTestOnUiThread(() -> { activity.voicePanel.setLastHeard(null); activity.voicePanel.press(); });
            waitForText(root, "Listening");
            SystemClock.sleep(700);
            report("listen_ready", "" + i);
            org.floodlight.replay.voice.Heard[] got = {null};
            for (long until = SystemClock.uptimeMillis() + 20_000; got[0] == null && SystemClock.uptimeMillis() < until; SystemClock.sleep(50))
                runTestOnUiThread(() -> got[0] = activity.voicePanel.getLastHeard());
            String result = "none";
            if (got[0] != null) {
                org.floodlight.replay.voice.Spoken spoken = activity.voicePanel.getSpoken();
                org.floodlight.replay.voice.Command command = spoken.parse(got[0].getFirst());
                org.floodlight.replay.voice.Command second = spoken.parseList(got[0].getSecond());
                org.floodlight.replay.voice.Command rescued = org.floodlight.replay.voice.Spoken.Companion.rescued(command, second);
                boolean sure = rescued == null && org.floodlight.replay.voice.Spoken.Companion.sure(command, second);
                if (rescued != null) command = rescued;
                result = command.getAction() + "|" + command.getText() + "|" + (sure ? "acts" : "asks") + "|" + got[0].getFirst() + "|" + got[0].getSecond();
            }
            report("listen_heard", i + "|" + result.replace('\n', ' '));
            runTestOnUiThread(() -> { activity.voicePanel.stop(); activity.voicePanel.heard("stop", "stop"); activity.livePanel.stop(); });
            SystemClock.sleep(1200);
        }
    }

    public void testListeningEndsAndReleasesTheMicrophone() throws Throwable {
        shell("pm grant org.floodlight.replay android.permission.RECORD_AUDIO");
        MainActivity activity = getActivity();
        View root = activity.getWindow().getDecorView();
        click(root, "Speak a command");
        waitForText(root, "Listening");
        waitForText(root, "Speak a command");
        waitForText(root, "Microphone: stopped. Restart the check when ready.");
        assertFalse(((DiagnosticApplication) activity.getApplication()).microphone.isBusy());
    }

    public void testRoomModelMatchesDesktop() throws Exception {
        android.content.Context app = getInstrumentation().getTargetContext();
        String[] names = app.getAssets().list("models");
        if (names == null || !java.util.Arrays.asList(names).contains("rooms.onnx")) return;
        android.graphics.Bitmap picture = android.graphics.BitmapFactory.decodeStream(app.getAssets().open("live-check.png"));
        float[] input = org.floodlight.replay.rooms.Rooms.Companion.input(0, picture.getWidth(), picture.getHeight(),
                org.floodlight.replay.capture.Pixels.Companion.of(picture).bgr());
        long start = SystemClock.elapsedRealtime(); float[] raw;
        long opened;
        try (org.floodlight.replay.live.LiveModel model = org.floodlight.replay.tools.ToolsPanel.openRooms(app)) {
            opened = SystemClock.elapsedRealtime();
            raw = model.run(new long[]{1, 3, 224, 224}, input).getData();
        }
        long done = SystemClock.elapsedRealtime();
        double sum = 0; int best = 0;
        for (int i = 0; i < raw.length; i++) { sum += Math.exp(raw[i]); if (raw[i] > raw[best]) best = i; }
        report("rooms", "opened in " + (opened - start) + " ms, ran in " + (done - opened) + " ms");
        assertEquals(176, best); assertEquals(0.2311, Math.exp(raw[best]) / sum, 0.05);
    }

    public void testReadsGeneratedText() throws Throwable {
        if (!readingPackaged()) return;
        android.graphics.Bitmap sign = android.graphics.Bitmap.createBitmap(1440, 1920, android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas canvas = new android.graphics.Canvas(sign);
        canvas.drawColor(0xFFEEEEEE);
        android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        canvas.rotate(4, 720, 960);
        paint.setTextSize(200); canvas.drawText("EXIT", 200, 500, paint);
        paint.setTextSize(90); canvas.drawText("Platform 4 to City Centre", 150, 900, paint); canvas.drawText("Open 9:30 - 17:45", 150, 1200, paint);
        long before = SystemClock.elapsedRealtime();
        String text = org.floodlight.replay.read.Reading.recognize(getInstrumentation().getTargetContext(), org.floodlight.replay.capture.Pixels.Companion.of(sign));
        report("reading", (SystemClock.elapsedRealtime() - before) + " ms: " + text.replace('\n', '/'));
        assertEquals("EXIT\nPlatform 4 to City Centre\nOpen 9:30 - 17:45", text);
        android.graphics.Matrix turn = new android.graphics.Matrix(); turn.postRotate(90);
        android.graphics.Bitmap side = android.graphics.Bitmap.createBitmap(sign, 0, 0, 1440, 1920, turn, true);
        assertEquals("sideways", text, org.floodlight.replay.read.Reading.recognize(getInstrumentation().getTargetContext(), org.floodlight.replay.capture.Pixels.Companion.of(side)));
    }

    /** A made-up clip-on camera sending one generated chair, to exercise the whole path. */
    public void testAnotherCameraCanSupplyTheVideo() throws Throwable {
        MainActivity activity = getActivity();
        if (!modelsPackaged(activity)) return;
        shell("pm grant org.floodlight.replay android.permission.CAMERA");
        shell("pm grant org.floodlight.replay android.permission.RECORD_AUDIO");
        java.io.ByteArrayOutputStream jpeg = new java.io.ByteArrayOutputStream();
        android.graphics.BitmapFactory.decodeStream(activity.getAssets().open("live-check.png")).compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, jpeg);
        java.util.concurrent.atomic.AtomicBoolean open = new java.util.concurrent.atomic.AtomicBoolean();
        ((DiagnosticApplication) activity.getApplication()).videoSource = new org.floodlight.replay.capture.VideoSource() {
            @Override public String getName() { return "generated"; }
            @Override public kotlin.Pair<Double, Double> getFieldOfView() { return null; }
            @Override public void start(Frames frames) {
                open.set(true);
                new Thread(() -> { while (open.get()) { frames.picture(jpeg.toByteArray(), 40); SystemClock.sleep(66); } }).start();
            }
            @Override public void stop() { open.set(false); }
        };
        View root = activity.getWindow().getDecorView();
        click(root, "Describe what is around me");
        long until = SystemClock.uptimeMillis() + WAIT_MS;
        TextView answer = null;
        // A room may be named first.
        while (SystemClock.uptimeMillis() < until && (answer = startsWith(root, "Chair, ")) == null
                && (answer = startsWith(root, "This looks like ")) == null) SystemClock.sleep(100);
        assertNotNull("no answer from the other camera", answer);
        report("other_camera", answer.getText().toString());
        assertTrue(answer.getText().toString(), answer.getText().toString().contains("Chair, "));
        waitForText(root, "Stopped");
        assertFalse("the source was not closed", open.get());
    }

    public void testPaceIsMeasuredAndUsed() throws Throwable {
        View root = getActivity().getWindow().getDecorView();
        assertNotNull(findText(root, "Your pace is not measured yet."));
        click(root, "Start 10 paces");
        waitForText(root, "Walk ten normal paces.");
        click(root, "Stop counting");
        EditText distance = (EditText) root.findViewById(findText(root, "Distance for 10 paces").getLabelFor());
        runTestOnUiThread(() -> distance.setText("50 m"));
        click(root, "Save my pace");
        assertNotNull(findText(root, "Enter the distance for 10 paces, between 2.5 and 13 meters."));
        runTestOnUiThread(() -> distance.setText("7 m"));
        click(root, "Save my pace");
        assertNotNull(findText(root, "Your pace is about 70 centimeters."));
        click(root, "Practice with a made-up route");
        waitForText(root, "In about 20 meters or 29 paces. Possible crossing nearby. Pause and assess independently.");
        click(root, "Stop guidance");
    }

    public void testLightAndColorAnswer() throws Throwable {
        shell("pm grant org.floodlight.replay android.permission.CAMERA");
        View root = getActivity().getWindow().getDecorView();
        click(root, "How bright is it here?");
        waitForStart(root, "Dark", "Dim", "Low", "Well", "Very", "This phone", "The light");
        click(root, "What color is this?");
        waitForText(root, "Color in the middle");
        long until = SystemClock.uptimeMillis() + 20000;
        while (SystemClock.uptimeMillis() < until && findText(root, "Taking a picture.") != null) SystemClock.sleep(100);
        assertNull("no answer", findText(root, "Taking a picture."));
    }

    private boolean readingPackaged() throws Exception {
        String[] names = getInstrumentation().getTargetContext().getAssets().list("models");
        return names != null && java.util.Arrays.asList(names).contains("text-read.onnx");
    }
    private void report(String key, String value) { Bundle data = new Bundle(); data.putString(key, value); getInstrumentation().sendStatus(0, data); }

    public void testOnlyTheChosenPageIsVisible() throws Throwable {
        View root = getActivity().getWindow().getDecorView();
        assertTrue(findText(root, "Around you").isShown());
        assertFalse(findText(root, "Where to?").isShown());
        runTestOnUiThread(() -> { for (View tab : tabs(root)) if (((Button) tab).getText().toString().equals("Route")) tab.performClick(); });
        getInstrumentation().waitForIdleSync();
        assertFalse(findText(root, "Around you").isShown());
        assertTrue(findText(root, "Where to?").isShown());
    }
    private List<View> tabs(View root) {
        List<View> found = new ArrayList<>();
        ViewGroup shell = root.findViewWithTag("app-shell");
        ViewGroup bar = (ViewGroup) shell.getChildAt(shell.getChildCount() - 1);
        for (int i = 0; i < bar.getChildCount(); i++) found.add(bar.getChildAt(i));
        return found;
    }

    private TextView findText(View view, String text) {
        if (view instanceof TextView && text.contentEquals(((TextView) view).getText())) return (TextView) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = findText(group.getChildAt(i), text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private void shell(String command) throws Exception {
        try (ParcelFileDescriptor fd = getInstrumentation().getUiAutomation().executeShellCommand(command);
             FileInputStream output = new FileInputStream(fd.getFileDescriptor())) {
            byte[] buffer = new byte[1024];
            while (output.read(buffer) != -1) { /* Wait for the shell command to finish. */ }
        }
    }

    private void click(View root, String text) throws Throwable {
        TextView view = findText(root, text);
        assertTrue(text, view instanceof Button);
        runTestOnUiThread(view::performClick);
        getInstrumentation().waitForIdleSync();
    }

    private void waitForText(View root, String text) {
        long until = SystemClock.uptimeMillis() + WAIT_MS;
        while (SystemClock.uptimeMillis() < until && findText(root, text) == null) {
            SystemClock.sleep(100);
        }
        assertNotNull(text, findText(root, text));
    }

    private void selectPermissionChoice(String label) {
        UiAutomation automation = getInstrumentation().getUiAutomation();
        boolean selected = false;
        long until = SystemClock.uptimeMillis() + WAIT_MS;
        while (SystemClock.uptimeMillis() < until && !selected) {
            AccessibilityNodeInfo window = automation.getRootInActiveWindow();
            if (window != null) {
                // Android versions differ in the apostrophe used by "Don't allow".
                List<AccessibilityNodeInfo> choices = new ArrayList<>(window.findAccessibilityNodeInfosByText(label));
                choices.addAll(window.findAccessibilityNodeInfosByText(label.replace('\'', '\u2019')));
                for (AccessibilityNodeInfo choice : choices) {
                    AccessibilityNodeInfo node = choice;
                    while (node != null) {
                        if (node.isClickable() && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                            selected = true;
                            break;
                        }
                        node = node.getParent();
                    }
                    if (selected) break;
                }
            }
            if (!selected) SystemClock.sleep(100);
        }
        assertTrue("permission prompt did not offer " + label, selected);
        getInstrumentation().waitForIdleSync();
    }

    public void testReplayFromActivity() throws Throwable {
        MainActivity activity = getActivity();
        View root = activity.getWindow().getDecorView();
        assertNotNull(findText(root, "Camera: not started."));
        assertNotNull(findText(root, "Microphone: not started."));
        Intent launch = activity.getPackageManager().getLaunchIntentForPackage(activity.getPackageName());
        assertNotNull(launch);
        assertEquals(MainActivity.class.getName(), launch.getComponent().getClassName());
        click(root, "Run offline replay");
        assertNotNull(findText(root, "Replay passed: matches desktop fixture."));
        click(root, "Run synthetic decision replay");
        assertNotNull(findText(root, "Synthetic decision replay passed: matches desktop subset. No live alerts."));
        PackageInfo info = activity.getPackageManager().getPackageInfo(activity.getPackageName(), PackageManager.GET_PERMISSIONS);
        for (String permission : info.requestedPermissions) {
            assertFalse("network permission requested", Manifest.permission.INTERNET.equals(permission) ||
                    Manifest.permission.ACCESS_NETWORK_STATE.equals(permission));
        }
    }

    public void testIntegratedSyntheticDiagnostic() throws Throwable {
        MainActivity activity = getActivity();
        View root = activity.getWindow().getDecorView();
        click(root, "Run integrated synthetic diagnostic");
        assertNotNull(findText(root, "Integrated synthetic diagnostic passed. No sensors, models or audible output used."));
        assertNotNull(findText(root, "Camera: not started."));
        assertNotNull(findText(root, "Microphone: not started."));
    }

    public void testTypedModelFixture() throws Throwable {
        MainActivity activity = getActivity();
        View root = activity.getWindow().getDecorView();
        click(root, "Run generated model-I/O fixture (fake sessions)");
        waitForText(root, "Generated model-I/O fixture passed. Fake sessions only; real models were not used.");
        assertNotNull(findText(root, "Camera: not started."));
        assertNotNull(findText(root, "Microphone: not started."));
    }

    public void testSyntheticAudioChainDiagnostic() throws Throwable {
        MainActivity activity = getActivity();
        View root = activity.getWindow().getDecorView();
        click(root, "Run synthetic audio chain (no sensors)");
        waitForText(root, "Synthetic audio chain passed, including loss and range rejection. No sensors, real models or audio output; live operation unverified.");
        assertNotNull(findText(root, "Camera: not started."));
        assertNotNull(findText(root, "Microphone: not started."));
        assertNotNull(findText(root, "Audio: test tone not started."));
    }

    public void testMemoryOnlyCaptureGateDoesNotStartSensors() throws Throwable {
        MainActivity activity = getActivity();
        View root = activity.getWindow().getDecorView();
        assertNotNull(findText(root, "Capture pipeline: off. Inference and spoken warnings unavailable."));
        click(root, "Enable memory-only capture checks");
        assertNotNull(findText(root, "Memory-only capture checks enabled. Start camera or microphone checks separately. Data is discarded; inference and spoken warnings unavailable."));
        assertNotNull(findText(root, "Camera: not started."));
        assertNotNull(findText(root, "Microphone: not started."));
        assertNotNull(findText(root, "Audio: test tone not started."));
        click(root, "Disable memory-only capture checks");
        assertNotNull(findText(root, "Capture pipeline: off. Inference and spoken warnings unavailable."));
    }

    public void test00PermissionDenialAndStoppedSessions() throws Throwable {
        String pkg = "org.floodlight.replay";
        MainActivity activity = getActivity();
        assertEquals("use a clean emulator install", PackageManager.PERMISSION_DENIED,
                activity.checkSelfPermission(Manifest.permission.CAMERA));
        View root = activity.getWindow().getDecorView();
        click(root, "Check camera");
        // Older Android words the prompt differently.
        selectPermissionChoice(Build.VERSION.SDK_INT >= 31 ? "Don't allow" : "Deny");
        waitForText(root, "Camera: permission denied; check unavailable.");
        click(root, "Check camera");
        selectPermissionChoice(Build.VERSION.SDK_INT >= 30 ? "While using the app"
                : Build.VERSION.SDK_INT == 29 ? "Allow only while using the app" : "Allow");
        waitForText(root, "Camera: permission granted. Select Check camera to start.");
        shell("pm grant " + pkg + " android.permission.RECORD_AUDIO");
        click(root, "Check camera");
        click(root, "Check microphone");
        SystemClock.sleep(2000); // Allow emulator callbacks or the 500 ms diagnostic watchdog.
        getInstrumentation().waitForIdleSync();
        click(root, "Stop sensor checks");
        assertNotNull(findText(root, "Camera: stopped. Restart the check when ready."));
        waitForText(root, "Microphone: stopped. Restart the check when ready.");
        SystemClock.sleep(1000); // Late callbacks must not reactivate a stopped session.
        getInstrumentation().waitForIdleSync();
        assertNotNull(findText(root, "Camera: stopped. Restart the check when ready."));
        waitForText(root, "Microphone: stopped. Restart the check when ready.");
    }
    public void testLeavingForegroundStopsBothChecks() throws Throwable {
        String pkg = "org.floodlight.replay";
        shell("pm grant " + pkg + " android.permission.CAMERA");
        shell("pm grant " + pkg + " android.permission.RECORD_AUDIO");
        MainActivity activity = getActivity();
        View root = activity.getWindow().getDecorView();
        click(root, "Check camera");
        click(root, "Check microphone");
        SystemClock.sleep(1000);
        runTestOnUiThread(() -> activity.moveTaskToBack(true));
        getInstrumentation().waitForIdleSync();
        assertNotNull(findText(root, "Camera: stopped. Restart the check when ready."));
        waitForText(root, "Microphone: stopped. Restart the check when ready.");
        SystemClock.sleep(1000);
        assertNotNull(findText(root, "Camera: stopped. Restart the check when ready."));
        waitForText(root, "Microphone: stopped. Restart the check when ready.");
    }

    public void testToneControlReportsAnOutcome() throws Throwable {
        MainActivity activity = getActivity();
        View root = activity.getWindow().getDecorView();
        click(root, "Play test tone");
        SystemClock.sleep(1000);
        getInstrumentation().waitForIdleSync();
        assertTrue(findText(root, "Audio: test tone finished; audible delivery is not verified.") != null ||
                findText(root, "Audio: media volume is muted. Test tone not played.") != null ||
                findText(root, "Audio: focus unavailable. Test tone not played.") != null ||
                findText(root, "Audio: focus lost; test tone stopped. Select the button to try again.") != null ||
                findText(root, "Audio: test tone could not start.") != null ||
                findText(root, "Audio: test output failed.") != null ||
                findText(root, "Audio: output service unavailable.") != null ||
                findText(root, "Audio: output release failed. Force stop Floodlight in app settings before retrying.") != null);
    }

    public void testRecreationDoesNotRestartMicrophone() throws Throwable {
        shell("pm grant org.floodlight.replay android.permission.RECORD_AUDIO");
        MainActivity activity = getActivity();
        click(activity.getWindow().getDecorView(), "Check microphone");
        Instrumentation.ActivityMonitor monitor = getInstrumentation().addMonitor(MainActivity.class.getName(), null, false);
        runTestOnUiThread(activity::recreate);
        MainActivity replacement = (MainActivity) getInstrumentation().waitForMonitorWithTimeout(monitor, WAIT_MS);
        assertNotNull("activity was not recreated", replacement);
        getInstrumentation().waitForIdleSync();
        View root = replacement.getWindow().getDecorView();
        assertNotNull(findText(root, "Camera: not started."));
        assertTrue(findText(root, "Microphone: not started.") != null ||
                findText(root, "Microphone: previous check may still be stopping. Select Check microphone to retry.") != null);
        runTestOnUiThread(replacement::finish);
        getInstrumentation().removeMonitor(monitor);
    }

    public void testGeneratedHazardRuleCheckIsTextOnly() throws Throwable {
        MainActivity activity = getActivity();
        View root = activity.getWindow().getDecorView();
        click(root, "Run generated hazard rule check");
        assertNotNull(findText(root, "Generated hazard rule check passed. Invented boxes, not live alerts. Example wording: Stop. Vehicle, 12 o'clock. Chair, 12 o'clock."));
        assertNotNull(findText(root, "Camera: not started."));
        assertNotNull(findText(root, "Audio: test tone not started."));
    }

    private <T extends View> T find(View view, Class<T> type) {
        if (type.isInstance(view)) return type.cast(view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                T found = find(group.getChildAt(i), type);
                if (found != null) return found;
            }
        }
        return null;
    }

    /** Uses the lowest volume if the phone is muted, and puts the owner's setting back. */
    public void testEveryPracticeSoundReportsAnOutcome() throws Throwable {
        MainActivity activity = getActivity();
        android.media.AudioManager audio = (android.media.AudioManager) activity.getSystemService(android.content.Context.AUDIO_SERVICE);
        int volume = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
        if (volume == 0) audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 1, 0);
        try { playEverySound(activity); } finally { audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, volume, 0); }
    }
    private void playEverySound(MainActivity activity) throws Throwable {
        View root = activity.getWindow().getDecorView();
        Spinner choice = find(root, Spinner.class);
        for (Earcon earcon : Earcon.values()) {
            runTestOnUiThread(() -> choice.setSelection(earcon.ordinal()));
            getInstrumentation().waitForIdleSync();
            click(root, "Play practice sound");
            assertNotNull(findText(root, "Practice only. Live hazard detection is inactive. " + earcon.getMeaning()));
            waitForText(root, "Audio: practice sound finished; audible delivery is not verified.");
        }
    }

    private TextView startsWith(View view, String text) {
        if (view instanceof TextView && ((TextView) view).getText().toString().startsWith(text)) return (TextView) view;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
            TextView found = startsWith(((ViewGroup) view).getChildAt(i), text);
            if (found != null) return found;
        }
        return null;
    }

    private String waitForStart(View root, String... starts) {
        long until = SystemClock.uptimeMillis() + WAIT_MS;
        while (SystemClock.uptimeMillis() < until) {
            for (String text : starts) {
                TextView found = startsWith(root, text);
                if (found != null) return found.getText().toString();
            }
            SystemClock.sleep(100);
        }
        fail("none shown: " + java.util.Arrays.toString(starts));
        return null;
    }

    private boolean modelsPackaged(MainActivity activity) throws Exception {
        String[] names = activity.getAssets().list("models");
        return names != null && java.util.Arrays.asList(names).contains("detector.onnx");
    }

    /** Ties a saved test log to the exact app file and models. */
    public void testReportsWhichAppWasTested() throws Exception {
        android.content.Context app = getInstrumentation().getTargetContext();
        report("app_file", hash(new FileInputStream(app.getPackageCodePath())) + " " + android.os.Build.MODEL + " Android " + android.os.Build.VERSION.RELEASE);
        String[] names = app.getAssets().list("models");
        for (String name : names == null ? new String[0] : names) report("model_file", name + " " + hash(app.getAssets().open("models/" + name)));
    }
    private static String hash(java.io.InputStream source) throws Exception {
        java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
        try (java.io.InputStream input = source) {
            byte[] block = new byte[1 << 16];
            for (int n; (n = input.read(block)) > 0; ) digest.update(block, 0, n);
        }
        StringBuilder text = new StringBuilder();
        for (byte b : digest.digest()) text.append(String.format("%02x", b));
        return text.toString();
    }

    public void testRealModelsMatchDesktopOnGeneratedInputs() throws Throwable {
        MainActivity activity = getActivity();
        View root = activity.getWindow().getDecorView();
        click(root, "Run AI model check (generated picture and tone)");
        String result = waitForStart(root, "AI model check passed", "AI model check failed", "AI model check unavailable");
        Bundle report = new Bundle();
        report.putString("model_check", result);
        getInstrumentation().sendStatus(0, report);
        assertTrue(result, result.startsWith(modelsPackaged(activity) ? "AI model check passed" : "AI model check unavailable"));
        assertNotNull(findText(root, "Camera: not started."));
        assertNotNull(findText(root, "Microphone: not started."));
    }

    public void testExampleSpokenAlertReportsAnOutcome() throws Throwable {
        MainActivity activity = getActivity();
        View root = activity.getWindow().getDecorView();
        click(root, "Play example alert");
        assertNotNull(findText(root, "Spoken alerts: off. Turn on Speak alerts first."));
        click(root, "Speak alerts");
        String engine = waitForStart(root, "Spoken alerts: ready", "Spoken alerts: unavailable");
        click(root, "Play example alert");
        Bundle report = new Bundle();
        report.putString("speech", engine + " / " + (engine.startsWith("Spoken alerts: ready")
                ? waitForStart(root, "Spoken alerts: last alert finished", "Spoken alerts: media volume is muted",
                        "Spoken alerts: audio is in use") : "tones only"));
        getInstrumentation().sendStatus(0, report);
        click(root, "Speak alerts");
        assertNotNull(findText(root, "Spoken alerts: off."));
        assertNotNull(findText(root, "Camera: not started."));
    }

    private boolean tapDialog(String text) {
        long until = SystemClock.uptimeMillis() + WAIT_MS;
        while (SystemClock.uptimeMillis() < until) {
            android.view.accessibility.AccessibilityNodeInfo window = getInstrumentation().getUiAutomation().getRootInActiveWindow();
            if (window != null) for (android.view.accessibility.AccessibilityNodeInfo node : window.findAccessibilityNodeInfosByText(text))
                if (node.isClickable() && node.getText() != null && text.equalsIgnoreCase(node.getText().toString()))
                    return node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK);
            SystemClock.sleep(100);
        }
        return false;
    }

    public void testSpeechWaitsForConsent() throws Throwable {
        settings().edit().remove("speech-ok").commit();
        View root = getActivity().getWindow().getDecorView();
        android.widget.Switch speak = (android.widget.Switch) findText(root, "Speak alerts");
        click(root, "Speak alerts");
        assertTrue("no question", tapDialog("Do not allow"));
        long until = SystemClock.uptimeMillis() + WAIT_MS;
        while (!settings().contains("speech-ok") && SystemClock.uptimeMillis() < until) SystemClock.sleep(50);
        assertFalse(settings().getBoolean("speech-ok", true));
        getInstrumentation().waitForIdleSync();
        assertFalse("still on after a refusal", speak.isChecked());
        assertNotNull(findText(root, "Spoken alerts: off."));
        // Only the switch asks again; answers stay on the screen.
        click(root, "Start guidance");
        assertNotNull(findText(root, "Choose where to go first."));
        assertNotNull(findText(root, "Spoken alerts: off."));
        click(root, "Speak alerts");
        assertTrue("the switch did not ask again", tapDialog("Allow"));
        waitForStart(root, "Spoken alerts: ready", "Spoken alerts: unavailable");
        assertTrue(settings().getBoolean("speech-ok", false));
        assertTrue(speak.isChecked());
        click(root, "Speak alerts");
    }

    /** A silent stand-in for the tone; no hazard words are spoken. */
    public void testAlertThatExpiresDuringItsToneIsNotSpoken() throws Throwable {
        android.content.Context context = getActivity();
        android.media.AudioManager audio = (android.media.AudioManager) context.getSystemService(android.content.Context.AUDIO_SERVICE);
        int volume = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
        java.util.concurrent.atomic.AtomicReference<String> said = new java.util.concurrent.atomic.AtomicReference<>("");
        java.util.concurrent.atomic.AtomicReference<org.floodlight.replay.live.AlertVoice> made = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicBoolean played = new java.util.concurrent.atomic.AtomicBoolean();
        try {
            audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 0, 0);
            runTestOnUiThread(() -> made.set(new org.floodlight.replay.live.AlertVoice(context, new android.os.Handler(android.os.Looper.getMainLooper()),
                    earcon -> new org.floodlight.replay.live.AlertVoice.Tone() {
                        @Override public boolean start() { return true; }
                        @Override public void stop() { }
                        @Override public void release() { }
                    }, active -> kotlin.Unit.INSTANCE, status -> { said.set(status); return kotlin.Unit.INSTANCE; })));
            runTestOnUiThread(() -> played.set(made.get().play(soon())));
            assertFalse("a muted alert was reported as played", played.get());
            assertNull(made.get().getPlaying());
            audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 1, 0);
            runTestOnUiThread(() -> played.set(made.get().play(soon())));
            assertTrue(said.get(), played.get());
            long until = SystemClock.uptimeMillis() + 5000;
            while (!said.get().startsWith("alert was too old") && SystemClock.uptimeMillis() < until) SystemClock.sleep(20);
            assertEquals("alert was too old to speak after its tone.", said.get());
            runTestOnUiThread(() -> assertNull(made.get().getPlaying()));
        } finally {
            audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, volume, 0);
            runTestOnUiThread(() -> { if (made.get() != null) made.get().close(); });
        }
    }
    private static org.floodlight.replay.live.LiveAlert soon() {
        return new org.floodlight.replay.live.LiveAlert("Test only.", org.floodlight.replay.live.AlertSeverity.WARNING, "test", 0,
                SystemClock.elapsedRealtime() + 20, null, org.floodlight.replay.live.AlertSeverity.WARNING.getEarcon());
    }

    /** Another listener takes the sound, as another app would. The tone is a silent stand-in. */
    public void testAWarningCutOffByAnotherAppIsHandedBack() throws Throwable {
        android.content.Context context = getActivity();
        android.media.AudioManager audio = (android.media.AudioManager) context.getSystemService(android.content.Context.AUDIO_SERVICE);
        int volume = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
        java.util.concurrent.atomic.AtomicReference<org.floodlight.replay.live.LiveAlert> cut = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<org.floodlight.replay.live.AlertVoice> made = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicBoolean played = new java.util.concurrent.atomic.AtomicBoolean();
        android.media.AudioManager.OnAudioFocusChangeListener other = change -> { };
        org.floodlight.replay.live.LiveAlert alert = new org.floodlight.replay.live.LiveAlert("Test only.", org.floodlight.replay.live.AlertSeverity.WARNING,
                "test", 0, Long.MAX_VALUE, null, org.floodlight.replay.live.AlertSeverity.WARNING.getEarcon());
        try {
            if (volume == 0) audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 1, 0);
            runTestOnUiThread(() -> {
                made.set(new org.floodlight.replay.live.AlertVoice(context, new android.os.Handler(android.os.Looper.getMainLooper()),
                    earcon -> new org.floodlight.replay.live.AlertVoice.Tone() {
                        @Override public boolean start() { return true; }
                        @Override public void stop() { }
                        @Override public void release() { }
                    }, active -> kotlin.Unit.INSTANCE, status -> kotlin.Unit.INSTANCE));
                made.get().setOnCut(lost -> { cut.set(lost); return kotlin.Unit.INSTANCE; });
                played.set(made.get().play(alert));
                audio.requestAudioFocus(other, android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT);
            });
            assertTrue("the alert did not start", played.get());
            long until = SystemClock.uptimeMillis() + 5000;
            while (cut.get() == null && SystemClock.uptimeMillis() < until) SystemClock.sleep(20);
            assertSame("the alert was lost", alert, cut.get());
            runTestOnUiThread(() -> assertNull(made.get().getPlaying()));
        } finally {
            audio.abandonAudioFocus(other);
            audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, volume, 0);
            runTestOnUiThread(() -> { if (made.get() != null) made.get().close(); });
        }
    }

    public void testMutedVolumeIsToldAtStartAndWhenFixed() throws Throwable {
        shell("pm grant org.floodlight.replay android.permission.CAMERA");
        shell("pm grant org.floodlight.replay android.permission.RECORD_AUDIO");
        MainActivity activity = getActivity();
        View root = activity.getWindow().getDecorView();
        if (!modelsPackaged(activity)) return;
        android.media.AudioManager audio = (android.media.AudioManager) activity.getSystemService(android.content.Context.AUDIO_SERVICE);
        int volume = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
        try {
            click(root, "Speak alerts");
            String engine = waitForStart(root, "Spoken alerts: ready", "Spoken alerts: unavailable");
            audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 0, 0);
            click(root, "Start");
            waitForText(root, "Watching and listening");
            String said = waitForSoundNotice(activity, "Media volume is off");
            assertNotNull("nothing was said about the volume", said);
            assertTrue("not on the screen", findText(root, said).isShown());
            assertEquals("the app changed the volume", 0, audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC));
            audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 1, 0);
            String after = waitForSoundNotice(activity, engine.startsWith("Spoken alerts: ready") ? "Media volume is on again" : "This phone has no working");
            assertNotNull("nothing was said when the volume came back", after);
            report("muted_volume", said + " / " + after);
            click(root, "Stop");
            waitForText(root, "Stopped");
        } finally {
            audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, volume, 0);
        }
    }
    private String waitForSoundNotice(MainActivity activity, String start) throws Throwable {
        long until = SystemClock.uptimeMillis() + 25_000;
        String[] shown = {null};
        while (SystemClock.uptimeMillis() < until) {
            runTestOnUiThread(() -> shown[0] = activity.livePanel.getLastSoundNotice());
            if (shown[0] != null && shown[0].startsWith(start)) return shown[0];
            SystemClock.sleep(200);
        }
        return null;
    }

    public void testCameraOnlyModeLeavesTheMicrophoneOff() throws Throwable {
        shell("pm grant org.floodlight.replay android.permission.CAMERA");
        shell("pm grant org.floodlight.replay android.permission.RECORD_AUDIO");
        MainActivity activity = getActivity();
        View root = activity.getWindow().getDecorView();
        if (!modelsPackaged(activity)) return;
        click(root, "Camera only, no sounds");
        click(root, "Start");
        waitForText(root, "Watching, not listening");
        SystemClock.sleep(6000);
        String results = waitForStart(root, "Objects: ");
        report("camera_only", results);
        assertFalse(results, results.contains("Objects: unavailable") || results.contains("Objects: waiting"));
        assertTrue(results, results.contains("Sounds: off, camera only."));
        assertNotNull("the microphone was used", findText(root, "Microphone: not started."));
        assertFalse(findText(root, "Camera only, no sounds").isEnabled());
        click(root, "Stop");
        waitForText(root, "Stopped");
        assertTrue(findText(root, "Camera only, no sounds").isEnabled());
    }

    /** Find turns Assist on by itself. Once the user asks for Assist too, the end of Find must not turn it off. */
    public void testAssistStaysOnAfterAToolWhenAskedFor() throws Throwable {
        shell("pm grant org.floodlight.replay android.permission.CAMERA");
        shell("pm grant org.floodlight.replay android.permission.RECORD_AUDIO");
        MainActivity activity = getActivity();
        View root = activity.getWindow().getDecorView();
        if (!modelsPackaged(activity)) return;
        say(activity, "Find my cup.");
        waitForText(root, "Watching and listening");
        say(activity, "Stop.");
        waitForText(root, "Stopped");
        say(activity, "Find my cup.");
        waitForText(root, "Watching and listening");
        say(activity, "Start assist.");
        say(activity, "Stop.");
        assertNotNull(findText(root, "Stopped. Assist is still on."));
        assertNotNull(findText(root, "Watching and listening"));
        say(activity, "Stop assist.");
        waitForText(root, "Stopped");
    }

    /** The microphone is stopped behind the app's back, as another app could do. */
    public void testLimitedSensingIsAnnounced() throws Throwable {
        shell("pm grant org.floodlight.replay android.permission.CAMERA");
        shell("pm grant org.floodlight.replay android.permission.RECORD_AUDIO");
        MainActivity activity = getActivity();
        View root = activity.getWindow().getDecorView();
        if (!modelsPackaged(activity)) return;
        click(root, "Start");
        waitForText(root, "Watching and listening");
        SystemClock.sleep(3000);
        runTestOnUiThread(() -> activity.livePanel.audioStopped());
        String said = waitForNotice(activity, "The microphone is not giving results.");
        assertNotNull("nothing was said about the microphone", said);
        assertNotNull(findText(root, "Watching and listening"));
        report("limited_sensing", said);
        click(root, "Stop");
        waitForText(root, "Stopped");
    }

    /** Android gives this app only silence, as it does when the microphone is switched off for all apps. */
    public void testABlockedMicrophoneIsReported() throws Throwable {
        if (Build.VERSION.SDK_INT < 29) return;
        shell("pm grant org.floodlight.replay android.permission.CAMERA");
        shell("pm grant org.floodlight.replay android.permission.RECORD_AUDIO");
        MainActivity activity = getActivity();
        View root = activity.getWindow().getDecorView();
        if (!modelsPackaged(activity)) return;
        click(root, "Start");
        waitForText(root, "Watching and listening");
        waitForResults(root, true, "Sounds: ");
        try {
            shell("appops set --uid org.floodlight.replay RECORD_AUDIO ignore");
            assertNotNull("a blocked microphone was not reported", waitForNotice(activity, "The microphone is turned off or another app"));
        } finally { shell("appops set --uid org.floodlight.replay RECORD_AUDIO foreground"); }
        assertNotNull("its return was not said", waitForNotice(activity, "The microphone is working again."));
        click(root, "Stop");
        waitForText(root, "Stopped");
    }

    /** The camera is unbound and the microphone cut off behind the app's back. Each must come back by itself. */
    public void testStoppedSensorsComeBackDuringAssist() throws Throwable {
        shell("pm grant org.floodlight.replay android.permission.CAMERA");
        shell("pm grant org.floodlight.replay android.permission.RECORD_AUDIO");
        MainActivity activity = getActivity();
        View root = activity.getWindow().getDecorView();
        if (!modelsPackaged(activity)) return;
        click(root, "Start");
        waitForText(root, "Watching and listening");
        waitForResults(root, true, "Objects: "); waitForResults(root, true, "Sounds: ");
        runTestOnUiThread(() -> {
            try { androidx.camera.lifecycle.ProcessCameraProvider.getInstance(activity).get().unbindAll(); }
            catch (Exception failure) { throw new RuntimeException(failure); }
        });
        waitForResults(root, false, "Objects: ");
        String heard = waitForResults(root, true, "Objects: ");
        assertFalse("the microphone was disturbed: " + heard, heard.contains("Sounds: unavailable") || heard.contains("Sounds: waiting"));
        if (waitForNotice(activity, "The camera is working again.") == null) {
            // In a dark room or against a surface the picture itself is the next problem, so it must not be called working.
            String now = startsWith(root, "Objects: ").getText().toString();
            assertTrue("the return of the camera was not said: " + now, now.contains("Too dark") || now.contains("blurry"));
            report("camera_returned_to", now.split("\n")[1]);
        }
        runTestOnUiThread(() -> activity.livePanel.audioStopped());
        waitForResults(root, false, "Sounds: ");
        String seen = waitForResults(root, true, "Sounds: ");
        assertFalse("the camera was disturbed: " + seen, seen.contains("Objects: unavailable") || seen.contains("Objects: waiting"));
        report("recovered", seen);
        click(root, "Stop");
        waitForText(root, "Stopped");
        waitForText(root, "Microphone: stopped. Restart the check when ready.");
        SystemClock.sleep(6000);
        assertNotNull("restarted after Stop", findText(root, "Microphone: stopped. Restart the check when ready."));
        assertNotNull("restarted after Stop", findText(root, "Camera: stopped. Restart the check when ready."));
    }
    /** Waits until one line of the results is or is not available, and returns all lines. */
    private String waitForResults(View root, boolean working, String line) {
        long until = SystemClock.uptimeMillis() + 40_000;
        String shown = "";
        while (SystemClock.uptimeMillis() < until) {
            TextView view = startsWith(root, "Objects: ");
            shown = view == null ? "" : view.getText().toString();
            if (view != null && working != (shown.contains(line + "unavailable") || shown.contains(line + "waiting"))) return shown;
            SystemClock.sleep(100);
        }
        fail(line + (working ? "did not come back: " : "never stopped: ") + shown);
        return shown;
    }
    private String waitForNotice(MainActivity activity, String start) throws Throwable {
        long until = SystemClock.uptimeMillis() + 25_000;
        String[] shown = {null};
        java.util.LinkedHashSet<String> all = new java.util.LinkedHashSet<>();
        while (SystemClock.uptimeMillis() < until) {
            runTestOnUiThread(() -> shown[0] = activity.livePanel.getLastNotice() + " | " + startsWith(activity.getWindow().getDecorView(), "Objects: ").getText());
            if (shown[0].startsWith(start)) return shown[0].substring(0, shown[0].indexOf(" | "));
            all.add(shown[0].replaceAll("(?s)Timing:.*", ""));
            SystemClock.sleep(200);
        }
        report("notices_instead", all.toString());
        return null;
    }

    public void testLiveAiRunsAndStopsWithTheForeground() throws Throwable {
        shell("pm grant org.floodlight.replay android.permission.CAMERA");
        shell("pm grant org.floodlight.replay android.permission.RECORD_AUDIO");
        MainActivity activity = getActivity();
        View root = activity.getWindow().getDecorView();
        assertNotNull(findText(root, "Off"));
        click(root, "Start");
        if (!modelsPackaged(activity)) {
            waitForText(root, "The detector model is not in this build.");
            assertNotNull(findText(root, "Camera: not started."));
            return;
        }
        waitForText(root, "Watching and listening");
        SystemClock.sleep(8000);
        String results = waitForStart(root, "Objects: ");
        Bundle report = new Bundle();
        report.putString("live_results", results);
        getInstrumentation().sendStatus(0, report);
        assertFalse(results, results.contains("Objects: unavailable") || results.contains("Objects: waiting"));
        assertFalse(results, results.contains("Depth: unavailable") || results.contains("Depth: waiting"));
        assertFalse(results, results.contains("Sounds: unavailable") || results.contains("Sounds: waiting"));
        runTestOnUiThread(() -> activity.moveTaskToBack(true));
        getInstrumentation().waitForIdleSync();
        waitForText(root, "Assist stops when you leave the app.");
        assertNotNull(findText(root, "No live results."));
        assertNotNull(findText(root, "Camera: stopped. Restart the check when ready."));
        waitForText(root, "Microphone: stopped. Restart the check when ready.");
    }

    private String property(String name) throws Exception {
        try (ParcelFileDescriptor fd = getInstrumentation().getUiAutomation().executeShellCommand("getprop " + name);
             FileInputStream output = new FileInputStream(fd.getFileDescriptor())) {
            byte[] buffer = new byte[64];
            int count = output.read(buffer);
            return count <= 0 ? "" : new String(buffer, 0, count, "UTF-8").trim();
        }
    }

    private static float batteryCelsius(android.content.Context context) {
        android.content.Intent now = context.registerReceiver(null, new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
        return now == null ? Float.NaN : now.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
    }

    /** Skipped unless requested with: adb shell setprop debug.floodlight.minutes 6 */
    public void testLiveEnduranceWhenRequested() throws Throwable {
        String minutes = property("debug.floodlight.minutes");
        MainActivity activity = getActivity();
        if (minutes.isEmpty() || minutes.equals("0") || !modelsPackaged(activity)) return;
        shell("pm grant org.floodlight.replay android.permission.CAMERA");
        shell("pm grant org.floodlight.replay android.permission.RECORD_AUDIO");
        View root = activity.getWindow().getDecorView();
        // With debug.floodlight.speak 1 warnings are spoken, so that their start can be timed.
        if (property("debug.floodlight.speak").equals("1")) {
            click(root, "Speak alerts");
            waitForStart(root, "Spoken alerts: ready", "Spoken alerts: unavailable");
        }
        String before = device(activity);
        long wall = SystemClock.elapsedRealtime(), cpu = android.os.Process.getElapsedCpuTime();
        long startWall = wall, startCpu = cpu, lowest = Long.MAX_VALUE, highest = 0;
        click(root, "Start");
        waitForText(root, "Watching and listening");
        int samples = Math.min(60, Integer.parseInt(minutes)) * 4;
        String[] measured = {null};
        for (int i = 1; i <= samples; i++) {
            if (property("debug.floodlight.speak").equals("1")) logSounds(root, 15000); else SystemClock.sleep(15000);
            String shown = waitForStart(root, "Objects: ");
            runTestOnUiThread(() -> measured[0] = activity.livePanel.measurements());
            long wallNow = SystemClock.elapsedRealtime(), cpuNow = android.os.Process.getElapsedCpuTime();
            long pss = android.os.Debug.getPss() / 1024;
            lowest = Math.min(lowest, pss); highest = Math.max(highest, pss);
            Bundle report = new Bundle();
            report.putString("endurance", i * 15 + " s, " + pss + " MiB, " + cores(cpuNow - cpu, wallNow - wall) + ", " +
                    device(activity) + ", " + shown.substring(shown.indexOf("Timing: ")) + "\n" + measured[0]);
            getInstrumentation().sendStatus(0, report);
            wall = wallNow; cpu = cpuNow;
            assertNotNull(findText(root, "Watching and listening"));
            assertFalse(shown, shown.contains("failed"));
        }
        report("endurance_summary", "PSS " + lowest + " to " + highest + " MiB, " +
                cores(android.os.Process.getElapsedCpuTime() - startCpu, SystemClock.elapsedRealtime() - startWall) +
                "\nBefore: " + before + "\nAfter: " + device(activity) + "\n" + measured[0]);
        click(root, "Stop");
        waitForText(root, "Stopped");
        waitForText(root, "Microphone: stopped. Restart the check when ready.");
    }

    /** Reports each change in what the sound model recognizes, so that a sound played nearby can be followed. */
    private void logSounds(View root, long ms) throws Throwable {
        String last = null;
        for (long until = SystemClock.uptimeMillis() + ms; SystemClock.uptimeMillis() < until; SystemClock.sleep(200)) {
            String shown = waitForStart(root, "Objects: ");
            int from = shown.indexOf("Sounds: "), level = shown.indexOf("level ");
            if (from < 0) continue;
            int to = shown.indexOf('\n', from);
            String now = shown.substring(from, to < 0 ? shown.length() : to);
            if (now.equals(last)) continue;
            last = now;
            report("sound_change", new java.text.SimpleDateFormat("HH:mm:ss.S", java.util.Locale.US).format(new java.util.Date()) + " " +
                    now + (level < 0 ? "" : " " + shown.substring(level, Math.min(shown.length(), level + 13))));
        }
    }

    /** Includes the test's own work, which runs in the same process. */
    private static String cores(long cpuMs, long wallMs) {
        return String.format(java.util.Locale.US, "process CPU %.2f times wall time", (double) cpuMs / Math.max(1, wallMs));
    }

    private static String device(android.content.Context context) {
        android.os.BatteryManager battery = (android.os.BatteryManager) context.getSystemService(android.content.Context.BATTERY_SERVICE);
        Intent now = context.registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int plugged = now == null ? -1 : now.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, -1);
        float celsius = batteryCelsius(context);
        String heat = Build.VERSION.SDK_INT < 29 ? "unavailable" : String.valueOf(
                ((android.os.PowerManager) context.getSystemService(android.content.Context.POWER_SERVICE)).getCurrentThermalStatus());
        return "battery " + reading(battery, android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY, " %") +
                ", " + (plugged < 0 ? "power source unavailable" : plugged == 0 ? "on battery" : "plugged in") +
                ", temperature " + (Float.isNaN(celsius) || celsius == 0 ? "unavailable" : celsius + " C") +
                ", charge counter " + reading(battery, android.os.BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER, " uAh") +
                ", current " + reading(battery, android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_NOW, " uA") +
                ", thermal status " + heat;
    }

    /** Phones give the lowest number, or zero, for readings they do not have. */
    private static String reading(android.os.BatteryManager battery, int property, String unit) {
        int value = battery == null ? Integer.MIN_VALUE : battery.getIntProperty(property);
        return value == Integer.MIN_VALUE || value == 0 ? "unavailable" : value + unit;
    }

    private void command(MainActivity activity, String text) throws Throwable {
        View root = activity.getWindow().getDecorView();
        EditText entry = root.findViewById(findText(root, "Typed command").getLabelFor());
        runTestOnUiThread(() -> entry.setText(text));
        click(root, "Send command");
        assertEquals("typed text must not remain", 0, entry.length());
    }

    public void testTypedCommandsReplyWithoutStartingSensors() throws Throwable {
        MainActivity activity = getActivity();
        View root = activity.getWindow().getDecorView();
        command(activity, "status");
        assertNotNull(findText(root, "Camera: not started. Microphone: not started. Audio: test tone not started. Live hazard detection is unavailable."));
        command(activity, "is it safe to cross");
        assertNotNull(findText(root, "Command not recognized. Type help for commands."));
        command(activity, "cancel");
        assertNotNull(findText(root, "No sound was playing."));
        assertNotNull(findText(root, "Camera: not started."));
        assertNotNull(findText(root, "Microphone: not started."));
    }

    public void testContentIsNotCoveredBySystemBars() throws Throwable {
        MainActivity activity = getActivity();
        View root = activity.getWindow().getDecorView();
        int[] position = new int[2];
        findText(root, "Floodlight").getLocationInWindow(position);
        int bar = root.getRootWindowInsets().getSystemWindowInsetTop();
        assertTrue("title is under the status bar", position[1] >= bar);
        // Test images may have no system bars, so also apply known sizes.
        if (Build.VERSION.SDK_INT >= 30) {
            View content = root.findViewWithTag("app-shell");
            WindowInsets bars = new WindowInsets.Builder()
                    .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, 81, 0, 0))
                    .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 47)).build();
            runTestOnUiThread(() -> content.dispatchApplyWindowInsets(bars));
            assertEquals("status bar padding", 81, content.getPaddingTop());
            assertEquals("navigation bar padding", 47, content.getPaddingBottom());
        }
    }

    /** Every page, at the phone's text size and then at double size, without changing a setting. */
    public void testEveryPageCanBeUsedWithAScreenReaderAndLargeText() throws Throwable {
        MainActivity activity = getActivity();
        View root = activity.getWindow().getDecorView();
        float density = activity.getResources().getDisplayMetrics().density;
        visitPages(activity, root, density, "normal text");

        float larger = 2f / activity.getResources().getConfiguration().fontScale;
        runTestOnUiThread(() -> {
            for (View view : all(root.findViewWithTag("app-shell"), false)) if (view instanceof TextView)
                ((TextView) view).setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ((TextView) view).getTextSize() * larger);
            // A long answer above the tabs must not push them off the screen.
            activity.voicePanel.heard("help", "help");
        });
        visitPages(activity, root, density, "large text");
    }

    public void testTheRouteMapIsAlsoGivenInWords() throws Throwable {
        View root = getActivity().getWindow().getDecorView();
        tab(root, "Route");
        click(root, "Practice with a made-up route");
        View map = null;
        for (View view : all(root, false)) if (view instanceof org.floodlight.replay.route.RouteMapView) map = view;
        assertNotNull("no route map", map);
        String words = String.valueOf(map.getContentDescription());
        assertTrue(words, words.startsWith("Route map, north up.") && words.contains("possible crossing"));
        assertTrue("the map's description cannot be reached", map.isFocusable() && map.isImportantForAccessibility());
        click(root, "Stop guidance");
    }

    private void visitPages(MainActivity activity, View root, float density, String size) throws Throwable {
        String[][] pages = {{"Assist", "Floodlight"}, {"Tools", "Tools"}, {"Route", "Route"}, {"Settings", "Settings"},
                {"Measure my pace", "Your pace"}, {"Open checks for testers", "Checks"}, {"Open-source notices", null}};
        for (String[] page : pages) {
            if (page[0].equals(page[1])) tab(root, page[0]);
            else if (page[0].equals("Assist")) tab(root, "Assist");
            else { tab(root, "Settings"); click(root, page[0]); }
            ViewGroup shell = root.findViewWithTag("app-shell");
            waitForLayout(shell);
            String name = page[1] == null ? page[0] : page[1];
            String where = name + " page, " + size + ": ";
            TextView title = null;
            for (View view : all(shell.getChildAt(0), true)) if (view instanceof TextView && name.contentEquals(((TextView) view).getText())
                    && !(view instanceof Button)) { title = (TextView) view; break; }
            assertNotNull(where + "no title", title);
            if (Build.VERSION.SDK_INT >= 28) assertTrue(where + "title is not a heading", title.isAccessibilityHeading());
            TextView heading = title;
            runTestOnUiThread(() -> checkPage(shell, density, where, heading));
        }
    }

    private void tab(View root, String name) throws Throwable {
        for (View tab : tabs(root)) if (((Button) tab).getText().toString().equals(name)) {
            runTestOnUiThread(tab::performClick);
            getInstrumentation().waitForIdleSync();
            return;
        }
        fail("no tab " + name);
    }

    private void waitForLayout(View view) {
        getInstrumentation().waitForIdleSync();
        long until = SystemClock.uptimeMillis() + WAIT_MS;
        while (SystemClock.uptimeMillis() < until && (view.getWidth() == 0 || view.isLayoutRequested())) SystemClock.sleep(50);
        getInstrumentation().waitForIdleSync();
    }

    private List<View> all(View view, boolean shownOnly) {
        List<View> found = new ArrayList<>();
        if (shownOnly && !view.isShown()) return found;
        found.add(view);
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) found.addAll(all(((ViewGroup) view).getChildAt(i), shownOnly));
        return found;
    }

    private void checkPage(ViewGroup shell, float density, String where, TextView title) {
        List<View> views = all(shell, true);
        java.util.Set<Integer> labelled = new java.util.HashSet<>();
        for (View view : views) if (view.getLabelFor() != View.NO_ID) labelled.add(view.getLabelFor());
        List<View> controls = new ArrayList<>();
        for (View view : views) {
            boolean insideSpinner = view.getParent() instanceof Spinner;
            String text = view instanceof TextView ? ((TextView) view).getText().toString().trim() : "";
            boolean described = view.getContentDescription() != null && view.getContentDescription().length() > 0;
            String name = where + view.getClass().getSimpleName() + " \"" + text + "\"";
            boolean control = !insideSpinner && (view.isClickable() || view instanceof Button || view instanceof EditText || view instanceof Spinner);
            if (control) {
                controls.add(view);
                boolean named = view instanceof EditText || view instanceof Spinner ? labelled.contains(view.getId()) || described : !text.isEmpty() || described;
                assertTrue(name + " has no spoken label", named);
                assertTrue(name + " is narrower than 48 dp", view.getWidth() >= (int) (48 * density));
                assertTrue(name + " is shorter than 48 dp", view.getHeight() >= (int) (48 * density));
                assertTrue(name + " cannot take focus", view.isFocusable());
            } else if (view.isFocusable() && !(view instanceof ViewGroup)) {
                assertTrue(name + " takes focus but says nothing", !text.isEmpty() || described || insideSpinner);
            }
            if (!(view instanceof TextView) || text.isEmpty() || insideSpinner) continue;
            TextView shown = (TextView) view;
            android.text.Layout layout = shown.getLayout();
            if (layout != null && shown.getMovementMethod() == null) {
                assertTrue(name + " is cut off", layout.getHeight() <= shown.getHeight() - shown.getCompoundPaddingTop() - shown.getCompoundPaddingBottom() + 1);
                for (int line = 0; line < layout.getLineCount(); line++) {
                    assertEquals(name + " is shortened", 0, layout.getEllipsisCount(line));
                    if (shown instanceof Button && !(shown instanceof android.widget.Switch) && line + 1 < layout.getLineCount())
                        assertTrue(name + " breaks inside a word", " -\n".indexOf(shown.getText().charAt(layout.getLineEnd(line) - 1)) >= 0);
                }
            }
            Integer ground = background(shown);
            if (ground != null && shown.isEnabled()) {
                double ratio = org.floodlight.replay.ui.AccessKt.contrast(over(shown.getCurrentTextColor(), ground), ground);
                assertTrue(name + " contrast is only " + ratio, ratio >= 4.5);
            }
        }
        android.graphics.Rect one = new android.graphics.Rect(), two = new android.graphics.Rect();
        for (int i = 0; i < controls.size(); i++) for (int j = i + 1; j < controls.size(); j++)
            if (controls.get(i).getGlobalVisibleRect(one) && controls.get(j).getGlobalVisibleRect(two))
                assertFalse(where + "two controls overlap", android.graphics.Rect.intersects(one, two));
        // The tabs stay whole and on screen.
        ViewGroup bar = (ViewGroup) shell.getChildAt(shell.getChildCount() - 1);
        for (int i = 0; i < bar.getChildCount(); i++) {
            assertTrue(where + "a tab is off the screen", bar.getChildAt(i).getGlobalVisibleRect(one));
            assertEquals(where + "a tab is clipped", bar.getChildAt(i).getHeight(), one.height());
        }
    }

    /** The color painted behind a view, when it is a plain one. */
    private Integer background(View view) {
        for (Object at = view; at instanceof View; at = ((View) at).getParent()) {
            android.graphics.drawable.Drawable drawn = ((View) at).getBackground();
            if (drawn instanceof android.graphics.drawable.RippleDrawable && ((android.graphics.drawable.RippleDrawable) drawn).getNumberOfLayers() > 0)
                drawn = ((android.graphics.drawable.RippleDrawable) drawn).getDrawable(0);
            if (drawn instanceof android.graphics.drawable.ColorDrawable) return ((android.graphics.drawable.ColorDrawable) drawn).getColor();
            if (drawn instanceof android.graphics.drawable.GradientDrawable && ((android.graphics.drawable.GradientDrawable) drawn).getColor() != null)
                return ((android.graphics.drawable.GradientDrawable) drawn).getColor().getDefaultColor();
        }
        return null;
    }

    private int over(int color, int ground) {
        int alpha = color >>> 24, mixed = 0xFF000000;
        for (int shift = 0; shift <= 16; shift += 8)
            mixed |= (((color >> shift & 255) * alpha + (ground >> shift & 255) * (255 - alpha)) / 255) << shift;
        return mixed;
    }
}
