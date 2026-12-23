package uz.sentinel.ad.ledger;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Items to take back from a player when they join: what they took out of a place that a crash filled again.
 *
 * @param amounts material name -> amount that came back in the world
 * @param before  material name -> what the player had before they took it; never taken below that
 * @param where   the place, for the report
 */
record Owed(Map<String, Integer> amounts, Map<String, Integer> before, String where) {

    Owed plus(Owed other) {
        Map<String, Integer> low = new TreeMap<>(before);
        other.before.forEach((k, v) -> low.merge(k, v, Math::min));
        return new Owed(Amounts.sum(amounts, other.amounts), low, other.where);
    }

    String line(UUID player) {
        return player + "\t" + Amounts.format(amounts) + "\t" + Amounts.format(before) + "\t" + where.replace('\t', ' ');
    }

    static List<String> lines(Map<UUID, Owed> all) {
        return all.entrySet().stream().map(e -> e.getValue().line(e.getKey())).toList();
    }

    static Map<UUID, Owed> parse(Collection<String> lines) {
        Map<UUID, Owed> out = new ConcurrentHashMap<>();
        for (String line : lines) {
            String[] f = line.split("\t");
            if (f.length != 4) continue;
            try { out.put(UUID.fromString(f[0]), new Owed(Amounts.parse(f[1]), Amounts.parse(f[2]), f[3])); }
            catch (IllegalArgumentException ignored) { /* damaged line */ }
        }
        return out;
    }
}
