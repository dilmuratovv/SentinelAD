package uz.sentinel.ad.ledger;

import java.io.File;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.Inventory;

/**
 * Paper can be told not to fire InventoryMoveItemEvent for hoppers ({@code hopper.disable-move-event}, a common
 * "optimisation"). Then items a hopper pushes into an open chest arrive unseen and look created from nothing (an
 * ender pearl farm feeding a chest, for example). This reads the setting per world and tells whether a container
 * can be filled by a machine next to it.
 */
final class HopperEvents {
    private static final Map<String, Boolean> DISABLED = new ConcurrentHashMap<>();
    private static volatile Boolean defaults;

    private HopperEvents() { }

    /** Re-reads the Paper world configuration (on enable and reload). Logs the worlds where move events are off. */
    static void load(Logger log) {
        DISABLED.clear();
        defaults = read(new File("config/paper-world-defaults.yml"), false);
        for (World w : Bukkit.getWorlds()) {
            if (disabledIn(w)) log.warning("Paper hopper.disable-move-event is true in world '" + w.getName()
                    + "': hopper transfers cannot be seen, so containers fed by hoppers or droppers are not checked for stackable dupes there.");
        }
    }

    static boolean disabledIn(World w) {
        if (w == null) return false;
        return DISABLED.computeIfAbsent(w.getName(), n -> {
            boolean base = defaults != null && defaults;
            return read(new File(folder(w), "paper-world.yml"), base);
        });
    }

    /** Where Paper keeps this world's config: the dimension folder on 26.x, the world folder before. */
    static File folder(World w) {
        try { return ((java.nio.file.Path) w.getClass().getMethod("getWorldPath").invoke(w)).toFile(); }
        catch (ReflectiveOperationException | RuntimeException older) { return w.getWorldFolder(); }
    }

    private static boolean read(File f, boolean fallback) {
        if (!f.isFile()) return fallback;
        try {
            YamlConfiguration c = YamlConfiguration.loadConfiguration(f);
            Object v = c.get("hopper.disable-move-event");
            if (v instanceof Boolean b) return b;
            if (v instanceof String s && !s.equalsIgnoreCase("default")) return Boolean.parseBoolean(s);
            return fallback;
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    /** True when a hopper or dropper can push into this container, or it is a hopper itself (it pulls and picks up). */
    static boolean fedByMachines(Inventory top) {
        Location at;
        try { at = top.getLocation(); } catch (RuntimeException e) { return false; }
        if (at == null || at.getWorld() == null) return false;
        Block base = at.getBlock();
        if (feeds(base)) return true;
        // the other half of a double chest
        for (BlockFace f : new BlockFace[]{BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
            Block other = base.getRelative(f);
            if (other.getType() == base.getType() && (base.getType() == Material.CHEST || base.getType() == Material.TRAPPED_CHEST)
                    && top.getSize() > 27 && feeds(other)) return true;
        }
        return false;
    }

    private static boolean feeds(Block container) {
        Material type = container.getType();
        if (type == Material.HOPPER || type == Material.DROPPER || type == Material.DISPENSER || type == Material.CRAFTER) return true;
        for (BlockFace f : new BlockFace[]{BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
            Block n = container.getRelative(f);
            Material m = n.getType();
            if (m != Material.HOPPER && m != Material.DROPPER && m != Material.CRAFTER) continue;
            if (n.getBlockData() instanceof Directional d && d.getFacing() == f.getOppositeFace()) return true;
        }
        return false;
    }
}
