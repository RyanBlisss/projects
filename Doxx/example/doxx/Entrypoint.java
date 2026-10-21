package doxx;

import java.nio.file.Files;
import java.nio.file.Path;

/** Smallest possible jar for Doxx: both hooks are optional. */
public final class Entrypoint {
    private static void note(String line) {
        try {
            Files.writeString(
                Path.of(System.getProperty("java.io.tmpdir"), "doxx_example.log"),
                line + System.lineSeparator(),
                java.nio.file.StandardOpenOption.CREATE,
                java.nio.file.StandardOpenOption.APPEND);
        } catch (Exception ignored) {
        }
    }

    public static void initialize() {
        note("initialize on " + Thread.currentThread().getName()
            + ", loader=" + Entrypoint.class.getClassLoader().getClass().getName());
    }

    public static void shutdown() {
        note("shutdown");
    }
}
