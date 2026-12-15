package uz.sentinel.ad;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigUpdateTest {
    private static final String DEFAULTS = "# top\nprefix: a\n\n# the mods\nmods:\n  # on?\n  enabled: true\n  action: kick\n  names:\n    x: y\n\nfreeze:\n  title: t\n\nlist:\n  - a\n";

    @Test
    void addsMissingSectionAndKeyKeepsAdminValues() {
        String live = "prefix: mine\nmods:\n  enabled: false\n";
        List<String> added = new ArrayList<>();
        String out = ConfigUpdate.merge(DEFAULTS, live, Set.of(), added);
        assertEquals(List.of("mods.action", "mods.names", "freeze", "list"), added);
        assertTrue(out.contains("prefix: mine"));
        assertTrue(out.contains("enabled: false"));
        assertTrue(out.indexOf("action: kick") < out.indexOf("freeze:"));
        assertTrue(out.contains("# the mods") == false || out.indexOf("# the mods") > out.indexOf("action"), out);
        assertTrue(out.contains("title: t"));
    }

    @Test
    void completeConfigIsUntouched() {
        List<String> added = new ArrayList<>();
        String live = DEFAULTS.replace("kick", "alert");
        assertEquals(live, ConfigUpdate.merge(DEFAULTS, live, Set.of(), added));
        assertTrue(added.isEmpty());
    }

    @Test
    void openMapKeysAreNotAdded() {
        List<String> added = new ArrayList<>();
        ConfigUpdate.merge("cmds:\n  a: 1\n  b: 2\n", "cmds:\n  a: 5\n", Set.of("cmds"), added);
        assertTrue(added.isEmpty());
    }

    @Test
    void keepsWindowsLineEndings() {
        String out = ConfigUpdate.merge("a: 1\nb: 2\n", "a: 1\r\n", Set.of(), new ArrayList<>());
        assertTrue(out.contains("\r\nb: 2\r\n"), out);
    }
}
