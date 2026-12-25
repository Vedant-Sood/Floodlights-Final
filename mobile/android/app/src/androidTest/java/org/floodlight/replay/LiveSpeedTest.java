package org.floodlight.replay;

import android.content.Context;
import android.os.Bundle;
import android.test.InstrumentationTestCase;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.floodlight.replay.artifact.ArtifactRegistry;
import org.floodlight.replay.live.LiveInference;
import org.floodlight.replay.live.LiveLabels;
import org.floodlight.replay.live.LiveModelSet;
import org.floodlight.replay.live.OrtModels;

/** Measures detector and depth together on generated noise. Opens no sensor; asserts no target. */
@SuppressWarnings("deprecation")
public class LiveSpeedTest extends InstrumentationTestCase {
    private static String text(Context context, String name) throws Exception {
        StringBuilder out = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(context.getAssets().open(name)))) {
            for (String line; (line = reader.readLine()) != null;) out.append(line).append('\n');
        }
        return out.toString();
    }

    public void testDetectorAndDepthTogether() throws Exception {
        Context app = getInstrumentation().getTargetContext();
        String[] packaged = app.getAssets().list("models");
        if (packaged == null || packaged.length == 0) return;
        ArtifactRegistry registry = ArtifactRegistry.Companion.parse(new InputStreamReader(app.getAssets().open("core-artifacts.csv")));
        byte[] frame = new byte[480 * 640 * 3];
        new java.util.Random(1).nextBytes(frame);
        int[][] settings = {{1, 1, 0, 0}, {1, 1, 0, 250}, {1, 1, 1, 250}, {1, 1, 2, 250}, {1, 1, 4, 250}, {2, 1, 0, 250}, {1, 2, 2, 250}, {1, 1, 2, 0}};
        for (int[] use : settings) {
            LiveModelSet models = OrtModels.INSTANCE.load(registry, id -> app.getAssets().open("models/" + id.getId() + ".onnx"),
                    new OrtModels.Threads(use[0], use[1], 1, false, use[2]));
            LiveInference inference = new LiveInference(models, LiveLabels.INSTANCE.objects(text(app, "coco-labels.csv")),
                LiveLabels.INSTANCE.objects(text(app, "findable-labels.csv")));
            inference.detect(480, 640, frame); inference.depth(480, 640, frame);
            AtomicBoolean stop = new AtomicBoolean();
            AtomicInteger planes = new AtomicInteger();
            Thread depth = new Thread(() -> { while (!stop.get()) { inference.depth(480, 640, frame); planes.incrementAndGet(); android.os.SystemClock.sleep(use[3]); } });
            long start = System.nanoTime();
            depth.start();
            long[] times = new long[400]; int n = 0;
            while (System.nanoTime() - start < 5_000_000_000L && n < times.length) {
                long t = System.nanoTime(); inference.detect(480, 640, frame); times[n++] = (System.nanoTime() - t) / 1_000_000;
            }
            stop.set(true); depth.join();
            double seconds = (System.nanoTime() - start) / 1e9;
            times = Arrays.copyOf(times, n); Arrays.sort(times);
            Bundle report = new Bundle();
            report.putString("speed", String.format(Locale.US, "detector threads %d, depth threads %d, xnnpack %d, pause %d: detector %.1f/s, median %d ms, p95 %d ms; depth %.1f/s",
                    use[0], use[1], use[2], use[3], n / seconds, times[n / 2], times[n * 95 / 100], planes.get() / seconds));
            getInstrumentation().sendStatus(0, report);
            models.close();
        }
    }
}
