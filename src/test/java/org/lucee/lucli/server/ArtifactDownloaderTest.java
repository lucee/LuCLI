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
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpServer;

/** Downloads against a local HTTP server that plays the download location, Maven repo and GitHub API. */
class ArtifactDownloaderTest {

    private static final String VERSION = "7.1.2.191";
    private static final String FILE = "lucee-light-" + VERSION + ".jar";
    private static final byte[] CONTENT = "pretend this is a jar".getBytes(StandardCharsets.UTF_8);

    private HttpServer server;
    private String base;
    private final Map<String, byte[]> routes = new ConcurrentHashMap<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();

    @TempDir
    Path tmp;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requests.add(path);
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
        return new DownloadSettings(base, base + "/versions", base + "/maven", mode);
    }

    private ArtifactDownloader downloader(DownloadSettings.ChecksumMode mode) {
        DownloadSettings s = settings(mode);
        return new ArtifactDownloader(s, new ArtifactChecksums(s, base + "/github"));
    }

    private void download(DownloadSettings.ChecksumMode mode, Path target) throws IOException {
        downloader(mode).download(VERSION, FILE, "light", base + "/" + FILE, target, false);
    }

    private String mavenJar() {
        return "/maven/org/lucee/lucee/" + VERSION + "/lucee-" + VERSION + "-light.jar";
    }

    @Test
    void sidecarNextToTheDownloadIsUsedAndVerified() throws Exception {
        routes.put("/" + FILE + ".sha256", text(hex("SHA-256", CONTENT) + "  " + FILE + "\n"));
        Path target = tmp.resolve("jars/" + FILE);

        download(DownloadSettings.ChecksumMode.WARN, target);

        assertArrayEquals(CONTENT, Files.readAllBytes(target));
        assertFalse(Files.exists(tmp.resolve("jars/" + FILE + ".part")));
    }

    @Test
    void mavenSha256IsUsedForLoaderJars() throws Exception {
        routes.put(mavenJar() + ".sha256", text(hex("SHA-256", CONTENT)));
        Path target = tmp.resolve(FILE);

        download(DownloadSettings.ChecksumMode.STRICT, target);

        assertArrayEquals(CONTENT, Files.readAllBytes(target));
    }

    @Test
    void mavenSha1IsUsedWhenThereIsNoSha256() throws Exception {
        routes.put(mavenJar() + ".sha1", text(hex("SHA-1", CONTENT) + "\n"));
        Path target = tmp.resolve(FILE);

        download(DownloadSettings.ChecksumMode.STRICT, target);

        assertArrayEquals(CONTENT, Files.readAllBytes(target));
    }

    @Test
    void githubReleaseDigestIsUsedForAnyAsset() throws Exception {
        String api = "{\"assets\":[{\"name\":\"other.zip\",\"digest\":\"sha256:" + "0".repeat(64) + "\"},"
                + "{\"name\":\"" + FILE + "\",\"digest\":\"sha256:" + hex("SHA-256", CONTENT) + "\"}]}";
        routes.put("/github/repos/lucee/Lucee/releases/tags/" + VERSION, text(api));
        Path target = tmp.resolve(FILE);

        // variant null: not a loader jar, so Maven is not consulted (this is how the Express zip is handled)
        downloader(DownloadSettings.ChecksumMode.STRICT).download(VERSION, FILE, null, base + "/" + FILE, target, false);

        assertArrayEquals(CONTENT, Files.readAllBytes(target));
        assertTrue(requests.stream().noneMatch(r -> r.startsWith("/maven")));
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
        routes.put("/" + FILE + ".sha256", text("f".repeat(64))); // would mismatch
        Path target = tmp.resolve(FILE);

        download(DownloadSettings.ChecksumMode.OFF, target);

        assertArrayEquals(CONTENT, Files.readAllBytes(target));
        assertEquals(List.of("/" + FILE), requests);
    }

    @Test
    void failedDownloadLeavesNoPartialFile() {
        Path target = tmp.resolve("missing.jar");

        assertThrows(IOException.class, () ->
                downloader(DownloadSettings.ChecksumMode.OFF).download(VERSION, "missing.jar", "standard", base + "/missing.jar", target, false));

        assertFalse(Files.exists(target));
        assertFalse(Files.exists(tmp.resolve("missing.jar.part")));
    }

    @Test
    void firstHexAcceptsChecksumFileFormats() {
        String sha256 = "ab".repeat(32);
        assertEquals(Optional.of(sha256), ArtifactChecksums.firstHex(sha256 + "\n", 64));
        assertEquals(Optional.of(sha256), ArtifactChecksums.firstHex(sha256.toUpperCase() + "  lucee.jar", 64));
        assertEquals(Optional.empty(), ArtifactChecksums.firstHex("<html>Not found</html>", 64));
        assertEquals(Optional.empty(), ArtifactChecksums.firstHex(sha256.substring(1), 64));
        assertEquals(Optional.empty(), ArtifactChecksums.firstHex(sha256 + "00", 64));
        assertEquals(Optional.empty(), ArtifactChecksums.firstHex(null, 64));
    }
}
