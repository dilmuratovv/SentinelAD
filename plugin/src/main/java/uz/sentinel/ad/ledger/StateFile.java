package uz.sentinel.ad.ledger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * A small state file that is replaced as a whole. Periodic saves run in the background; a save that is still waiting
 * when a newer one (or the shutdown save) was written is skipped, so old state never replaces new state.
 */
final class StateFile {
    private final Path file;
    private final Logger logger;
    private final AtomicLong requested = new AtomicLong();
    private long written;
    private boolean closed;

    StateFile(Path file, Logger logger) { this.file = file; this.logger = logger; }

    Path path() { return file; }

    /** {@code lines} is called on the background thread. */
    void saveAsync(Executor background, Supplier<List<String>> lines) {
        long turn = requested.incrementAndGet();
        background.execute(() -> write(turn, lines, false));
    }

    /** Written before this returns. */
    void save(List<String> lines) { write(requested.incrementAndGet(), () -> lines, false); }

    /** The shutdown save: nothing is written after it. */
    void close(List<String> lines) { write(requested.incrementAndGet(), () -> lines, true); }

    private synchronized void write(long turn, Supplier<List<String>> lines, boolean last) {
        if (closed || turn < written) return;
        written = turn;
        if (last) closed = true;
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(tmp, lines.get(), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ex) {
            logger.log(Level.WARNING, "Could not save " + file.getFileName() + ": " + ex.getMessage());
        }
    }
}
