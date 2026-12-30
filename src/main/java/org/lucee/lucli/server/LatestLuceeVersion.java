package org.lucee.lucli.server;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Resolves the latest final Lucee version from the configured Maven
 * repository. There is no hardcoded default: an explicit {@code lucee.json}
 * pin or a CLI flag still wins, and this resolver is only used when none was
 * given.
 *
 * <p>Final means no {@code -RC}, {@code -BETA}, {@code -ALPHA} or
 * {@code -SNAPSHOT} qualifier. Versions are compared numerically, not as
 * strings. The result is cached in memory and under
 * {@code ~/.lucli/cache/latest-lucee-version.json} for a short time. If the
 * repository cannot be reached, a still-valid or stale cache for the same
 * source is used, then the newest final version already installed under
 * {@code ~/.lucli/express/}.</p>
 */
final class LatestLuceeVersion {

    static final long CACHE_TTL_MS = 60L * 60L * 1000L;
    static final String CACHE_FILE = "latest-lucee-version.json";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Object LOCK = new Object();

    private static volatile Resolved testOverride;
    private static volatile String memoryVersion;
    private static volatile long memoryAt;
    private static volatile String memorySource;
    private static volatile boolean memoryConfirmed;

    /**
     * A resolved version. {@code confirmed} is true when the repository named it as the
     * latest within {@link #CACHE_TTL_MS}, and false when it comes from an older cache or
     * from the installed runtimes because the repository could not be reached.
     */
    record Resolved(String version, boolean confirmed) {}

    interface MetadataFetcher {
        String fetch(String url) throws IOException;
    }

    private static final class CacheEntry {
        final String version;
        final String source;
        final long cachedAt;

        CacheEntry(String version, String source, long cachedAt) {
            this.version = version;
            this.source = source;
            this.cachedAt = cachedAt;
        }
    }

    static void setResolvedForTests(String version) {
        setResolvedForTests(version, true);
    }

    static void setResolvedForTests(String version, boolean confirmed) {
        testOverride = new Resolved(version, confirmed);
    }

    static void clearForTests() {
        testOverride = null;
        memoryVersion = null;
        memoryAt = 0L;
        memorySource = null;
        memoryConfirmed = false;
    }

    static String resolve() {
        return resolveLatest().version();
    }

    static Resolved resolveLatest() {
        if (testOverride != null) {
            return testOverride;
        }
        return resolveLatest(DownloadSettings.load(), LuceeServerConfig.getLucliHome(), null);
    }

    static String resolve(DownloadSettings settings, Path lucliHome) {
        return resolve(settings, lucliHome, null);
    }

    static String resolve(DownloadSettings settings, Path lucliHome, MetadataFetcher fetcher) {
        return resolveLatest(settings, lucliHome, fetcher).version();
    }

    static Resolved resolveLatest(DownloadSettings settings, Path lucliHome, MetadataFetcher fetcher) {
        if (testOverride != null) {
            return testOverride;
        }
        String source = settings.luceeMetadataUrl();
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            if (memoryVersion != null && source.equals(memorySource) && now - memoryAt < CACHE_TTL_MS) {
                return new Resolved(memoryVersion, memoryConfirmed);
            }

            String fromRepo = fetchLatestFinal(settings, source, fetcher);
            if (fromRepo != null) {
                remember(fromRepo, source, now, true);
                writeCache(lucliHome, fromRepo, source, now);
                return new Resolved(fromRepo, true);
            }

            CacheEntry file = readCache(lucliHome);
            if (file != null && source.equals(file.source) && file.version != null && !file.version.isBlank()) {
                boolean fresh = now - file.cachedAt < CACHE_TTL_MS;
                remember(file.version, file.source, now, fresh);
                return new Resolved(file.version, fresh);
            }

            String installed = newestInstalled(lucliHome);
            if (installed != null) {
                return new Resolved(installed, false);
            }

            throw new IllegalStateException(
                    "Could not determine the latest final Lucee version from " + source
                    + " and no local runtime was found under " + lucliHome.resolve("express")
                    + ". Pin a version with --version or in lucee.json (minimum "
                    + LuceeServerConfig.MIN_SUPPORTED_LUCEE_VERSION + ").");
        }
    }

    static String newestInstalled(Path lucliHome) {
        List<String> installed = installedFinals(lucliHome);
        return installed.isEmpty() ? null : installed.get(0);
    }

    static List<String> installedFinals(Path lucliHome) {
        List<String> found = new ArrayList<>();
        if (lucliHome == null) {
            return found;
        }
        Path express = lucliHome.resolve("express");
        if (!Files.isDirectory(express)) {
            return found;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(express)) {
            for (Path dir : stream) {
                if (!Files.isDirectory(dir)) {
                    continue;
                }
                String name = dir.getFileName().toString();
                if (MavenRepository.isFinalRelease(name)
                        && LuceeServerConfig.isLuceeVersionSupportedForLucli(name)) {
                    found.add(name);
                }
            }
        } catch (IOException e) {
            return found;
        }
        return MavenRepository.sortVersions(found);
    }

    private static String fetchLatestFinal(DownloadSettings settings, String source, MetadataFetcher fetcher) {
        try {
            String xml;
            if (fetcher != null) {
                xml = fetcher.fetch(source);
            } else {
                xml = new MavenRepository(settings.getMavenUrl()).fetchText(source);
            }
            return MavenRepository.latestFinal(MavenRepository.parseVersions(xml));
        } catch (IOException e) {
            return null;
        }
    }

    private static void remember(String version, String source, long at, boolean confirmed) {
        memoryVersion = version;
        memoryConfirmed = confirmed;
        memorySource = source;
        memoryAt = at;
    }

    static Path cacheFile(Path lucliHome) {
        return lucliHome.resolve("cache").resolve(CACHE_FILE);
    }

    private static void writeCache(Path lucliHome, String version, String source, long cachedAt) {
        if (lucliHome == null) {
            return;
        }
        try {
            Path file = cacheFile(lucliHome);
            Files.createDirectories(file.getParent());
            ObjectNode node = MAPPER.createObjectNode();
            node.put("version", version);
            node.put("source", source);
            node.put("cachedAt", cachedAt);
            Files.writeString(file, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(node));
        } catch (IOException e) {
            // Cache is optional; a later run can fetch again.
        }
    }

    private static CacheEntry readCache(Path lucliHome) {
        if (lucliHome == null) {
            return null;
        }
        Path file = cacheFile(lucliHome);
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            JsonNode root = MAPPER.readTree(Files.readString(file));
            JsonNode version = root.get("version");
            JsonNode source = root.get("source");
            JsonNode cachedAt = root.get("cachedAt");
            if (version == null || !version.isTextual()) {
                return null;
            }
            return new CacheEntry(
                    version.asText(),
                    source != null && source.isTextual() ? source.asText() : "",
                    cachedAt != null && cachedAt.isNumber() ? cachedAt.asLong() : 0L);
        } catch (IOException e) {
            return null;
        }
    }
}
