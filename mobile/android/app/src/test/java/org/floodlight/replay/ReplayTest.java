package org.floodlight.replay;

import static org.junit.Assert.assertEquals;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.Test;

public class ReplayTest {
    @Test public void matchesDesktopGolden() throws Exception {
        File assets = new File(System.getProperty("fixtureDir"));
        try (FileReader input = new FileReader(new File(assets, "replay.csv"))) {
            String expected = new String(Files.readAllBytes(new File(assets, "expected.csv").toPath()), StandardCharsets.UTF_8);
            assertEquals(expected, Replay.run(input));
        }
    }
    @Test public void matchesDesktopBoundaryGolden() throws Exception {
        File assets = new File(System.getProperty("fixtureDir"));
        try (FileReader input = new FileReader(new File(assets, "replay-boundaries.csv"))) {
            String expected = new String(Files.readAllBytes(new File(assets, "expected-boundaries.csv").toPath()), StandardCharsets.UTF_8);
            assertEquals(expected, Replay.run(input));
        }
    }

    @Test public void rejectsOverflowAndFutureWhileAcceptingBoundaryAge() throws Exception {
        String input = "a,-9223372036854775808,9223372036854775807\n" +
                "b,9223372036854775607,9223372036854775807\n" +
                "c,9223372036854775807,-9223372036854775808\n";
        String expected = "a,-9223372036854775808,9223372036854775807,reject\n" +
                "b,9223372036854775607,9223372036854775807,accept\n" +
                "c,9223372036854775807,-9223372036854775808,reject\n";
        assertEquals(expected, Replay.run(new StringReader(input)));
    }

    @Test(expected = IOException.class)
    public void rejectsOutOfOrderInput() throws Exception {
        Replay.run(new StringReader("camera,2,2\ncamera,1,2\n"));
    }

}
