package org.lucee.lucli.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

class MavenRepositoryTest {

    private HttpServer server;
    private String base;
    private final Map<String, byte[]> routes = new ConcurrentHashMap<>();

    @BeforeEach
    void start() throws IOException {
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
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void parseVersionsReadsOnlyVersionTags() {
        String xml = """
                <metadata>
                  <latest>9.0.0.1-ALPHA</latest>
                  <release>7.1.2.195</release>
                  <versions>
                    <version>7.1.2.194-RC</version>
                    <version>7.1.2.195</version>
                    <version>8.0.1.10-SNAPSHOT</version>
                  </versions>
                </metadata>
                """;
        assertEquals(List.of("7.1.2.194-RC", "7.1.2.195", "8.0.1.10-SNAPSHOT"), MavenRepository.parseVersions(xml));
    }

    @Test
    void sortVersionsPutsNewestFirstAndFinalsBeforePreReleases() {
        List<String> sorted = MavenRepository.sortVersions(List.of(
                "7.1.2.195-SNAPSHOT",
                "7.1.2.194-RC",
                "8.0.0.1",
                "7.1.2.195",
                "7.1.2.195-RC",
                "6.2.2.91"));

        assertEquals(List.of(
                "8.0.0.1",
                "7.1.2.195",
                "7.1.2.195-RC",
                "7.1.2.195-SNAPSHOT",
                "7.1.2.194-RC",
                "6.2.2.91"), sorted);
    }

    @Test
    void resolveReleaseUsesThePlainArtifactPath() throws Exception {
        MavenRepository repo = new MavenRepository(base + "/maven");
        MavenRepository.Resolved r = repo.resolveLuceeJar("7.1.2.195", "light");

        assertEquals(base + "/maven/org/lucee/lucee/7.1.2.195/lucee-7.1.2.195-light.jar", r.url);
        assertEquals("lucee-7.1.2.195-light.jar", r.fileName);
        assertEquals("7.1.2.195", r.resolvedVersion);
    }

    @Test
    void resolveSnapshotUsesTimestampedMetadataValue() throws Exception {
        routes.put("/maven/org/lucee/lucee/8.0.1.10-SNAPSHOT/maven-metadata.xml", """
                <metadata>
                  <versioning>
                    <snapshot><timestamp>20261203.120000</timestamp><buildNumber>3</buildNumber></snapshot>
                    <snapshotVersions>
                      <snapshotVersion>
                        <extension>jar</extension>
                        <value>8.0.1.10-20261203.120000-3</value>
                      </snapshotVersion>
                      <snapshotVersion>
                        <classifier>light</classifier>
                        <extension>jar</extension>
                        <value>8.0.1.10-20261203.120000-3</value>
                      </snapshotVersion>
                    </snapshotVersions>
                  </versioning>
                </metadata>
                """.getBytes(StandardCharsets.UTF_8));

        MavenRepository repo = new MavenRepository(base + "/maven");
        MavenRepository.Resolved standard = repo.resolveLuceeJar("8.0.1.10-SNAPSHOT", "standard");
        MavenRepository.Resolved light = repo.resolveLuceeJar("8.0.1.10-SNAPSHOT", "light");

        assertEquals("8.0.1.10-20261203.120000-3", standard.resolvedVersion);
        assertEquals(base + "/maven/org/lucee/lucee/8.0.1.10-SNAPSHOT/lucee-8.0.1.10-20261203.120000-3.jar", standard.url);
        assertEquals(base + "/maven/org/lucee/lucee/8.0.1.10-SNAPSHOT/lucee-8.0.1.10-20261203.120000-3-light.jar", light.url);
    }

    @Test
    void resolveSnapshotKeepsTheSnapshotNameWhenMetadataDoesNotTimestamp() throws Exception {
        routes.put("/maven/org/lucee/lucee/8.0.1.145-SNAPSHOT/maven-metadata.xml", """
                <metadata>
                  <versioning>
                    <snapshotVersions>
                      <snapshotVersion>
                        <extension>jar</extension>
                        <value>8.0.1.145-SNAPSHOT</value>
                      </snapshotVersion>
                    </snapshotVersions>
                  </versioning>
                </metadata>
                """.getBytes(StandardCharsets.UTF_8));

        MavenRepository.Resolved r = new MavenRepository(base + "/maven").resolveLuceeJar("8.0.1.145-SNAPSHOT", "standard");
        assertEquals("8.0.1.145-SNAPSHOT", r.resolvedVersion);
        assertTrue(r.url.endsWith("/lucee-8.0.1.145-SNAPSHOT.jar"));
    }

    @Test
    void resolveSnapshotFallsBackWhenMetadataIsMissing() throws Exception {
        MavenRepository.Resolved r = new MavenRepository(base + "/maven").resolveLuceeJar("9.0.0.1-SNAPSHOT", "zero");
        assertEquals("9.0.0.1-SNAPSHOT", r.resolvedVersion);
        assertTrue(r.url.endsWith("/lucee-9.0.0.1-SNAPSHOT-zero.jar"));
    }

    @Test
    void resolveTomcatZipUsesMavenCentralLayout() throws Exception {
        MavenRepository.Resolved r = new MavenRepository(base + "/central").resolveTomcatZip("11.0.29");
        assertEquals(base + "/central/org/apache/tomcat/tomcat/11.0.29/tomcat-11.0.29.zip", r.url);
        assertNull(new MavenRepository(base).fetchText(base + "/missing"));
    }

    @Test
    void latestFinal_skipsQualifiersAndComparesNumerically() {
        List<String> versions = List.of(
                "8.0.0.99",
                "8.0.0.310-RC",
                "8.0.0.310",
                "8.0.0.311-SNAPSHOT",
                "8.0.1.1-BETA",
                "8.0.1.2-ALPHA",
                "7.1.2.195",
                "6.1.8.29"
        );
        // 8.0.0.310 is numerically newer than 8.0.0.99; 6.1.8.29 is below the 6.2 floor;
        // qualified 8.0.1.x versions are not finals.
        assertEquals("8.0.0.310", MavenRepository.latestFinal(versions));
        assertTrue(MavenRepository.isFinalRelease("8.0.0.310"));
        assertTrue(!MavenRepository.isFinalRelease("8.0.0.310-RC"));
        assertTrue(!MavenRepository.isFinalRelease("8.0.1.1-BETA"));
        assertTrue(!MavenRepository.isFinalRelease("8.0.1.2-ALPHA"));
        assertTrue(!MavenRepository.isFinalRelease("8.0.0.311-SNAPSHOT"));
    }

    @Test
    void latestFinal_returnsNullWhenOnlyPrereleases() {
        assertNull(MavenRepository.latestFinal(List.of("8.0.0.310-RC", "7.1.2.195-SNAPSHOT")));
        assertNull(MavenRepository.latestFinal(List.of()));
        assertNull(MavenRepository.latestFinal(null));
    }
}
