package uz.sentinel.ad.ledger;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Chest;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import uz.sentinel.ad.SentinelADPlugin;
import uz.sentinel.ad.api.DupeType;

/**
 * Crash dupes. When the server crashes, every chunk goes back to its last save and every player to theirs, and the
 * two are saved at different times: a player who took diamonds out of a chest and logged out (saved) before a crash
 * (the chest's chunk not saved yet) keeps the diamonds and finds them in the chest again. Crash exploits exist for
 * exactly that.
 *
 * <p>The counts the {@link ChunkAudit} keeps in memory are lost in a crash, so every take of watched stackables out of
 * a container or off the ground is appended to {@code journal.log} at once (one short line, flushed to the operating
 * system, so it survives the JVM dying). After an unclean shutdown the journal is replayed: a container that is back
 * to more than it held after the last journaled change, or a ground item whose entity id was picked up and is there
 * again, was rolled back. If the player who took the items still has them, the surplus is removed (from the chunk
 * when the player is already online, otherwise from the player when they join) and the player is flagged.</p>
 *
 * <p>What a player who is offline still has to give back is kept in {@code owed.dat} until they join, also over clean
 * restarts.</p>
 *
 * <p>A clean shutdown deletes the journal; lines older than two hours are dropped (the server has autosaved since).
 * Containers that hoppers or droppers fed in the meantime are skipped, since those moves are not journaled.</p>
 */
public final class CrashJournal implements Listener {
    private static final long KEEP_MS = 2L * 60 * 60 * 1000;

    /** A take by one player of one material out of one place. */
    private static final class Take {
        final UUID player; final String material; final int amount; final int playerBefore;
        Take(UUID player, String material, int amount, int playerBefore) {
            this.player = player; this.material = material; this.amount = amount; this.playerBefore = playerBefore;
        }
    }

    private static final class Place {
        String chunk;
        final Map<String, Integer> after = new TreeMap<>(); // latest journaled count per material (containers)
        final List<Take> takes = new ArrayList<>();
        boolean automated;
    }

    private final SentinelADPlugin plugin;
    private final StackSessions stacks;
    private final Path file;
    /** Guards {@link #out} and the file: events of any region write, a background task compacts. */
    private final Object io = new Object();
    private BufferedWriter out;
    private volatile boolean enabled, remove, started, forgotten;
    /** Replayed after a crash: container block id -> journal state. */
    private final Map<String, Place> containers = new java.util.concurrent.ConcurrentHashMap<>();
    /** Replayed after a crash: picked-up item entity id -> journal state. */
    private final Map<UUID, Place> items = new java.util.concurrent.ConcurrentHashMap<>();
    /** Containers touched by a journaled take in this run (hopper activity marks them). */
    private final Set<String> journaled = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Surplus to take back from a player when they join. */
    private final Map<UUID, Owed> owed = new java.util.concurrent.ConcurrentHashMap<>();
    private final StateFile owedFile;
    private final Map<UUID, Map<String, Integer>> quits = new java.util.concurrent.ConcurrentHashMap<>();
    private long found;

    public CrashJournal(SentinelADPlugin plugin, StackSessions stacks) {
        this.plugin = plugin;
        this.stacks = stacks;
        this.file = plugin.getDataFolder().toPath().resolve("journal.log");
        this.owedFile = new StateFile(plugin.getDataFolder().toPath().resolve("owed.dat"), plugin.getLogger());
    }

    public void applyConfig() {
        enabled = plugin.getConfig().getBoolean("rollback-guard.enabled", true) && plugin.getConfig().getBoolean("stackables.enabled", true);
        remove = plugin.getConfig().getString("rollback-guard.on-gain", "remove").equalsIgnoreCase("remove");
    }

    public long found() { return found; }

    /** A world was restored from a backup: replayed crash state belongs to a world that no longer exists. */
    public void clear() {
        containers.clear();
        items.clear();
        quits.clear();
        if (!started) { forgotten = true; return; }
        if (!owed.isEmpty()) { owed.clear(); saveOwed(); }
    }

    private void saveOwed() { owedFile.save(Owed.lines(owed)); }

