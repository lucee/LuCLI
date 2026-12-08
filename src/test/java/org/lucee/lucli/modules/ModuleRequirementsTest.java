package org.lucee.lucli.modules;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModuleRequirementsTest {

    @TempDir
    Path dir;

    private ModuleConfig config(String json) throws Exception {
        Path module = Files.createDirectories(dir.resolve("mod" + System.nanoTime()));
        Files.writeString(module.resolve("module.json"), json);
        return ModuleConfig.load(module);
    }

    @Test
    void parsesRequires() throws Exception {
        ModuleConfig c = config("{\"name\":\"m\",\"requires\":{\"lucli\":\"0.7.0\",\"lucee\":\">=7.0.0\"}}");
        assertEquals("0.7.0", c.getRequiresLucli());
        assertEquals(">=7.0.0", c.getRequiresLucee());
    }

    @Test
    void noRequiresMeansNoRequirements() throws Exception {
        ModuleConfig c = config("{\"name\":\"m\"}");
        assertNull(c.getRequiresLucli());
        assertNull(c.getRequiresLucee());
        assertNull(ModuleRequirements.unmetMessage("m", c, "0.1.0", () -> fail("must not be looked up")));
    }

    @Test
    void unquotedNumberIsNotIgnored() throws Exception {
        ModuleConfig c = config("{\"name\":\"m\",\"requires\":{\"lucee\":7.1}}");
        assertEquals("7.1", c.getRequiresLucee());
    }

    @Test
    void comparesNumericParts() {
        assertTrue(ModuleRequirements.compare("7.0.4.34-SNAPSHOT", "7.0.0") > 0);
        assertTrue(ModuleRequirements.compare("6.2.2.91", "7.0") < 0);
        assertEquals(0, ModuleRequirements.compare("7.0", "7.0.0.0"));
        assertEquals(0, ModuleRequirements.compare("0.7.0.21-SNAPSHOT", "0.7.0.21"));
        assertTrue(ModuleRequirements.compare("0.10.0", "0.9.9") > 0, "numeric, not text, comparison");
        assertTrue(ModuleRequirements.compare("7.0.0.9", "7.0.0.10") < 0);
    }

    @Test
    void metRequirementsGiveNoMessage() throws Exception {
        ModuleConfig c = config("{\"requires\":{\"lucli\":\">=0.7.0\",\"lucee\":\"7.0\"}}");
        assertNull(ModuleRequirements.unmetMessage("m", c, "0.7.0.21-SNAPSHOT", () -> "7.0.4.34"));
    }

    @Test
    void unmetLucliNamesModuleAndVersions() throws Exception {
        ModuleConfig c = config("{\"requires\":{\"lucli\":\"1.0.0\"}}");
        String msg = ModuleRequirements.unmetMessage("my-mod", c, "0.7.0.21", () -> fail("lucee not required"));
        assertNotNull(msg);
        assertTrue(msg.contains("my-mod") && msg.contains("LuCLI 1.0.0") && msg.contains("0.7.0.21"), msg);
    }

    @Test
    void unmetLuceeIsReported() throws Exception {
        ModuleConfig c = config("{\"requires\":{\"lucee\":\">=7.1\"}}");
        String msg = ModuleRequirements.unmetMessage("my-mod", c, "0.7.0", () -> "7.0.4.34");
        assertNotNull(msg);
        assertTrue(msg.contains("Lucee 7.1") && msg.contains("7.0.4.34"), msg);
    }

    @Test
    void bothUnmetAreListed() throws Exception {
        ModuleConfig c = config("{\"requires\":{\"lucli\":\"2.0\",\"lucee\":\"9.0\"}}");
        assertEquals(2, ModuleRequirements.unmet("m", c, "0.7.0", () -> "7.0.0").size());
    }

    @Test
    void luceeIsOnlyLookedUpWhenDeclared() throws Exception {
        AtomicInteger lookups = new AtomicInteger();
        ModuleConfig c = config("{\"requires\":{\"lucli\":\"0.1\"}}");
        ModuleRequirements.unmet("m", c, "0.7.0", () -> {
            lookups.incrementAndGet();
            return "7.0.0";
        });
        assertEquals(0, lookups.get());
    }

    @Test
    void invalidRequirementIsAnError() throws Exception {
        ModuleConfig c = config("{\"requires\":{\"lucee\":\"^7.x\"}}");
        String msg = ModuleRequirements.unmetMessage("m", c, "0.7.0", () -> "7.0.0");
        assertNotNull(msg);
        assertTrue(msg.contains("invalid requires.lucee") && msg.contains("^7.x"), msg);
    }

    @Test
    void unknownRunningVersionDoesNotBlock() throws Exception {
        ModuleConfig c = config("{\"requires\":{\"lucli\":\"1.0\",\"lucee\":\"7.0\"}}");
        assertNull(ModuleRequirements.unmetMessage("m", c, "unknown", () -> null));
    }
}
