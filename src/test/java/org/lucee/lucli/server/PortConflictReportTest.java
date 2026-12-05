package org.lucee.lucli.server;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.ServerSocket;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The "port conflicts detected" error must always name the conflicting port(s) (#135).
 */
class PortConflictReportTest {

    @TempDir
    Path tempDir;

    private String originalLucliHome;

    @BeforeEach
    void setUp() {
        originalLucliHome = System.getProperty("lucli.home");
        System.setProperty("lucli.home", tempDir.resolve("lucli-home").toString());
    }

    @AfterEach
    void tearDown() {
        if (originalLucliHome == null) {
            System.clearProperty("lucli.home");
        } else {
            System.setProperty("lucli.home", originalLucliHome);
        }
    }

    private static int freePort() throws Exception {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        }
    }

    private static LuceeServerConfig.ServerConfig config(int httpPort) {
        LuceeServerConfig.ServerConfig config = new LuceeServerConfig.ServerConfig();
        config.name = "port-conflict-test";
        config.port = httpPort;
        config.monitoring.enabled = false;
        return config;
    }

    private static String reportFor(LuceeServerConfig.ServerConfig config) throws Exception {
        LuceeServerConfig.PortConflictResult result = LuceeServerConfig.resolvePortConflicts(config, false, null);
        assertTrue(result.hasConflicts, "expected a conflict: " + result.message);
        LuceeServerManager manager = new LuceeServerManager();
        return assertThrows(IllegalStateException.class,
                () -> manager.checkAndReportPortConflicts(config, result)).getMessage();
    }

    @Test
    void explicitShutdownPortInUseIsReported() throws Exception {
        try (ServerSocket taken = new ServerSocket(0)) {
            LuceeServerConfig.ServerConfig config = config(freePort());
            config.shutdownPort = taken.getLocalPort();

            String message = reportFor(config);
            assertTrue(message.contains("Shutdown port " + taken.getLocalPort() + " is already in use"), message);
            assertTrue(message.contains("shutdownPort"), message);
            assertTrue(!message.contains("HTTP port + 1000"), message);
        }
    }

    @Test
    void conflictInsideTheConfigurationIsReported() throws Exception {
        int port = freePort();
        LuceeServerConfig.ServerConfig config = config(port);
        config.monitoring.enabled = true;
        config.monitoring.jmx.port = port;

        String message = reportFor(config);
        assertTrue(message.contains("HTTP port (" + port + ") and JMX port (" + port + ") cannot be the same"), message);
    }
}
