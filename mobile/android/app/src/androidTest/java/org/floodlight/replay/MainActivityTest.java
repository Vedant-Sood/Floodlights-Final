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

    private boolean speakBefore;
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
        settings().edit().putBoolean("speak-alerts", false).commit();
    }
    @Override protected void tearDown() throws Exception {
        super.tearDown();
        settings().edit().putBoolean("speak-alerts", speakBefore).commit();
    }

    public void testPracticeRouteRunsToItsEndWithoutLocation() throws Throwable {
        View root = getActivity().getWindow().getDecorView();
        click(root, "Start guidance");
        assertNotNull(findText(root, "Choose a route file first."));
        click(root, "Practice with a made-up route");
        assertNotNull(findText(root, "Practice only. Made-up route and positions."));
        waitForText(root, "In about 20 meters. Possible crossing nearby. Pause and assess independently.");
        waitForText(root, "Destination nearby. Verify independently.");
        assertNotNull(findText(root, "Location is off."));
        assertNotNull(findText(root, "Start guidance"));
    }

    public void testOnlyTheChosenPageIsVisible() throws Throwable {
        View root = getActivity().getWindow().getDecorView();
        assertTrue(findText(root, "Around you").isShown());
        assertFalse(findText(root, "Run offline replay").isShown());
        runTestOnUiThread(() -> { for (View tab : tabs(root)) if (((Button) tab).getText().toString().equals("Checks")) tab.performClick(); });
        getInstrumentation().waitForIdleSync();
        assertFalse(findText(root, "Around you").isShown());
        assertTrue(findText(root, "Run offline replay").isShown());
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
        selectPermissionChoice("Don't allow");
        waitForText(root, "Camera: permission denied; check unavailable.");
        click(root, "Check camera");
        selectPermissionChoice("While using the app");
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

    public void testEveryPracticeSoundReportsAnOutcome() throws Throwable {
        MainActivity activity = getActivity();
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

    /** Skipped unless requested with: adb shell setprop debug.floodlight.minutes 6 */
    public void testLiveEnduranceWhenRequested() throws Throwable {
        String minutes = property("debug.floodlight.minutes");
        MainActivity activity = getActivity();
        if (minutes.isEmpty() || minutes.equals("0") || !modelsPackaged(activity)) return;
        shell("pm grant org.floodlight.replay android.permission.CAMERA");
        shell("pm grant org.floodlight.replay android.permission.RECORD_AUDIO");
        View root = activity.getWindow().getDecorView();
        click(root, "Start");
        waitForText(root, "Watching and listening");
        int samples = Math.min(60, Integer.parseInt(minutes)) * 4;
        for (int i = 1; i <= samples; i++) {
            SystemClock.sleep(15000);
            String shown = waitForStart(root, "Objects: ");
            Bundle report = new Bundle();
            report.putString("endurance", i * 15 + " s, " + android.os.Debug.getPss() / 1024 + " MiB, " +
                    shown.substring(shown.indexOf("Timing: ")));
            getInstrumentation().sendStatus(0, report);
            assertNotNull(findText(root, "Watching and listening"));
            assertFalse(shown, shown.contains("failed"));
        }
        click(root, "Stop");
        waitForText(root, "Stopped");
        waitForText(root, "Microphone: stopped. Restart the check when ready.");
    }

    private void command(MainActivity activity, String text) throws Throwable {
        View root = activity.getWindow().getDecorView();
        EditText entry = find(root, EditText.class);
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
}
