package uz.sentinel.ad;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 3.0.0 layout: Folia flag, /sad, sentinel.ad.* permissions with the old names as parents, config header. */
class PluginYmlTest {
    private static YamlConfiguration load(String name, char separator) {
        YamlConfiguration y = new YamlConfiguration();
        y.options().pathSeparator(separator);
        try (var in = new InputStreamReader(Objects.requireNonNull(PluginYmlTest.class.getResourceAsStream("/" + name)), StandardCharsets.UTF_8)) {
            y.load(in);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        return y;
    }

    @Test
    void foliaCommandAndPermissions() {
        YamlConfiguration y = load("plugin.yml", '/');
        assertTrue(y.getBoolean("folia-supported"));
        assertTrue(y.isConfigurationSection("commands/sad"));
        for (String a : new String[] {"help", "version", "reload", "alerts", "bypass", "seal", "ledger"}) {
            assertTrue(y.isConfigurationSection("permissions/sentinel.ad." + a), a);
        }
        assertTrue(y.getBoolean("permissions/sentinelad.alerts/children/sentinel.ad.alerts"));
        assertTrue(y.getBoolean("permissions/sentinelad.info/children/sentinel.ad.version"));
        assertEquals("false", String.valueOf(y.get("permissions/sentinel.ad.bypass/default")));
        assertEquals("false", String.valueOf(y.get("permissions/sentinelad.bypass/default")));
    }

    @Test
    void configHeader() {
        YamlConfiguration c = load("config.yml", '.');
        assertEquals(3, c.getInt("config-version"));
        assertTrue(c.contains("debug"));
        assertTrue(c.getString("messages.prefix").contains("SentinelAD"));
        assertTrue(c.contains("messages.no-permission"));
    }
}
