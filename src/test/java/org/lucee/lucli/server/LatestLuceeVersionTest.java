package org.lucee.lucli.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LatestLuceeVersionTest {

    @TempDir
    Path tmp;

    @BeforeEach
    @AfterEach
    void reset() {
        LatestLuceeVersion.clearForTests();
    }

    @Test
    void resolve_usesLatestFinalFromMetadata() {
        DownloadSettings settings = new DownloadSettings(
                "https://maven.example.test",
                DownloadSettings.DEFAULT_MAVEN_CENTRAL_URL,
                DownloadSettings.DEFAULT_TOMCAT_VERSION,
                DownloadSettings.ChecksumMode.OFF);
        String xml = """
                <metadata>
                  <versioning>
                    <versions>
                      <version>8.0.0.99</version>
                      <version>8.0.0.310-RC</version>
                      <version>8.0.0.310</version>
                      <version>8.0.0.311-SNAPSHOT</version>
                    </versions>
                  </versioning>
                </metadata>
                """;
        String resolved = LatestLuceeVersion.resolve(settings, tmp, url -> xml);
        assertEquals("8.0.0.310", resolved);
        assertTrue(Files.isRegularFile(LatestLuceeVersion.cacheFile(tmp)));
    }

    @Test
    void resolve_usesMemoryCacheOnSecondCall() {
        DownloadSettings settings = new DownloadSettings(
                "https://maven.example.test",
                DownloadSettings.DEFAULT_MAVEN_CENTRAL_URL,
                DownloadSettings.DEFAULT_TOMCAT_VERSION,
                DownloadSettings.ChecksumMode.OFF);
        int[] fetches = {0};
        LatestLuceeVersion.MetadataFetcher fetcher = url -> {
            fetches[0]++;
            return "<metadata><versioning><versions>"
                    + "<version>8.0.0.310</version>"
                    + "</versions></versioning></metadata>";
        };
        assertEquals("8.0.0.310", LatestLuceeVersion.resolve(settings, tmp, fetcher));
        assertEquals("8.0.0.310", LatestLuceeVersion.resolve(settings, tmp, fetcher));
        assertEquals(1, fetches[0]);
    }

    @Test
    void resolve_fallsBackToCacheWhenFetchFails() throws IOException {
        DownloadSettings settings = new DownloadSettings(
                "https://maven.example.test",
                DownloadSettings.DEFAULT_MAVEN_CENTRAL_URL,
                DownloadSettings.DEFAULT_TOMCAT_VERSION,
                DownloadSettings.ChecksumMode.OFF);
        LatestLuceeVersion.resolve(settings, tmp, url ->
                "<metadata><versioning><versions><version>8.0.0.310</version></versions></versioning></metadata>");
        LatestLuceeVersion.clearForTests();
        String resolved = LatestLuceeVersion.resolve(settings, tmp, url -> {
            throw new IOException("offline");
        });
        assertEquals("8.0.0.310", resolved);
    }

    @Test
    void resolve_fallsBackToNewestInstalledWhenOfflineAndUncached() throws IOException {
        DownloadSettings settings = new DownloadSettings(
                "https://maven.example.test",
                DownloadSettings.DEFAULT_MAVEN_CENTRAL_URL,
                DownloadSettings.DEFAULT_TOMCAT_VERSION,
                DownloadSettings.ChecksumMode.OFF);
        Files.createDirectories(tmp.resolve("express").resolve("8.0.0.99"));
        Files.createDirectories(tmp.resolve("express").resolve("8.0.0.310"));
        Files.createDirectories(tmp.resolve("express").resolve("8.0.1.1-RC"));
        String resolved = LatestLuceeVersion.resolve(settings, tmp, url -> {
            throw new IOException("offline");
        });
        assertEquals("8.0.0.310", resolved);
        assertEquals(List.of("8.0.0.310", "8.0.0.99"), LatestLuceeVersion.installedFinals(tmp));
    }

    @Test
    void resolve_throwsWhenNothingIsAvailable() {
        DownloadSettings settings = new DownloadSettings(
                "https://maven.example.test",
                DownloadSettings.DEFAULT_MAVEN_CENTRAL_URL,
                DownloadSettings.DEFAULT_TOMCAT_VERSION,
                DownloadSettings.ChecksumMode.OFF);
        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                LatestLuceeVersion.resolve(settings, tmp, url -> {
                    throw new IOException("offline");
                }));
        assertTrue(ex.getMessage().contains("latest final Lucee version"));
    }

    @Test
    void resolveLatest_confirmsOnlyVersionsTheRepositoryNamedRecently() throws IOException {
        DownloadSettings settings = new DownloadSettings(
                "https://maven.example.test",
                DownloadSettings.DEFAULT_MAVEN_CENTRAL_URL,
                DownloadSettings.DEFAULT_TOMCAT_VERSION,
                DownloadSettings.ChecksumMode.OFF);
        LatestLuceeVersion.MetadataFetcher offline = url -> {
            throw new IOException("offline");
        };
        assertTrue(LatestLuceeVersion.resolveLatest(settings, tmp, url ->
                "<metadata><versioning><versions><version>8.0.0.310</version></versions></versioning></metadata>")
                .confirmed());

        LatestLuceeVersion.clearForTests();
        assertTrue(LatestLuceeVersion.resolveLatest(settings, tmp, offline).confirmed(), "fresh cache");

        Path cache = LatestLuceeVersion.cacheFile(tmp);
        Files.writeString(cache, Files.readString(cache).replaceAll("(\"cachedAt\"\\s*:\\s*)\\d+", "$11000"));
        LatestLuceeVersion.clearForTests();
        for (String source : List.of("old cache", "old cache, served from memory")) {
            LatestLuceeVersion.Resolved old = LatestLuceeVersion.resolveLatest(settings, tmp, offline);
            assertEquals("8.0.0.310", old.version(), source);
            assertFalse(old.confirmed(), source);
        }

        LatestLuceeVersion.clearForTests();
        Files.delete(cache);
        Files.createDirectories(tmp.resolve("express").resolve("8.0.0.99"));
        assertFalse(LatestLuceeVersion.resolveLatest(settings, tmp, offline).confirmed(), "installed runtime");
    }
}
