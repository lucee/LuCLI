package org.lucee.lucli.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpServer;

class ArtifactDownloaderTest {

    private static final String FILE = "lucee-7.1.2.195-light.jar";
    private static final byte[] CONTENT = "pretend this is a jar".getBytes(StandardCharsets.UTF_8);

    private HttpServer server;
    private String base;
    private final Map<String, byte[]> routes = new ConcurrentHashMap<>();
    private final Map<String, Integer> failCounts = new ConcurrentHashMap<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();

    @TempDir
    Path tmp;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requests.add(path);
            Integer remainingFailures = failCounts.get(path);
            if (remainingFailures != null && remainingFailures > 0) {
                failCounts.put(path, remainingFailures - 1);
                exchange.sendResponseHeaders(500, -1);
                exchange.close();
                return;
            }
            byte[] body = routes.get(path);
            if (body == null) {
                exchange.sendResponseHeaders(404, -1);
            } else {
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        routes.put("/" + FILE, CONTENT);
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private static String hex(String algorithm, byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance(algorithm).digest(data));
    }

    private static byte[] text(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private DownloadSettings settings(DownloadSettings.ChecksumMode mode) {
        return new DownloadSettings(base + "/maven", base + "/central", "11.0.29", mode);
    }

    private void download(DownloadSettings.ChecksumMode mode, Path target) throws IOException {
        new ArtifactDownloader(settings(mode)).download("7.1.2.195", FILE, "light", base + "/" + FILE, target, false);
    }

    @Test
    void sha256SidecarIsPreferredAndVerified() throws Exception {
        routes.put("/" + FILE + ".sha256", text(hex("SHA-256", CONTENT) + "  " + FILE + "\n"));
        Path target = tmp.resolve("jars/" + FILE);

        download(DownloadSettings.ChecksumMode.WARN, target);

        assertArrayEquals(CONTENT, Files.readAllBytes(target));
        assertFalse(Files.exists(tmp.resolve("jars/" + FILE + ".part")));
    }

    @Test
    void sha512SidecarIsUsedWhenSha256IsMissing() throws Exception {
        routes.put("/" + FILE + ".sha512", text(hex("SHA-512", CONTENT)));
        Path target = tmp.resolve(FILE);

        download(DownloadSettings.ChecksumMode.STRICT, target);

        assertArrayEquals(CONTENT, Files.readAllBytes(target));
    }

    @Test
    void sha1SidecarIsUsedWhenStrongerHashesAreMissing() throws Exception {
        routes.put("/" + FILE + ".sha1", text(hex("SHA-1", CONTENT) + "\n"));
        Path target = tmp.resolve(FILE);

        download(DownloadSettings.ChecksumMode.STRICT, target);

        assertArrayEquals(CONTENT, Files.readAllBytes(target));
    }

    @Test
    void mismatchFailsClearlyAndLeavesNoFile() throws Exception {
        routes.put("/" + FILE + ".sha256", text("f".repeat(64)));
        Path target = tmp.resolve(FILE);

        IOException e = assertThrows(IOException.class, () -> download(DownloadSettings.ChecksumMode.WARN, target));

        assertTrue(e.getMessage().contains("Checksum mismatch"), e.getMessage());
        assertTrue(e.getMessage().contains(FILE), e.getMessage());
        assertFalse(Files.exists(target));
        assertFalse(Files.exists(tmp.resolve(FILE + ".part")));
    }

    @Test
    void mismatchDoesNotReplaceAnExistingFile() throws Exception {
        routes.put("/" + FILE + ".sha256", text("f".repeat(64)));
        Path target = tmp.resolve(FILE);
        Files.write(target, text("good copy"));

        assertThrows(IOException.class, () -> download(DownloadSettings.ChecksumMode.WARN, target));

        assertEquals("good copy", Files.readString(target));
    }

    @Test
    void missingChecksumWarnsAndContinuesByDefault() throws Exception {
        Path target = tmp.resolve(FILE);

        download(DownloadSettings.ChecksumMode.WARN, target);

        assertArrayEquals(CONTENT, Files.readAllBytes(target));
    }

    @Test
    void missingChecksumFailsInStrictModeBeforeDownloading() {
        Path target = tmp.resolve(FILE);

        IOException e = assertThrows(IOException.class, () -> download(DownloadSettings.ChecksumMode.STRICT, target));

        assertTrue(e.getMessage().contains("No published checksum"), e.getMessage());
        assertFalse(Files.exists(target));
        assertFalse(requests.contains("/" + FILE), "the file itself must not be fetched");
    }

    @Test
    void offModeDoesNotLookUpOrVerifyAnything() throws Exception {
        routes.put("/" + FILE + ".sha256", text("f".repeat(64)));
        Path target = tmp.resolve(FILE);

        download(DownloadSettings.ChecksumMode.OFF, target);

        assertArrayEquals(CONTENT, Files.readAllBytes(target));
        assertEquals(List.of("/" + FILE), requests);
    }

    @Test
    void failedDownloadLeavesNoPartialFile() {
        Path target = tmp.resolve("missing.jar");

        assertThrows(IOException.class, () ->
                new ArtifactDownloader(settings(DownloadSettings.ChecksumMode.OFF))
                        .download("7.1.2.195", "missing.jar", "standard", base + "/missing.jar", target, false));

        assertFalse(Files.exists(target));
        assertFalse(Files.exists(tmp.resolve("missing.jar.part")));
    }

    @Test
    void transientHttp500IsRetriedAndThenSucceeds() throws Exception {
        Path target = tmp.resolve("flaky.jar");
        routes.put("/flaky.jar", CONTENT);
        failCounts.put("/flaky.jar", 2);

        new ArtifactDownloader(settings(DownloadSettings.ChecksumMode.OFF))
                .download("7.1.2.195", "flaky.jar", "standard", base + "/flaky.jar", target, false);

        assertArrayEquals(CONTENT, Files.readAllBytes(target));
        assertEquals(3, requests.stream().filter(path -> path.equals("/flaky.jar")).count());
    }

    @Test
    void missingFileIsNotRetried() {
        Path target = tmp.resolve("missing.jar");

        assertThrows(IOException.class, () ->
                new ArtifactDownloader(settings(DownloadSettings.ChecksumMode.OFF))
                        .download("7.1.2.195", "missing.jar", "standard", base + "/missing.jar", target, false));

        assertEquals(1, requests.stream().filter(path -> path.equals("/missing.jar")).count());
    }

    @Test
    void firstHexAcceptsChecksumFileFormats() {
        String sha256 = "ab".repeat(32);
        assertEquals(Optional.of(sha256), ArtifactChecksums.firstHex(sha256 + "\n", 64));
        assertEquals(Optional.of(sha256), ArtifactChecksums.firstHex(sha256.toUpperCase() + "  lucee.jar", 64));
        assertEquals(Optional.empty(), ArtifactChecksums.firstHex("<html>Not found</html>", 64));
        assertEquals(Optional.empty(), ArtifactChecksums.firstHex(sha256.substring(1), 64));
        assertEquals(Optional.empty(), ArtifactChecksums.firstHex(null, 64));
    }
}
