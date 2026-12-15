package uz.sentinel.ad;

import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Keeps an old config.yml in step with the jar's default one. A plugin update never adds new sections to a file that
 * exists, so on start every top-level section and every direct key of a section that the default file has and the
 * server's file lacks is copied in, with its comments, at the end of its section. Nothing the admin wrote is changed or
 * removed, a copy of the old file is kept once per version as config.yml.bak-VERSION, and the plugin reloads the file.
 * Sections in {@code openMaps} hold the admin's own entries (names, commands): their keys are never added.
 */
public final class ConfigUpdate {
    private ConfigUpdate() { }

    private record Block(String key, int indent, List<String> lines) { }

    private static boolean blank(String s) { return s.isBlank(); }
    private static boolean comment(String s) { return s.stripLeading().startsWith("#"); }
    private static int indent(String s) { int i = 0; while (i < s.length() && s.charAt(i) == ' ') i++; return i; }

    /** The key of a "key:" line (not a list item or comment), or null. */
    private static String keyOf(String line) {
        if (blank(line) || comment(line)) return null;
        String t = line.stripLeading();
        if (t.startsWith("- ") || t.equals("-")) return null;
        int c = t.indexOf(':');
        if (c <= 0) return null;
        if (c + 1 < t.length() && t.charAt(c + 1) != ' ') return null;
        String k = t.substring(0, c).trim();
        if (k.length() >= 2 && (k.startsWith("\"") && k.endsWith("\"") || k.startsWith("'") && k.endsWith("'"))) k = k.substring(1, k.length() - 1);
        return k;
    }

    /** Splits lines[from,to) into blocks of keys at {@code indent}; comment lines directly above a key belong to it. */
    private static List<Block> blocks(List<String> lines, int from, int to, int indent) {
        List<Integer> keys = new ArrayList<>();
        for (int i = from; i < to; i++) if (indent(lines.get(i)) == indent && keyOf(lines.get(i)) != null) keys.add(i);
        int[] begin = new int[keys.size()];
        for (int n = 0; n < keys.size(); n++) {
            int s = keys.get(n);
            int lower = n == 0 ? from : keys.get(n - 1) + 1;
            while (s - 1 >= lower && comment(lines.get(s - 1))) s--;
            begin[n] = s;
        }
        List<Block> out = new ArrayList<>();
        for (int n = 0; n < keys.size(); n++) {
            int e = n + 1 < keys.size() ? begin[n + 1] : to;
            out.add(new Block(keyOf(lines.get(keys.get(n))), indent, new ArrayList<>(lines.subList(begin[n], e))));
        }
        return out;
    }

    private static int childIndent(List<String> lines, int from, int to) {
        for (int i = from; i < to; i++) {
            String l = lines.get(i);
            if (blank(l) || comment(l)) continue;
            return l.stripLeading().startsWith("-") ? -1 : indent(l) > 0 ? indent(l) : -1;
        }
        return -1;
    }

