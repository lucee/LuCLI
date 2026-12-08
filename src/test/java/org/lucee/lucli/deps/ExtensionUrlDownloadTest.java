package org.lucee.lucli.deps;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lucee.lucli.config.DependencyConfig;

import com.sun.net.httpserver.HttpServer;

/**
 * URL-based extension (.lex) downloads (#199): no partial files, cache keyed by
 * the full URL, published checksums verified.
 */
class ExtensionUrlDownloadTest {

    @TempDir
    Path tempDir;

    private HttpServer server;
    private String base;
    private final Map<String, byte[]> routes = new ConcurrentHashMap<>();
    /** Paths that announce a longer body than they send and then close the connection. */
    private final Map<String, Boolean> truncated = new ConcurrentHashMap<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();

    private Path projectDir;
    private String previousHome;
    private String previousChecksum;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requests.add(path);
            byte[] body = routes.get(path);
            if (body == null) {
                exchange.sendResponseHeaders(404, -1);
            } else if (Boolean.TRUE.equals(truncated.get(path))) {
                exchange.sendResponseHeaders(200, body.length * 2L);
                OutputStream out = exchange.getResponseBody();
                out.write(body);
                out.flush();
            } else {
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();

        projectDir = tempDir.resolve("project");
        Files.createDirectories(projectDir);
        previousHome = System.getProperty("lucli.home");
        System.setProperty("lucli.home", tempDir.resolve("home").toString());
        previousChecksum = System.getProperty("lucli.download.checksum");
        System.setProperty("lucli.download.checksum", "warn");
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
        restore("lucli.home", previousHome);
        restore("lucli.download.checksum", previousChecksum);
    }

    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    private static DependencyConfig dep(String url) {
        DependencyConfig dep = new DependencyConfig();
        dep.setName("my-ext");
        dep.setType("extension");
        dep.setUrl(url);
        return dep;
    }

    private static String sha256(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private long lexFilesUnder(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return 0;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            return walk.filter(p -> {
                String n = p.getFileName().toString();
                return n.endsWith(".lex") || n.endsWith(".part");
            }).count();
        }
    }

    @Test
    void interruptedDownloadLeavesNoFileAndIsRetriedNextRun() throws Exception {
        byte[] content = bytes("complete extension bytes");
        routes.put("/1.0/extension.lex", content);
        truncated.put("/1.0/extension.lex", true);
        String url = base + "/1.0/extension.lex";

        assertThrows(Exception.class, () -> new ExtensionDependencyInstaller(projectDir).install(dep(url)));
        assertEquals(0, lexFilesUnder(projectDir), "no partial .lex in the project");
        assertEquals(0, lexFilesUnder(tempDir.resolve("home")), "no partial .lex in the cache");

        truncated.remove("/1.0/extension.lex");
        LockedDependency locked = new ExtensionDependencyInstaller(projectDir).install(dep(url));

        Path installed = Path.of(locked.getInstallPath());
        assertTrue(Files.isRegularFile(installed));
        assertEquals("complete extension bytes", Files.readString(installed));
        assertEquals("sha256-" + sha256(content), locked.getIntegrity());
    }

    @Test
    void changingTheUrlToAnotherVersionWithTheSameFileNameDownloadsTheNewFile() throws Exception {
        routes.put("/1.0/extension.lex", bytes("version 1.0"));
        routes.put("/2.0/extension.lex", bytes("version 2.0"));

        LockedDependency v1 = new ExtensionDependencyInstaller(projectDir).install(dep(base + "/1.0/extension.lex"));
        assertEquals("version 1.0", Files.readString(Path.of(v1.getInstallPath())));

        LockedDependency v2 = new ExtensionDependencyInstaller(projectDir).install(dep(base + "/2.0/extension.lex"));
        assertEquals(v1.getInstallPath(), v2.getInstallPath(), "same file name, same install path");
        assertEquals("version 2.0", Files.readString(Path.of(v2.getInstallPath())));

        // Cache mode (no materialization) keeps both versions apart as well
        LockedDependency c1 = new ExtensionDependencyInstaller(projectDir, false).install(dep(base + "/1.0/extension.lex"));
        LockedDependency c2 = new ExtensionDependencyInstaller(projectDir, false).install(dep(base + "/2.0/extension.lex"));
        assertFalse(c1.getInstallPath().equals(c2.getInstallPath()));
        assertEquals("version 1.0", Files.readString(Path.of(c1.getInstallPath())));
        assertEquals("version 2.0", Files.readString(Path.of(c2.getInstallPath())));
    }

    @Test
    void sidecarChecksumMismatchFailsTheInstall() throws Exception {
        routes.put("/ext/bad.lex", bytes("tampered"));
        routes.put("/ext/bad.lex.sha256", bytes(sha256(bytes("original")) + "  bad.lex\n"));

        Exception e = assertThrows(Exception.class,
            () -> new ExtensionDependencyInstaller(projectDir).install(dep(base + "/ext/bad.lex")));
        assertTrue(e.getMessage().toLowerCase().contains("checksum mismatch"), e.getMessage());
        assertEquals(0, lexFilesUnder(projectDir));
        assertEquals(0, lexFilesUnder(tempDir.resolve("home")));
    }

    @Test
    void matchingSidecarChecksumIsAcceptedAndCachedDownloadIsReused() throws Exception {
        byte[] content = bytes("good extension");
        routes.put("/ext/good.lex", content);
        routes.put("/ext/good.lex.sha256", bytes(sha256(content)));

        LockedDependency first = new ExtensionDependencyInstaller(projectDir).install(dep(base + "/ext/good.lex"));
        assertEquals("good extension", Files.readString(Path.of(first.getInstallPath())));

        requests.clear();
        LockedDependency second = new ExtensionDependencyInstaller(projectDir).install(dep(base + "/ext/good.lex"));
        assertTrue(requests.isEmpty(), "a complete cached download is reused: " + requests);
        assertEquals(first.getIntegrity(), second.getIntegrity());
    }

    @Test
    void strictModeRefusesDownloadsWithoutPublishedChecksum() throws Exception {
        System.setProperty("lucli.download.checksum", "strict");
        routes.put("/ext/nosum.lex", bytes("unverified"));

        Exception e = assertThrows(Exception.class,
            () -> new ExtensionDependencyInstaller(projectDir).install(dep(base + "/ext/nosum.lex")));
        assertTrue(e.getMessage().contains("No published checksum"), e.getMessage());
        assertEquals(0, lexFilesUnder(projectDir));
    }
}
