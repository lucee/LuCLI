package org.lucee.lucli.cli.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/** JSON daemon requests are only executed with the session token. */
class DaemonTokenTest {

    @TempDir
    Path tempDir;

    private String savedLucliHome;
    private Path home;

    @BeforeEach
    void setUp() throws IOException {
        savedLucliHome = System.getProperty("lucli.home");
        home = tempDir.resolve(".lucli");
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

    @Test
    void tokenFileIsOwnerOnlyAndRoundTrips() throws IOException {
        Path file = DaemonToken.tokenFile(18765);
        assertTrue(file.startsWith(home), "token file should live under LUCLI_HOME: " + file);

        String token = DaemonToken.create(file);
        assertEquals(64, token.length());
        assertEquals(token, DaemonToken.read(file));
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
            assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.getParent())));
        }

        String next = DaemonToken.create(file);
        assertNotEquals(token, next, "every start gets a new token");
        assertEquals(next, DaemonToken.read(file));
    }

    @Test
    void readReturnsNullWithoutFile() throws IOException {
        assertNull(DaemonToken.read(tempDir.resolve("missing.token")));
    }

    @Test
    void matchesRequiresExactToken() {
        assertTrue(DaemonToken.matches("abc", "abc"));
        assertFalse(DaemonToken.matches("abc", "abd"));
        assertFalse(DaemonToken.matches("abc", "ab"));
        assertFalse(DaemonToken.matches("abc", null));
        assertFalse(DaemonToken.matches(null, null));
    }

    @Test
    void requestWithoutTokenIsRejectedAndNotExecuted() throws Exception {
        DaemonCommand daemon = daemonWithToken("s3cr3t-token");

        DaemonCommand.DaemonResponse r = roundTrip(daemon,
                "{\"id\":\"a\",\"argv\":[\"modules\",\"init\",\"tokentest\"]}");
        assertEquals("a", r.id);
        assertEquals(1, r.exitCode);
        assertTrue(r.output.contains("token"), r.output);
        assertFalse(Files.exists(home.resolve("modules").resolve("tokentest")), "command must not run without the token");
    }

    @Test
    void requestWithWrongTokenIsRejectedAndNotExecuted() throws Exception {
        DaemonCommand daemon = daemonWithToken("s3cr3t-token");

        DaemonCommand.DaemonResponse r = roundTrip(daemon,
                "{\"id\":\"b\",\"token\":\"guess\",\"argv\":[\"modules\",\"init\",\"tokentest\"]}");
        assertEquals(1, r.exitCode);
        assertTrue(r.output.contains("token"), r.output);
        assertFalse(Files.exists(home.resolve("modules").resolve("tokentest")), "command must not run with a wrong token");
    }

    @Test
    void requestWithTokenIsExecuted() throws Exception {
        DaemonCommand daemon = daemonWithToken("s3cr3t-token");

        DaemonCommand.DaemonResponse r = roundTrip(daemon,
                "{\"id\":\"c\",\"token\":\"s3cr3t-token\",\"argv\":[\"modules\",\"list\"]}");
        assertEquals("c", r.id);
        assertEquals(0, r.exitCode, r.output);
    }

    private static DaemonCommand daemonWithToken(String token) {
        DaemonCommand daemon = new DaemonCommand();
        daemon.expectedToken = token;
        return daemon;
    }

    private static DaemonCommand.DaemonResponse roundTrip(DaemonCommand daemon, String requestJson) throws Exception {
        Method handle = DaemonCommand.class.getDeclaredMethod("handleJsonClient", Socket.class);
        handle.setAccessible(true);
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket client = new Socket(InetAddress.getLoopbackAddress(), server.getLocalPort());
             Socket accepted = server.accept()) {
            CompletableFuture<Void> handled = CompletableFuture.runAsync(() -> {
                try {
                    handle.invoke(daemon, accepted);
                } catch (InvocationTargetException e) {
                    // runJsonDaemon ignores "Stream closed" after the response was written
                    Throwable cause = e.getCause();
                    boolean streamClosed = cause instanceof IOException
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
}
