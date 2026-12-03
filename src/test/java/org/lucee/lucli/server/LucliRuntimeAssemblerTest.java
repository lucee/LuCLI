package org.lucee.lucli.server;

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
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpServer;

class LucliRuntimeAssemblerTest {

    private static final String LUCEE = "7.1.2.195";
    private static final String TOMCAT = "11.0.29";
    private static final byte[] JAR = "lucee-loader".getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path tmp;

    private HttpServer server;
    private String base;
    private final Map<String, byte[]> routes = new ConcurrentHashMap<>();
    private byte[] tomcatZip;

    @BeforeEach
    void start() throws Exception {
        tomcatZip = fakeTomcatZip();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] body = routes.get(exchange.getRequestURI().getPath());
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

        String jarPath = "/maven/org/lucee/lucee/" + LUCEE + "/lucee-" + LUCEE + ".jar";
        routes.put(jarPath, JAR);
        routes.put(jarPath + ".sha256", sha256(JAR).getBytes(StandardCharsets.UTF_8));
        String zipPath = "/central/org/apache/tomcat/tomcat/" + TOMCAT + "/tomcat-" + TOMCAT + ".zip";
        routes.put(zipPath, tomcatZip);
        routes.put(zipPath + ".sha256", sha256(tomcatZip).getBytes(StandardCharsets.UTF_8));
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private LucliRuntimeAssembler assembler() {
        DownloadSettings settings = new DownloadSettings(base + "/maven", base + "/central", TOMCAT,
                DownloadSettings.ChecksumMode.STRICT);
        return new LucliRuntimeAssembler(settings, tmp.resolve("express"), tmp.resolve("jars"),
                tmp.resolve("cache"), false);
    }

    @Test
    void assemblesALeanRuntimeFromTomcatAndTheLuceeJar() throws Exception {
        Path home = assembler().ensureRuntime(LUCEE);

        assertTrue(Files.isRegularFile(home.resolve("bin/catalina.sh")));
        assertTrue(Files.isRegularFile(home.resolve("conf/server.xml")));
        assertTrue(Files.isRegularFile(home.resolve("lib/lucee.jar")));
        assertEquals("lucee-loader", Files.readString(home.resolve("lib/lucee.jar")));
        assertEquals(LUCEE, Files.readString(home.resolve(LucliRuntimeAssembler.LUCEE_MARKER)).trim());
        assertEquals(TOMCAT, Files.readString(home.resolve(LucliRuntimeAssembler.TOMCAT_MARKER)).trim());

        assertFalse(Files.exists(home.resolve("webapps/docs")));
        assertFalse(Files.exists(home.resolve("webapps/examples")));
        assertFalse(Files.exists(home.resolve("webapps/manager")));
        assertFalse(Files.exists(home.resolve("webapps/host-manager")));
        assertTrue(Files.isDirectory(home.resolve("webapps/ROOT")));
        assertFalse(Files.exists(home.resolve("webapps/ROOT/index.html")));
        assertFalse(Files.exists(home.resolve("apache-tomcat-" + TOMCAT)));
        assertTrue(home.resolve("bin/catalina.sh").toFile().canExecute()
                || System.getProperty("os.name", "").toLowerCase().contains("win"));
    }

    @Test
    void reusesAMatchingRuntimeAndRebuildsWhenTomcatChanges() throws Exception {
        LucliRuntimeAssembler first = assembler();
        Path home = first.ensureRuntime(LUCEE);
        Files.writeString(home.resolve("lib/marker.txt"), "keep");

        Path again = first.ensureRuntime(LUCEE);
        assertEquals(home, again);
        assertEquals("keep", Files.readString(home.resolve("lib/marker.txt")));

        DownloadSettings otherTomcat = new DownloadSettings(base + "/maven", base + "/central", "11.0.1",
                DownloadSettings.ChecksumMode.OFF);
        // 11.0.1 is not served; rebuild should fail to download. Instead write a new zip route and assembler.
        String zipPath = "/central/org/apache/tomcat/tomcat/11.0.1/tomcat-11.0.1.zip";
        routes.put(zipPath, tomcatZip);
        routes.put(zipPath + ".sha256", sha256(tomcatZip).getBytes(StandardCharsets.UTF_8));
        LucliRuntimeAssembler rebuilt = new LucliRuntimeAssembler(otherTomcat, tmp.resolve("express"),
                tmp.resolve("jars"), tmp.resolve("cache"), false);
        Path next = rebuilt.ensureRuntime(LUCEE);
        assertEquals(home, next);
        assertFalse(Files.exists(home.resolve("lib/marker.txt")));
        assertEquals("11.0.1", Files.readString(home.resolve(LucliRuntimeAssembler.TOMCAT_MARKER)).trim());
        assertTrue(Files.isRegularFile(home.resolve("lib/lucee.jar")));
    }

