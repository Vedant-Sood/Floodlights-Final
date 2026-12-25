package org.floodlight.replay;

import android.Manifest;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.test.ActivityInstrumentationTestCase2;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.TextView;
import java.io.FileInputStream;
import java.util.List;

/** Exercises the actual launcher activity and OS permissions on Android. */
@SuppressWarnings("deprecation")
public class MainActivityTest extends ActivityInstrumentationTestCase2<MainActivity> {
    public MainActivityTest() { super(MainActivity.class); }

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
        long until = SystemClock.uptimeMillis() + 15000;
        while (SystemClock.uptimeMillis() < until && findText(root, text) == null) {
            SystemClock.sleep(100);
        }
        assertNotNull(text, findText(root, text));
    }

    private void selectPermissionChoice(String label) {
        UiAutomation automation = getInstrumentation().getUiAutomation();
        boolean selected = false;
        long until = SystemClock.uptimeMillis() + 15000;
        while (SystemClock.uptimeMillis() < until && !selected) {
            AccessibilityNodeInfo window = automation.getRootInActiveWindow();
            if (window != null) {
                List<AccessibilityNodeInfo> choices = window.findAccessibilityNodeInfosByText(label);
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
            assertFalse("network permission requested", Manifest.permission.INTERNET.equals(permission));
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
        waitForText(root, "Generated model-I/O fixture passed. Real model runtime unavailable; live detection and audible output unverified.");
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
        MainActivity replacement = (MainActivity) getInstrumentation().waitForMonitorWithTimeout(monitor, 20000);
        assertNotNull("activity was not recreated", replacement);
        getInstrumentation().waitForIdleSync();
        View root = replacement.getWindow().getDecorView();
        assertNotNull(findText(root, "Camera: not started."));
        assertTrue(findText(root, "Microphone: not started.") != null ||
                findText(root, "Microphone: previous check may still be stopping. Select Check microphone to retry.") != null);
        runTestOnUiThread(replacement::finish);
        getInstrumentation().removeMonitor(monitor);
    }

}
