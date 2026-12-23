package uz.sentinel.ad.ledger;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RemovedFilesTest {
    @TempDir Path dir;

    @Test
    void anItemIsGivenBackOnce() throws Exception {
        RemovedFiles r = new RemovedFiles(dir);
        String id = r.put(new byte[]{1, 2, 3});
        assertFalse(r.wasRestored(id));
        assertArrayEquals(new byte[]{1, 2, 3}, r.claim(id));
        assertNull(r.claim(id));
        assertTrue(r.wasRestored(id));
    }

    @Test
    void aFailedRestoreCanBeTriedAgain() throws Exception {
        RemovedFiles r = new RemovedFiles(dir);
        String id = r.put(new byte[]{7});
        r.claim(id);
        r.unclaim(id);
        assertArrayEquals(new byte[]{7}, r.claim(id));
    }

    @Test
    void onlyRestoreIdsAreLookedUp() throws Exception {
        RemovedFiles r = new RemovedFiles(dir.resolve("removed"));
        Files.write(dir.resolve("x.bin"), new byte[]{1});
        assertNull(r.claim("../x"));
        assertNull(r.claim("20260101-000000-1"));
        assertFalse(r.wasRestored("../x"));
    }
}
