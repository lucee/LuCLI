package org.lucee.lucli.server;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Server names must never resolve outside the LuCLI servers directory (#192).
 */
class ServerNameValidationTest {

    @TempDir
    Path tempDir;

    private String previousLucliHome;
    private Path lucliHome;

    @BeforeEach
    void setHome() {
        previousLucliHome = System.getProperty("lucli.home");
        lucliHome = tempDir.resolve("home");
        System.setProperty("lucli.home", lucliHome.toString());
    }

    @AfterEach
    void restoreHome() {
        if (previousLucliHome == null) {
            System.clearProperty("lucli.home");
        } else {
            System.setProperty("lucli.home", previousLucliHome);
        }
    }

    @Test
    void pruneByNameRejectsTraversalAndDeletesNothing() throws Exception {
        LuceeServerManager manager = new LuceeServerManager();
        Path sibling = lucliHome.resolve("s2");
        Files.createDirectories(sibling.resolve("keep"));
        Path victim = tempDir.resolve("victim");
        Files.createDirectories(victim);

        LuceeServerManager.PruneResult r1 = manager.forcePruneServerByName("../s2");
        LuceeServerManager.PruneResult r2 = manager.pruneServerByName("../s2");
        LuceeServerManager.PruneResult r3 = manager.forcePruneServerByName(victim.toAbsolutePath().toString());
        LuceeServerManager.PruneResult r4 = manager.forcePruneServerByName("..");

        for (LuceeServerManager.PruneResult r : new LuceeServerManager.PruneResult[] { r1, r2, r3, r4 }) {
            assertFalse(r.isSuccess());
            assertTrue(r.getMessage().startsWith("Invalid server name"), r.getMessage());
        }
        assertTrue(Files.isDirectory(sibling.resolve("keep")));
        assertTrue(Files.isDirectory(victim));
        assertTrue(Files.isDirectory(lucliHome.resolve("servers")));
        assertNull(manager.getServerInfoByName("../s2"));
    }

    @Test
    void pruneByNameStillRemovesAValidStoppedServer() throws Exception {
        LuceeServerManager manager = new LuceeServerManager();
        Path serverDir = lucliHome.resolve("servers").resolve("my-server");
        Files.createDirectories(serverDir.resolve("conf"));

        LuceeServerManager.PruneResult result = manager.pruneServerByName("my-server");

        assertTrue(result.isSuccess(), result.getMessage());
        assertFalse(Files.exists(serverDir));
    }

    @Test
    void serverDirForRejectsTraversal() throws Exception {
        LuceeServerManager manager = new LuceeServerManager();
        assertThrows(IllegalArgumentException.class, () -> manager.serverDirFor("../x"));
        assertThrows(IllegalArgumentException.class, () -> manager.serverDirFor("/tmp/x"));
    }

    @Test
    void lucee_jsonWithTraversalNameIsRejected() throws Exception {
        Path projectDir = tempDir.resolve("project");
        Files.createDirectories(projectDir);
        Files.writeString(projectDir.resolve("lucee.json"), "{ \"name\": \"../x\" }");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
            () -> LuceeServerConfig.loadConfig(projectDir));
        assertTrue(e.getMessage().contains("Invalid server name '../x'"), e.getMessage());
    }

    @Test
    void lucee_jsonWithPlainNameLoads() throws Exception {
        Path projectDir = tempDir.resolve("project2");
        Files.createDirectories(projectDir);
        Files.writeString(projectDir.resolve("lucee.json"), "{ \"name\": \"my site.v2\" }");

        LuceeServerConfig.ServerConfig config = LuceeServerConfig.loadConfig(projectDir);
        assertTrue("my site.v2".equals(config.name));
    }
}