    /** Returns the merged text, or {@code live} itself when nothing is missing. {@code added} gets the keys added. */
    public static String merge(String defaults, String live, Set<String> openMaps, List<String> added) {
        String nl = live.contains("\r\n") ? "\r\n" : "\n";
        List<String> d = new ArrayList<>(List.of(defaults.split("\r?\n", -1)));
        List<String> l = new ArrayList<>(List.of(live.split("\r?\n", -1)));
        while (!l.isEmpty() && blank(l.get(l.size() - 1))) l.remove(l.size() - 1);
        List<Block> defTop = blocks(d, 0, d.size(), 0);
        Map<String, Block> liveTop = new LinkedHashMap<>();
        for (Block b : blocks(l, 0, l.size(), 0)) liveTop.put(b.key(), b);
        boolean changed = false;
        List<String> appended = new ArrayList<>();
        // sub-keys first (they edit lines in place, from the bottom up), then whole sections
        List<int[]> inserts = new ArrayList<>();
        List<List<String>> insertLines = new ArrayList<>();
        for (Block db : defTop) {
            Block lb = liveTop.get(db.key());
            if (lb == null) continue;
            if (openMaps.contains(db.key())) continue;
            int dKey = indexOfKey(db.lines());
            int ci = childIndent(db.lines(), dKey + 1, db.lines().size());
            if (ci < 0) continue;
            int lStart = indexOf(l, lb);
            int lKey = lStart + indexOfKey(lb.lines());
            int lEnd = lStart + lb.lines().size();
            int lci = childIndent(l, lKey + 1, lEnd);
            if (lci < 0) lci = ci;
            List<Block> dKids = blocks(db.lines(), dKey + 1, db.lines().size(), ci);
            List<String> have = new ArrayList<>();
            for (Block k : blocks(l, lKey + 1, lEnd, lci)) have.add(k.key());
            int last = lEnd;
            while (last > lKey + 1 && (blank(l.get(last - 1)) || comment(l.get(last - 1)) && indent(l.get(last - 1)) == 0)) last--;
            List<String> add = new ArrayList<>();
            for (Block k : dKids) {
                if (have.contains(k.key())) continue;
                for (String s : k.lines()) add.add(lci == ci ? s : reindent(s, ci, lci));
                added.add(db.key() + "." + k.key());
            }
            if (!add.isEmpty()) { inserts.add(new int[] { last }); insertLines.add(add); }
        }
        for (int i = inserts.size() - 1; i >= 0; i--) { l.addAll(inserts.get(i)[0], insertLines.get(i)); changed = true; }
        for (Block db : defTop) {
            if (liveTop.containsKey(db.key())) continue;
            if (appended.isEmpty() || !appended.get(appended.size() - 1).isEmpty()) appended.add("");
            appended.addAll(db.lines());
            while (!appended.isEmpty() && blank(appended.get(appended.size() - 1))) appended.remove(appended.size() - 1);
            added.add(db.key());
            changed = true;
        }
        if (!changed) return live;
        l.addAll(appended);
        return String.join(nl, l) + nl;
    }

    private static int indexOf(List<String> l, Block b) {
        outer:
        for (int i = 0; i + b.lines().size() <= l.size(); i++) {
            for (int j = 0; j < b.lines().size(); j++) if (!l.get(i + j).equals(b.lines().get(j))) continue outer;
            return i;
        }
        return 0;
    }

    private static int indexOfKey(List<String> lines) {
        for (int i = 0; i < lines.size(); i++) if (keyOf(lines.get(i)) != null) return i;
        return 0;
    }

    private static String reindent(String s, int from, int to) {
        if (blank(s)) return s;
        int cur = indent(s);
        return " ".repeat(Math.max(0, cur - from + to)) + s.stripLeading();
    }

    /** Called at the start of onEnable, before the config is read. */
    public static void run(JavaPlugin plugin, Set<String> openMaps) {
        File file = new File(plugin.getDataFolder(), "config.yml");
        if (!file.isFile()) return;
        try (InputStream in = plugin.getResource("config.yml")) {
            if (in == null) return;
            String defaults = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            String live = Files.readString(file.toPath(), StandardCharsets.UTF_8);
            List<String> added = new ArrayList<>();
            String merged = merge(defaults, live, openMaps, added);
            if (added.isEmpty()) return;
            File bak = new File(plugin.getDataFolder(), "config.yml.bak-" + plugin.getDescription().getVersion());
            if (!bak.exists()) Files.copy(file.toPath(), bak.toPath(), StandardCopyOption.COPY_ATTRIBUTES);
            File tmp = new File(plugin.getDataFolder(), "config.yml.tmp");
            Files.writeString(tmp.toPath(), merged, StandardCharsets.UTF_8);
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            plugin.reloadConfig();
            plugin.getLogger().info("config.yml updated to this version, added: " + String.join(", ", added)
                    + " (your values are unchanged; the old file is " + bak.getName() + ")");
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().warning("Config update skipped: " + e.getMessage());
        }
    }
}
