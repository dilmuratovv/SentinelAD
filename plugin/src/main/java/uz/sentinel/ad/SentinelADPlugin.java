package uz.sentinel.ad;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import uz.sentinel.ad.ledger.CommandActivity;
import uz.sentinel.ad.ledger.LedgerService;
import uz.sentinel.ad.ledger.StackSessions;
import uz.sentinel.ad.protection.Seal;
import uz.sentinel.ad.protection.TransferProtection;
import uz.sentinel.ad.commands.SadCommand;
import uz.sentinel.ad.compat.ServerCompatibility;
import uz.sentinel.ad.diagnostics.AuditLog;
import uz.sentinel.ad.diagnostics.DupeReporter;
import uz.sentinel.ad.diagnostics.RecentFindings;
import uz.sentinel.ad.suite.SuiteCompanion;
import uz.sentinel.ad.suite.SuiteManager;
import uz.sentinel.common.Msg;
import uz.sentinel.common.Sched;
import uz.sentinel.common.config.ConfigMigration;

public final class SentinelADPlugin extends JavaPlugin {
    private final RecentFindings recent = new RecentFindings(200);
    private final SuiteManager suite = new SuiteManager();
    private volatile AuditLog auditLog;
    private final Msg msg = new Msg("SentinelAD");
    private volatile boolean debug;
    private volatile boolean alertStaff = true;
    private volatile boolean alertConsole = true;
    private DupeReporter reporter;
    private Seal seal;
    private LedgerService ledger;
    private StackSessions stacks;
    private uz.sentinel.ad.ledger.ChunkAudit chunks;
    private uz.sentinel.ad.ledger.OfflineAudit offline;
    private uz.sentinel.ad.ledger.CrashJournal journal;

    @Override
    public void onEnable() {
        String version = Bukkit.getMinecraftVersion();
        if (!ServerCompatibility.isSupported(version)) {
            getLogger().severe("Minecraft " + version + " is not supported (needs 1.21 to 26.x). Disabling.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        ConfigMigration.run(this, java.util.Map.of(), java.util.Set.of("item-commands"));
        applyConfig();

        reporter = new DupeReporter(this, recent, () -> auditLog, msg::prefix, () -> alertStaff, () -> alertConsole);

        seal = new Seal(this);
        getServer().getPluginManager().registerEvents(new TransferProtection(this, seal), this);
        CommandActivity commands = new CommandActivity();
        commands.offlineResolver(name -> {
            var op = Bukkit.getOfflinePlayerIfCached(name);
            return op == null ? null : op.getUniqueId();
        });
        ledger = new LedgerService(this, seal, commands);
        stacks = new StackSessions(this, ledger.holders(), commands);
        // Chunk and offline checks must see the forget hook before the ledger may fire it (world rollback on start).
        chunks = new uz.sentinel.ad.ledger.ChunkAudit(this, stacks, commands);
        offline = new uz.sentinel.ad.ledger.OfflineAudit(this, stacks, commands);
        ledger.onForget(chunks::clear);
        ledger.onForget(offline::clear);
        stacks.audit(chunks);
        journal = new uz.sentinel.ad.ledger.CrashJournal(this, stacks);
        stacks.journal(journal);
        offline.journal(journal);
        ledger.onForget(journal::clear);
        stacks.applyConfig();
        ledger.start();
        chunks.start(ledger.lastShutdownClean());
        journal.start(ledger.lastShutdownClean());
        offline.start(ledger.lastShutdownClean());
        getServer().getPluginManager().registerEvents(commands, this);
        getServer().getPluginManager().registerEvents(ledger, this);
        getServer().getPluginManager().registerEvents(stacks, this);
        getServer().getPluginManager().registerEvents(chunks, this);
        getServer().getPluginManager().registerEvents(offline, this);
        getServer().getPluginManager().registerEvents(journal, this);
        // Old logs are otherwise only pruned at startup, which a long-running server never reaches.
        Sched.asyncTimer(this, () -> {
            AuditLog log = auditLog;
            if (log != null) log.cleanup(getConfig().getInt("logging.retention-days", 30));
        }, 20L * 60 * 60, 20L * 60 * 60 * 6);

        SadCommand.create(this).register("sad");

        getLogger().info("SentinelAD " + getPluginMeta().getVersion() + " enabled on Minecraft " + version + ".");
        for (String setting : uz.sentinel.ad.diagnostics.PaperExploitAudit.check(new java.io.File("."))) {
            getLogger().warning("config/paper-global.yml has " + setting + ": true. This re-enables a duplication or block-break"
                    + " exploit that Paper fixes; stackable items made that way are not tracked. Set it to false unless you need it.");
        }
        announceSuite();
    }

    @Override
    public void onDisable() {
        if (chunks != null) chunks.stop();
        if (offline != null) offline.stop();
        if (journal != null) journal.stop(); // after the stop snapshots: a clean shutdown leaves no journal
        if (ledger != null) ledger.stop();
        AuditLog log = auditLog;
        auditLog = null;
        if (log != null) log.close();
        Sched.cancelAll(this);
    }

    /** Re-reads config.yml. Called on enable and by {@code /sad reload}. */
    public void reloadSettings() {
        reloadConfig();
        applyConfig();
        if (ledger != null) ledger.applyConfig();
        if (stacks != null) stacks.applyConfig();
        if (chunks != null) chunks.applyConfig();
        if (offline != null) offline.applyConfig();
        if (journal != null) journal.applyConfig();
    }

    private void applyConfig() {
        // A config.yml written by an older version lacks newer keys; fall back to the bundled defaults.
        var bundled = getResource("config.yml");
        if (bundled != null) {
            getConfig().setDefaults(YamlConfiguration.loadConfiguration(new InputStreamReader(bundled, StandardCharsets.UTF_8)));
        }
        msg.load(getConfig().getConfigurationSection("messages"));
        debug = getConfig().getBoolean("debug", false);
        alertStaff = getConfig().getBoolean("alerts.staff", true);
        alertConsole = getConfig().getBoolean("alerts.console", true);

        AuditLog previous = auditLog;
        if (getConfig().getBoolean("logging.enabled", true)) {
            if (previous == null) {
                AuditLog created = new AuditLog(getDataFolder().toPath().resolve("logs"), getLogger());
                created.cleanup(getConfig().getInt("logging.retention-days", 30));
                auditLog = created;
            }
        } else {
            auditLog = null;
            if (previous != null) previous.close();
        }
    }

    private void announceSuite() {
        if (!getConfig().getBoolean("suite.recommend-companions", true)) return;
        for (SuiteCompanion companion : suite.missing()) {
            getLogger().info("Tip: " + companion.pluginName() + " (" + companion.role() + ") is not installed. "
                    + companion.benefit() + " " + companion.url());
        }
    }

    public RecentFindings recent() { return recent; }
    public SuiteManager suite() { return suite; }
    public DupeReporter reporter() { return reporter; }
    public Seal seal() { return seal; }
    public LedgerService ledger() { return ledger; }
    public uz.sentinel.ad.ledger.ChunkAudit chunks() { return chunks; }
    /** Writes a staff action to the console and the dupe log. */
    public void audit(String text) {
        getLogger().info(text);
        AuditLog log = auditLog;
        if (log != null) log.note(text);
    }
    public long droppedLogLines() { AuditLog log = auditLog; return log == null ? 0 : log.dropped(); }
    public String prefix() { return msg.prefix(); }
    public Msg msg() { return msg; }
    public boolean debug() { return debug; }
}
