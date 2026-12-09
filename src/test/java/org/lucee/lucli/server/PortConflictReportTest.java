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

    /**
     * Highest HTTP port whose derived shutdown port (HTTP port + 1000) is still a valid TCP port.
     */
    private static final int MAX_HTTP_PORT = 65535 - 1000;

    /**
     * Returns a free port that is at most {@link #MAX_HTTP_PORT}, so the derived shutdown port
     * stays within the valid port range. The OS can hand out ephemeral ports above that
     * (for example on Windows), which made this test fail with "port out of range".
     */
    private static int freePort() throws Exception {
        for (int attempt = 0; attempt < 50; attempt++) {
            try (ServerSocket s = new ServerSocket(0)) {
                int port = s.getLocalPort();
                if (port <= MAX_HTTP_PORT) {
                    return port;
                }
            }
        }
        throw new IllegalStateException("Could not get a free port <= " + MAX_HTTP_PORT);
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