    private void loadOwed() {
        if (!Files.isRegularFile(owedFile.path())) return;
        try { owed.putAll(Owed.parse(Files.readAllLines(owedFile.path(), StandardCharsets.UTF_8))); }
        catch (IOException ex) { plugin.getLogger().log(Level.WARNING, "Could not read owed.dat: " + ex.getMessage()); }
    }

    /** Quit snapshots written before the crash (the server saved those players at quit, so they hold). */
    public Map<UUID, Map<String, Integer>> quitSnapshots() { return quits; }

    public void start(boolean cleanShutdown) {
        applyConfig();
        started = true;
        // After a crash every world is a little older than the ledger recorded; only after a clean stop does that mean
        // a restored backup, whose players have nothing to give back.
        if (!(forgotten && cleanShutdown)) loadOwed();
        else if (Files.isRegularFile(owedFile.path())) saveOwed();
        if (!cleanShutdown && Files.isRegularFile(file)) replay();
        try {
            Files.deleteIfExists(file);
            Files.createDirectories(file.toAbsolutePath().getParent());
            out = Files.newBufferedWriter(file, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            // Replayed state not settled yet is written again, so a second crash before it is settled keeps it.
            for (Map.Entry<String, Place> e : containers.entrySet()) rewrite("C", e.getKey(), e.getValue());
            for (Map.Entry<UUID, Place> e : items.entrySet()) rewrite("I", e.getKey().toString(), e.getValue());
        } catch (IOException ex) {
            plugin.getLogger().log(Level.WARNING, "Could not open journal.log: " + ex.getMessage());
        }
        uz.sentinel.common.Sched.asyncTimer(plugin, this::compact, 20L * 60 * 30, 20L * 60 * 30);
        if (!containers.isEmpty() || !items.isEmpty()) {
            plugin.getLogger().warning("The server did not shut down cleanly: checking " + containers.size() + " containers and "
                    + items.size() + " ground items from the crash journal for rolled-back items.");
            for (World w : Bukkit.getWorlds()) for (Chunk c : w.getLoadedChunks()) { checkChunk(c); checkEntities(c.getEntities()); }
        }
    }

    /** Clean shutdown: everything is saved, nothing to replay. */
    public void stop() {
        synchronized (io) {
            try {
                if (out != null) out.close();
                Files.deleteIfExists(file);
            } catch (IOException ex) {
                plugin.getLogger().log(Level.WARNING, "Could not delete journal.log: " + ex.getMessage());
            }
            out = null;
        }
    }

    // ------------------------------------------------------------------ writing

    private void write(String line) {
        synchronized (io) {
            if (out == null) return;
            try {
                out.write(System.currentTimeMillis() + "\t" + line);
                out.newLine();
                out.flush(); // to the operating system: survives the JVM crashing
            } catch (IOException ex) {
                plugin.getLogger().log(Level.WARNING, "Could not write journal.log: " + ex.getMessage());
            }
        }
    }

    private void rewrite(String kind, String id, Place p) {
        StringBuilder sb = new StringBuilder("R\t").append(kind).append('\t').append(id).append('\t').append(p.chunk).append('\t')
                .append(Amounts.format(p.after)).append('\t').append(p.automated);
        for (Take t : p.takes) sb.append('\t').append(t.player).append(',').append(t.material).append(',').append(t.amount).append(',').append(t.playerBefore);
        write(sb.toString());
    }

    static String blockKey(Location l) {
        return l.getWorld().getUID() + ":" + l.getBlockX() + ":" + l.getBlockY() + ":" + l.getBlockZ();
    }

    /** A player took {@code amount} of a material out of a container; {@code containerAfter}: what the container holds now. */
    public void tookFromContainer(Location where, UUID player, String material, int amount, int containerAfter, int playerBefore) {
        if (!enabled) return;
        String id = blockKey(where);
        journaled.add(id);
        write("T\t" + id + "\t" + ChunkAudit.key(where.getWorld(), where.getBlockX() >> 4, where.getBlockZ() >> 4) + "\t" + player
                + "\t" + material + "\t" + amount + "\t" + containerAfter + "\t" + playerBefore);
    }

    /** A container's count changed for another reason the journal knows (a player put items in). */
    public void containerNow(Location where, String material, int count) {
        if (!enabled) return;
        String id = blockKey(where);
        if (!journaled.contains(id)) return;
        write("P\t" + id + "\t" + material + "\t" + count);
    }

    public void quit(UUID player, Map<String, Integer> amounts) {
        if (enabled) write("Q\t" + player + "\t" + Amounts.format(amounts));
    }

    @EventHandler(priority = EventPriority.MONITOR) public void joined(PlayerJoinEvent e) {
        if (enabled) write("J\t" + e.getPlayer().getUniqueId());
    }

    /** Hoppers and droppers change journaled containers without the journal seeing the amounts. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true) public void move(InventoryMoveItemEvent e) {
        if (!enabled || journaled.isEmpty() || !stacks.watching(e.getItem().getType())) return;
        for (Inventory inv : new Inventory[]{e.getSource(), e.getDestination()}) {
            Location l;
            try { l = inv.getLocation(); } catch (RuntimeException ex) { l = null; }
            if (l == null) continue;
            String id = blockKey(l);
            if (journaled.remove(id)) write("A\t" + id);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true) public void pickup(EntityPickupItemEvent e) {
        if (!enabled || !(e.getEntity() instanceof Player p)) return;
        ItemStack s = e.getItem().getItemStack();
        if (!stacks.watching(s.getType())) return;
        int taken = Math.max(0, s.getAmount() - e.getRemaining());
        if (taken <= 0) return;
        Location l = e.getItem().getLocation();
        write("G\t" + e.getItem().getUniqueId() + "\t" + ChunkAudit.key(l.getWorld(), l.getBlockX() >> 4, l.getBlockZ() >> 4) + "\t"
                + p.getUniqueId() + "\t" + s.getType().name() + "\t" + taken + "\t" + count(p).getOrDefault(s.getType().name(), 0));
    }

    // ------------------------------------------------------------------ replay after a crash

    private void replay() {
        long cutoff = System.currentTimeMillis() - KEEP_MS;
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String[] f = line.split("\t");
                if (f.length < 2) continue;
                long at;
                try { at = Long.parseLong(f[0]); } catch (NumberFormatException e) { continue; }
                try {
                    switch (f[1]) {
                        case "T" -> {
                            if (at < cutoff) continue;
                            Place p = containers.computeIfAbsent(f[2], k -> new Place());
                            p.chunk = f[3];
                            p.after.put(f[5], Integer.parseInt(f[7]));
                            p.takes.add(new Take(UUID.fromString(f[4]), f[5], Integer.parseInt(f[6]), Integer.parseInt(f[8])));
                        }
                        case "P" -> { Place p = containers.get(f[2]); if (p != null) p.after.put(f[3], Integer.parseInt(f[4])); }
                        case "A" -> { Place p = containers.get(f[2]); if (p != null) p.automated = true; }
                        case "G" -> {
                            if (at < cutoff) continue;
                            Place p = items.computeIfAbsent(UUID.fromString(f[2]), k -> new Place());
                            p.chunk = f[3];
                            p.takes.add(new Take(UUID.fromString(f[4]), f[5], Integer.parseInt(f[6]), Integer.parseInt(f[7])));
                        }
                        case "Q" -> quits.put(UUID.fromString(f[2]), Amounts.parse(f.length > 3 ? f[3] : "-"));
                        case "J" -> quits.remove(UUID.fromString(f[2])); // back online: the quit snapshot no longer holds
                        case "D" -> { if (f[2].equals("C")) containers.remove(f[3]); else items.remove(UUID.fromString(f[3])); }
                        case "R" -> { // state carried over from an earlier crash
                            Place p = new Place();
                            p.chunk = f[4];
                            p.after.putAll(Amounts.parse(f[5]));
                            p.automated = Boolean.parseBoolean(f[6]);
                            for (int i = 7; i < f.length; i++) {
                                String[] t = f[i].split(",");
                                p.takes.add(new Take(UUID.fromString(t[0]), t[1], Integer.parseInt(t[2]), Integer.parseInt(t[3])));
                            }
                            if (f[2].equals("C")) containers.put(f[3], p); else items.put(UUID.fromString(f[3]), p);
                        }
                        default -> { }
                    }
                } catch (RuntimeException ignored) { /* a line cut off by the crash */ }
            }
        } catch (IOException ex) {
            plugin.getLogger().log(Level.WARNING, "Could not read journal.log: " + ex.getMessage());
        }
        containers.values().removeIf(p -> p.automated || p.takes.isEmpty());
    }

    private void compact() {
        // Two hours after a take the server has autosaved both the chunk and the player: drop the old lines.
        // Runs in the background; events only wait for the short last part, which copies the lines written meanwhile.
        Path tmp = file.resolveSibling("journal.log.tmp");
        try {
            long size;
            synchronized (io) {
                if (out == null) return;
                size = Files.size(file); // every line is flushed: this is a line end
            }
            compact(file, tmp, size, System.currentTimeMillis() - KEEP_MS);
            synchronized (io) {
                if (out == null) return;
                try {
                    append(file, tmp, size);
                    out.close();
                    Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    out = Files.newBufferedWriter(file, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                }
            }
        } catch (IOException ex) {
            plugin.getLogger().log(Level.WARNING, "Could not compact journal.log: " + ex.getMessage());
        } finally {
            try { Files.deleteIfExists(tmp); } catch (IOException ignored) { }
        }
    }

    /** Copies the lines in the first {@code size} bytes of {@code from} that are not older than {@code cutoff}. */
    static void compact(Path from, Path to, long size, long cutoff) throws IOException {
        byte[] head;
        try (InputStream in = Files.newInputStream(from)) { head = in.readNBytes((int) Math.min(size, Integer.MAX_VALUE - 8)); }
        List<String> keep = new ArrayList<>();
        for (String line : new String(head, StandardCharsets.UTF_8).split("\\R")) {
            int tab = line.indexOf('\t');
            try { if (tab > 0 && Long.parseLong(line.substring(0, tab)) >= cutoff) keep.add(line); }
            catch (NumberFormatException ignored) { }
        }
        Files.write(to, keep, StandardCharsets.UTF_8);
    }

    /** Appends what {@code from} holds after its first {@code size} bytes. */
    static void append(Path from, Path to, long size) throws IOException {
        try (InputStream in = Files.newInputStream(from); OutputStream tail = Files.newOutputStream(to, StandardOpenOption.APPEND)) {
            in.skipNBytes(size);
            in.transferTo(tail);
        }
    }

    private Map<String, Integer> count(Player p) {
        Map<String, Integer> m = new TreeMap<>();
        stacks.countInto(m, p.getInventory().getContents());
        stacks.countInto(m, new ItemStack[]{p.getItemOnCursor()});
        stacks.countInto(m, p.getEnderChest().getContents());
        return m;
    }

    private static Inventory fullInventory(Block b) {
        BlockState state = b.getState(false);
        if (state instanceof Chest c) return c.getInventory(); // both halves of a double chest
        return Holders.containerInventory(state);
    }

    @EventHandler(priority = EventPriority.MONITOR) public void chunkLoad(ChunkLoadEvent e) {
        if (!containers.isEmpty()) checkChunk(e.getChunk());
    }

    @EventHandler(priority = EventPriority.MONITOR) public void entitiesLoad(EntitiesLoadEvent e) {
        if (!items.isEmpty()) checkEntities(e.getEntities().toArray(new Entity[0]));
    }

    private void checkChunk(Chunk c) {
        if (containers.isEmpty()) return;
        String ck = ChunkAudit.key(c);
        for (var it = containers.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            Place p = e.getValue();
            if (!ck.equals(p.chunk)) continue;
            it.remove();
            String[] k = e.getKey().split(":");
            World w = Bukkit.getWorld(UUID.fromString(k[0]));
            if (w == null) continue;
            Block b = w.getBlockAt(Integer.parseInt(k[1]), Integer.parseInt(k[2]), Integer.parseInt(k[3]));
            Inventory inv = fullInventory(b);
            if (inv == null) continue;
            Map<String, Integer> now = new TreeMap<>();
            stacks.countInto(now, inv.getContents());
            boolean removed = false;
            for (Map.Entry<String, Integer> g : Amounts.gains(p.after, now, 1).entrySet()) {
                removed |= settle(g.getKey(), g.getValue(), p.takes, inv, null, b.getLocation());
            }
            if (!removed) write("D\tC\t" + e.getKey());
        }
    }

    private void checkEntities(Entity[] entities) {
        for (Entity en : entities) {
            if (!(en instanceof Item item)) continue;
            Place p = items.remove(item.getUniqueId());
            if (p == null) continue;
            // The very entity a player picked up is back: its chunk was rolled back.
            boolean removed = false;
            for (Take t : p.takes) {
                removed |= settle(t.material, Math.min(t.amount, item.getItemStack().getAmount()), List.of(t), null, item, item.getLocation());
            }
            if (!removed) write("D\tI\t" + item.getUniqueId());
        }
    }

    /**
     * {@code gain} items of a material are back in a container or on the ground. For each player who took them: if
     * they still have them, take the surplus back (from the chunk when the player is online, else when they join).
     * Returns whether the chunk was changed: then the journal keeps the place, because another crash before the chunk
     * is saved would bring the items back again. Otherwise the place is done with (a "D" line).
     */
    private boolean settle(String material, int gain, List<Take> takes, Inventory container, Item ground, Location where) {
        Material m = Material.matchMaterial(material);
        if (m == null) return false;
        boolean changed = false;
        for (Take t : takes) {
            if (gain <= 0) break;
            if (!t.material.equals(material)) continue;
            int n = Math.min(gain, t.amount);
            gain -= n;
            Player online = Bukkit.getPlayer(t.player);
            if (online == null) { // check when they come back
                owed.merge(t.player, new Owed(Map.of(material, n), Map.of(material, t.playerBefore), describe(where)), Owed::plus);
                saveOwed();
                continue;
            }
            int kept = Math.min(n, count(online).getOrDefault(material, 0) - t.playerBefore);
            if (kept <= 0) continue; // the player's data went back too: no dupe
            Removal removed = new Removal(m, kept);
            if (remove) { if (container != null) removed.from(container); else removed.from(ground); }
            changed |= removed.taken() > 0;
            report(t.player, "+" + kept + " " + material.toLowerCase(java.util.Locale.ROOT) + " came back at " + describe(where)
                    + " after a crash while this player kept the ones they had taken" + outcome(removed));
        }
        return changed;
    }

    /** After the other plugins' join handling of {@link OfflineAudit} (LOWEST) but still before rewards. */
    @EventHandler(priority = EventPriority.LOW) public void join(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Owed due = owed.remove(p.getUniqueId());
        if (due == null) return;
        Map<String, Integer> now = count(p);
        boolean changed = false;
        for (Map.Entry<String, Integer> d : due.amounts().entrySet()) {
            Material m = Material.matchMaterial(d.getKey());
            if (m == null) continue;
            int kept = Math.min(d.getValue(), now.getOrDefault(d.getKey(), 0) - due.before().getOrDefault(d.getKey(), 0));
            if (kept <= 0) continue;
            Removal removed = new Removal(m, kept);
            if (remove) removed.from(p.getInventory()).from(p.getEnderChest());
            changed |= removed.taken() > 0;
            report(p.getUniqueId(), "+" + kept + " " + d.getKey().toLowerCase(java.util.Locale.ROOT) + " they took came back at " + due.where()
                    + " after a crash while they kept them" + outcome(removed));
        }
        if (changed) p.saveData(); // before the debt is dropped: another crash must not bring the items back
        saveOwed();
    }

    private String outcome(Removal removed) {
        if (!remove) return "";
        String id = plugin.ledger() == null ? null : plugin.ledger().backup(removed);
        return (removed.left() == 0 ? " (removed" : " (" + removed.left() + " not removed") + (id == null ? "" : ", restore id " + id) + ")";
    }

    private void report(UUID player, String detail) {
        found++;
        OfflinePlayer op = Bukkit.getOfflinePlayer(player);
        plugin.reporter().report(player, op.getName() == null ? player.toString() : op.getName(), DupeType.STACK_GAIN, 90,
                "crash dupe: " + detail, false);
    }

    private static String describe(Location l) {
        return l.getWorld().getName() + " " + l.getBlockX() + "," + l.getBlockY() + "," + l.getBlockZ();
    }
}
