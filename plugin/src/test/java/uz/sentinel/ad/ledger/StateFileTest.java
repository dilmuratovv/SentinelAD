package uz.sentinel.ad.ledger;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StateFileTest {
    @TempDir Path dir;

    /** A background save that only gets its turn after the shutdown save must not put old state back. */
    @Test
    void lateBackgroundSaveDoesNotReplaceTheShutdownSave() throws Exception {
        StateFile f = new StateFile(dir.resolve("a.dat"), Logger.getAnonymousLogger());
        List<Runnable> waiting = new ArrayList<>();
        f.saveAsync(waiting::add, () -> List.of("old"));
        f.close(List.of("final"));
        waiting.forEach(Runnable::run);
        f.save(List.of("after close"));
        assertEquals(List.of("final"), Files.readAllLines(f.path()));
    }

    @Test
    void backgroundSavesOutOfOrderKeepTheNewest() throws Exception {
        StateFile f = new StateFile(dir.resolve("a.dat"), Logger.getAnonymousLogger());
        List<Runnable> waiting = new ArrayList<>();
        f.saveAsync(waiting::add, () -> List.of("1"));
        f.saveAsync(waiting::add, () -> List.of("2"));
        waiting.get(1).run();
        waiting.get(0).run();
        assertEquals(List.of("2"), Files.readAllLines(f.path()));
    }
}
