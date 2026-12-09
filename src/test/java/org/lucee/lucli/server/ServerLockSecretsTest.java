package org.lucee.lucli.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lucee.lucli.config.LuceeLockFile;

/**
 * {@code server lock} must keep secret placeholders in lucee-lock.json and never
 * resolve them into the (usually committed) lock file (#197).
 */
class ServerLockSecretsTest {

    @TempDir
    Path tempDir;

    private String previousLucliHome;

    @BeforeEach
    void isolateHome() {
        previousLucliHome = System.getProperty("lucli.home");
        // Empty LuCLI home: no secret store exists, so any attempt to resolve
        // a placeholder during lock would fail.
        System.setProperty("lucli.home", tempDir.resolve("home").toString());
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
    void lockKeepsSecretPlaceholdersUnresolved() throws Exception {
        Path project = tempDir.resolve("project");
        Files.createDirectories(project);
        Files.writeString(project.resolve("lucee.json"), """
            {
              "name": "lock-secrets",
              "port": 63311,
              "admin": { "password": "#secret:ADMIN_PASS#" },
              "envVars": { "DB_PASSWORD": "#secret:DB_PASS#" },
              "configuration": { "datasources": { "main": { "password": "#secret:DB_PASS#" } } }
            }
            """);

        ServerCommandHandler handler = new ServerCommandHandler(true, project);
        String output = handler.executeCommand("server", new String[] { "lock" });

        assertNotNull(output);
        assertTrue(output.contains("locked"), output);

        String lockJson = Files.readString(project.resolve("lucee-lock.json"));
        assertTrue(lockJson.contains("#secret:DB_PASS#"), lockJson);
        assertTrue(lockJson.contains("#secret:ADMIN_PASS#"), lockJson);

        LuceeLockFile lock = LuceeLockFile.read(project);
        LuceeLockFile.ServerLock serverLock = lock.getServerLock("_default");
        assertNotNull(serverLock);
        assertTrue(serverLock.locked);
        assertEquals("#secret:DB_PASS#", serverLock.effectiveConfig.envVars.get("DB_PASSWORD"));
        assertEquals("#secret:ADMIN_PASS#", serverLock.effectiveConfig.admin.password);
    }
}