    @Test
    void rejectsLuceeVersionsBelowTheFloor() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> assembler().ensureRuntime("6.1.8.29"));
        assertTrue(ex.getMessage().contains("6.1.8.29"));
        assertTrue(ex.getMessage().contains("6.2.0.0"));
    }

    @Test
    void lucee62GetsJavaxCompatJarsAndLucee7DoesNot() throws Exception {
        String v62 = "6.2.2.91";
        byte[] jar62 = "lucee-62".getBytes(StandardCharsets.UTF_8);
        String jarPath = "/maven/org/lucee/lucee/" + v62 + "/lucee-" + v62 + ".jar";
        routes.put(jarPath, jar62);
        routes.put(jarPath + ".sha256", sha256(jar62).getBytes(StandardCharsets.UTF_8));
        for (String[] ga : LucliRuntimeAssembler.JAVAX_COMPAT_ARTIFACTS) {
            String path = "/central/" + ga[0].replace('.', '/') + "/" + ga[1] + "/" + ga[2] + "/"
                    + ga[1] + "-" + ga[2] + ".jar";
            byte[] body = ("compat-" + ga[1]).getBytes(StandardCharsets.UTF_8);
            routes.put(path, body);
            routes.put(path + ".sha256", sha256(body).getBytes(StandardCharsets.UTF_8));
        }

        Path home62 = assembler().ensureRuntime(v62);
        assertEquals("lucee-62", Files.readString(home62.resolve("lib/lucee.jar")));
        for (String[] ga : LucliRuntimeAssembler.JAVAX_COMPAT_ARTIFACTS) {
            Path compat = home62.resolve("lib").resolve(ga[1] + "-" + ga[2] + ".jar");
            assertTrue(Files.isRegularFile(compat), "missing " + compat);
        }

        Path home7 = assembler().ensureRuntime(LUCEE);
        assertTrue(Files.isRegularFile(home7.resolve("lib/lucee.jar")));
        for (String[] ga : LucliRuntimeAssembler.JAVAX_COMPAT_ARTIFACTS) {
            assertFalse(Files.exists(home7.resolve("lib").resolve(ga[1] + "-" + ga[2] + ".jar")),
                    "Lucee 7 must not get " + ga[1]);
        }
    }

    @Test
    void ensureLuceeJarCachesUnderTheLocalFileName() throws Exception {
        Path jar = assembler().ensureLuceeJar(LUCEE, "standard");
        assertEquals(tmp.resolve("jars/lucee-" + LUCEE + ".jar"), jar);
        assertEquals("lucee-loader", Files.readString(jar));
        Path again = assembler().ensureLuceeJar(LUCEE, "standard");
        assertEquals(jar, again);
    }

    private static byte[] fakeTomcatZip() throws IOException {
        Path zip = Files.createTempFile("tomcat", ".zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            String root = "apache-tomcat-" + TOMCAT + "/";
            put(out, root + "bin/catalina.sh", "#!/bin/sh\n");
            put(out, root + "bin/startup.sh", "#!/bin/sh\n");
            put(out, root + "conf/server.xml", "<Server/>\n");
            put(out, root + "conf/web.xml", "<web-app/>\n");
            put(out, root + "lib/catalina.jar", "tomcat");
            put(out, root + "webapps/docs/index.html", "docs");
            put(out, root + "webapps/examples/index.html", "examples");
            put(out, root + "webapps/manager/index.html", "manager");
            put(out, root + "webapps/host-manager/index.html", "host");
            put(out, root + "webapps/ROOT/index.html", "hello");
        }
        byte[] bytes = Files.readAllBytes(zip);
        Files.deleteIfExists(zip);
        return bytes;
    }

    private static void put(ZipOutputStream out, String name, String content) throws IOException {
        out.putNextEntry(new ZipEntry(name));
        out.write(content.getBytes(StandardCharsets.UTF_8));
        out.closeEntry();
    }

    private static String sha256(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }
}
