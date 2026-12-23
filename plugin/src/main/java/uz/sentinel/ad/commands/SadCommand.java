package uz.sentinel.ad.commands;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import uz.sentinel.ad.SentinelADPlugin;
import uz.sentinel.ad.api.DupeType;
import uz.sentinel.ad.diagnostics.Finding;
import uz.sentinel.ad.suite.SuiteCompanion;
import uz.sentinel.common.Msg;
import uz.sentinel.common.Sched;
import uz.sentinel.common.SentinelCommand;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** {@code /sad}: help, version, reload (shared) plus suite, recent, testflag, seal, ledger, inspect, restore. */
public final class SadCommand {
    private final SentinelADPlugin plugin;
    private final Msg msg;

    private SadCommand(SentinelADPlugin plugin) {
        this.plugin = plugin;
        this.msg = plugin.msg();
    }

    public static SentinelCommand create(SentinelADPlugin plugin) {
        SadCommand c = new SadCommand(plugin);
        return new SentinelCommand(plugin, "ad", plugin.msg(), plugin::reloadSettings, c::stats)
                .sub("suite", "suite", "suite", "boshqa Sentinel pluginlari", (s, l, a) -> c.suite(s))
                .sub("recent", "recent", "recent [n]", "oxirgi flaglar", (s, l, a) -> c.recent(s, a))
                .sub("seal", "seal", "seal", "qo'ldagi buyumga noyob seriya berish", (s, l, a) -> c.seal(s))
                .sub("inspect", "inspect", "inspect", "qo'ldagi buyum ledger'da qayerda", (s, l, a) -> c.inspect(s))
                .sub("ledger", "ledger", "ledger [stats|reset]", "global buyum reestri", (s, l, a) -> c.ledger(s, a),
                        (s, a) -> a.length == 1 ? List.of("stats", "reset") : List.of())
                .sub("restore", "restore", "restore <id>", "olib tashlangan buyumni qaytarish", (s, l, a) -> c.restore(s, l, a))
                .sub("testflag", "testflag", "testflag <o'yinchi>", "sinov flagi (jazosiz)", (s, l, a) -> c.testFlag(s, l, a),
                        SentinelCommand.firstPlayer())
                .alias("info", "version");
    }

    private Map<String, Object> stats() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("Ledger", plugin.ledger() == null ? "-" : (plugin.ledger().enabled() ? "yoqilgan" : "o'chiq"));
        out.put("Xotiradagi flaglar", plugin.recent().size());
        if (plugin.droppedLogLines() > 0) out.put("Tashlab yuborilgan log qatorlari", plugin.droppedLogLines());
        return out;
    }

    private void seal(CommandSender sender) {
        if (!(sender instanceof Player player)) { msg.key(sender, "player-only"); return; }
        Sched.onEntity(plugin, player, () -> {
            var item = player.getInventory().getItemInMainHand();
            if (item.getType().isAir() || item.getAmount() != 1 || item.getMaxStackSize() != 1) {
                msg.send(sender, "&7Bitta stacklanmaydigan buyumni qo'lda ushlang.");
                return;
            }
            if (plugin.seal().isSealed(item)) { msg.send(sender, "&7Bu buyumda allaqachon seriya bor: &f" + plugin.seal().read(item)); return; }
            String serial = plugin.seal().apply(item);
            player.getInventory().setItemInMainHand(item);
            msg.send(sender, "&aSeriya berildi: &f" + serial);
        });
    }

    private void ledger(CommandSender sender, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("reset")) {
            plugin.ledger().reset();
            msg.send(sender, "&aLedger tozalandi; buyumlar joyi qayta yig'ilmoqda.");
            return;
        }
        msg.send(sender, "&7Ledger " + (plugin.ledger().enabled() ? "&ayoqilgan" : "&co'chiq") + "&7: &f" + plugin.ledger().stats());
    }

    private void inspect(CommandSender sender) {
        if (!(sender instanceof Player player)) { msg.key(sender, "player-only"); return; }
        Sched.onEntity(plugin, player, () -> msg.send(sender, "&7" + plugin.ledger().locate(player.getInventory().getItemInMainHand())));
    }

    private void restore(CommandSender sender, String label, String[] args) {
        if (!(sender instanceof Player player)) { msg.key(sender, "player-only"); return; }
        if (args.length < 1) { msg.key(sender, "usage", "label", label, "usage", "restore <id>"); return; }
        var item = plugin.ledger().claimRemoved(args[0]);
        if (item == null) {
            msg.send(sender, plugin.ledger().wasRestored(args[0]) ? "&cBu buyum allaqachon qaytarilgan." : "&cBu id bilan olib tashlangan buyum yo'q.");
            return;
        }
        plugin.audit("restore id=" + args[0] + " by=" + player.getName() + " uuid=" + player.getUniqueId() + " item="
                + item.getAmount() + "x" + item.getType().name().toLowerCase(java.util.Locale.ROOT));
        plugin.seal().replace(item); // the original is gone, so the returned item must not clash with a stale serial
        Sched.onEntity(plugin, player, () -> {
            var left = player.getInventory().addItem(item);
            left.values().forEach(i -> player.getWorld().dropItemNaturally(player.getLocation(), i));
            msg.send(sender, "&aBuyum qaytarildi (yangi seriya bilan).");
        });
    }

    private void suite(CommandSender sender) {
        msg.send(sender, "&fSentinel suite&7:");
        for (SuiteCompanion c : plugin.suite().companions()) {
            String state = plugin.suite().isInstalled(c) ? "&ao'rnatilgan" : c.released() ? "&eo'rnatilmagan" : "&8rejada";
            msg.raw(sender, "&7" + c.pluginName() + " &8(" + c.role() + ") " + state);
            if (c.released() && !plugin.suite().isInstalled(c)) msg.raw(sender, "  &8" + c.benefit() + " " + c.url());
        }
    }

    private void recent(CommandSender sender, String[] args) {
        int limit = 10;
        if (args.length > 0) {
            try { limit = Math.max(1, Math.min(50, Integer.parseInt(args[0]))); } catch (NumberFormatException ignored) { /* default */ }
        }
        List<Finding> findings = plugin.recent().latest(limit);
        if (findings.isEmpty()) { msg.send(sender, "&7Server ishga tushgandan beri flag yo'q."); return; }
        msg.send(sender, "&7Oxirgi " + findings.size() + " ta flag:");
        for (Finding f : findings) {
            msg.raw(sender, "&8" + f.time().truncatedTo(java.time.temporal.ChronoUnit.SECONDS) + " &c" + f.playerName() + " &e" + f.type().id()
                    + " &7" + f.confidence() + "%" + (f.test() ? " &8[test]" : ""));
        }
    }

    private void testFlag(CommandSender sender, String label, String[] args) {
        if (args.length < 1) { msg.key(sender, "usage", "label", label, "usage", "testflag <o'yinchi>"); return; }
        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) { msg.key(sender, "player-not-found"); return; }
        plugin.reporter().report(target.getUniqueId(), target.getName(), DupeType.OTHER, 50, "test flag from " + sender.getName(), true);
        msg.send(sender, "&7Sinov flagi yuborildi: &f" + target.getName());
    }
}
