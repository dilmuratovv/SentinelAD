package uz.sentinel.ad.ledger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.atomic.AtomicInteger;

/** The {@code removed/} folder: one file per item the plugin took away. Each can be given back once. */
final class RemovedFiles {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final Path dir;
    private final AtomicInteger seq = new AtomicInteger();

    RemovedFiles(Path dir) { this.dir = dir; }

    /** Stores an item and returns its restore id. */
    String put(byte[] item) throws IOException {
        Files.createDirectories(dir);
        String id = LocalDateTime.now().format(TIME) + "-" + seq.incrementAndGet();
        Files.write(dir.resolve(id + ".bin"), item);
        return id;
    }

    /** Marks the item as given back ({@code <id>.restored}) and returns it; null when unknown or already given back. */
    byte[] claim(String id) throws IOException {
        if (!id.matches("[0-9]{8}-[0-9]{6}-[0-9]+")) return null;
        Path file = dir.resolve(id + ".bin");
        if (!Files.isRegularFile(file)) return null;
        byte[] item = Files.readAllBytes(file);
        Files.move(file, dir.resolve(id + ".restored"), StandardCopyOption.ATOMIC_MOVE); // fails for the second of two at once
        return item;
    }

    boolean wasRestored(String id) {
        return id.matches("[0-9]{8}-[0-9]{6}-[0-9]+") && Files.isRegularFile(dir.resolve(id + ".restored"));
    }

    /** The item could not be given after all. */
    void unclaim(String id) throws IOException {
        Files.move(dir.resolve(id + ".restored"), dir.resolve(id + ".bin"));
    }
}
