package uz.sentinel.ad.ledger;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CrashJournalTest {
    @TempDir Path dir;

    /** Lines written while the background task compacts are kept, old ones are dropped. */
    @Test
    void compactingKeepsLinesWrittenMeanwhile() throws Exception {
        Path file = dir.resolve("journal.log"), tmp = dir.resolve("journal.log.tmp");
        Files.writeString(file, "100\told\n900\tnew\nbroken\n");
        long size = Files.size(file);
        Files.writeString(file, "950\tmeanwhile\n", java.nio.file.StandardOpenOption.APPEND);
        CrashJournal.compact(file, tmp, size, 500);
        CrashJournal.append(file, tmp, size);
        assertEquals(List.of("900\tnew", "950\tmeanwhile"), Files.readAllLines(tmp));
    }

    @Test
    void owedItemsSurviveTheFile() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        Map<UUID, Owed> all = Map.of(a, new Owed(Map.of("DIAMOND", 64), Map.of("DIAMOND", 3), "world 1,2,3"),
                b, new Owed(Map.of("EMERALD", 5), Map.of("EMERALD", 0), "world nether 0,64,0"));
        assertEquals(all, Owed.parse(Owed.lines(all)));
        assertTrue(Owed.parse(List.of("damaged", "not-a-uuid\tA=1\tA=0\tworld")).isEmpty());
    }

    @Test
    void owedFromTwoPlacesAddsUpAndKeepsTheLowestBefore() {
        Owed sum = new Owed(Map.of("DIAMOND", 10), Map.of("DIAMOND", 20), "a")
                .plus(new Owed(Map.of("DIAMOND", 5, "EMERALD", 1), Map.of("DIAMOND", 30, "EMERALD", 2), "b"));
        assertEquals(Map.of("DIAMOND", 15, "EMERALD", 1), sum.amounts());
        assertEquals(Map.of("DIAMOND", 20, "EMERALD", 2), sum.before());
    }

    /** 26.x keeps paper-world.yml in the dimension folder, not in Bukkit's world folder. */
    @Test
    void worldConfigFolder() {
        assertEquals(dir.resolve("dimensions/minecraft/overworld").toFile(), HopperEvents.folder(world(NewWorld.class)));
        assertEquals(dir.toFile(), HopperEvents.folder(world(org.bukkit.World.class)));
    }

    public interface NewWorld extends org.bukkit.World { Path getWorldPath(); }

    private org.bukkit.World world(Class<?> type) {
        return (org.bukkit.World) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{type}, (p, m, a) ->
                m.getName().equals("getWorldPath") ? dir.resolve("dimensions/minecraft/overworld") : m.getName().equals("getWorldFolder") ? dir.toFile() : null);
    }
}
