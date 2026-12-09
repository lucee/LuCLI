package org.lucee.lucli.cli.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lucee.lucli.LuCLI;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * A command that fails with an exit code must not end the daemon's JVM: the
 * client gets the exit code and the output, and the next request is served.
 */
class DaemonCommandExitCodeTest {

    @TempDir
    Path tempDir;

    private String savedLucliHome;

    @BeforeEach
    void setUp() throws Exception {
        savedLucliHome = System.getProperty("lucli.home");
        Path home = tempDir.resolve(".lucli");
        Files.createDirectories(home.resolve("modules"));
        System.setProperty("lucli.home", home.toString());
    }

    @AfterEach
    void tearDown() {
        if (savedLucliHome != null) {
            System.setProperty("lucli.home", savedLucliHome);
        } else {
            System.clearProperty("lucli.home");
        }
    }

    private static final String TOKEN = "exit-code-test-token";
    private static boolean sendToken;

    /**
     * Creates a daemon that accepts {@link #TOKEN} when the daemon requires a
     * request token, so the test does not depend on that feature.
     */
    private static DaemonCommand newDaemon() throws Exception {
        DaemonCommand daemon = new DaemonCommand();
        try {
            java.lang.reflect.Field f = DaemonCommand.class.getDeclaredField("expectedToken");
            f.setAccessible(true);
            f.set(daemon, TOKEN);
            sendToken = true;
        } catch (NoSuchFieldException ignored) {
            // daemon without request tokens
        }
        return daemon;
    }

    private static DaemonCommand.DaemonResponse roundTrip(DaemonCommand daemon, String requestJson) throws Exception {
        if (sendToken) {
            requestJson = requestJson.replaceFirst("^\\{", "{\"token\":\"" + TOKEN + "\",");
        }
        Method handle = DaemonCommand.class.getDeclaredMethod("handleJsonClient", Socket.class);
        handle.setAccessible(true);
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket client = new Socket(InetAddress.getLoopbackAddress(), server.getLocalPort());
             Socket accepted = server.accept()) {
            CompletableFuture<Void> handled = CompletableFuture.runAsync(() -> {
                try {
                    handle.invoke(daemon, accepted);
                } catch (java.lang.reflect.InvocationTargetException e) {
                    // runJsonDaemon ignores "Stream closed" after the response was written
                    Throwable cause = e.getCause();
                    boolean streamClosed = cause instanceof java.io.IOException
                            && String.valueOf(cause.getMessage()).contains("Stream closed");
                    if (!streamClosed) {
                        throw new RuntimeException(cause);
                    }
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            OutputStream out = client.getOutputStream();
            out.write((requestJson + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            BufferedReader reader = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
            String line = reader.readLine();
            handled.get(60, TimeUnit.SECONDS);
            assertNotNull(line, "daemon should answer with a JSON line");
            return new ObjectMapper().readValue(line, DaemonCommand.DaemonResponse.class);
        }
    }

    @Test
    void failingCommandReturnsExitCodeAndDaemonKeepsServing() throws Exception {
        DaemonCommand daemon = newDaemon();

        DaemonCommand.DaemonResponse failed = roundTrip(daemon,
                "{\"id\":\"1\",\"argv\":[\"modules\",\"uninstall\",\"does-not-exist\"]}");
        assertEquals("1", failed.id);
        assertEquals(1, failed.exitCode);
        assertTrue(failed.output.contains("is not installed"), failed.output);

        DaemonCommand.DaemonResponse next = roundTrip(daemon, "{\"id\":\"2\",\"argv\":[\"modules\",\"list\"]}");
        assertEquals("2", next.id);
        assertEquals(0, next.exitCode, next.output);
    }

    @Test
    void executeInProcessMapsCommandExitToReturnCode() throws Exception {
        assertEquals(1, LuCLI.executeInProcess(new String[] { "modules", "uninstall", "does-not-exist" }));
    }
}
