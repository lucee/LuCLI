package org.lucee.lucli.server;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resolves Maven artifact URLs, including SNAPSHOT metadata, and reads a
 * version list from {@code maven-metadata.xml}.
 */
final class MavenRepository {

    private static final Pattern VERSION_TAG = Pattern.compile("<version>([^<]+)</version>");
    private static final Pattern SNAPSHOT_VERSION_BLOCK = Pattern.compile(
            "<snapshotVersion>(.*?)</snapshotVersion>", Pattern.DOTALL);
    private static final Pattern EXTENSION = Pattern.compile("<extension>([^<]+)</extension>");
    private static final Pattern CLASSIFIER = Pattern.compile("<classifier>([^<]+)</classifier>");
    private static final Pattern VALUE = Pattern.compile("<value>([^<]+)</value>");
    private static final Pattern TIMESTAMP = Pattern.compile("<timestamp>([^<]+)</timestamp>");
    private static final Pattern BUILD_NUMBER = Pattern.compile("<buildNumber>([^<]+)</buildNumber>");

    /** A concrete downloadable artifact. */
    static final class Resolved {
        final String url;
        final String fileName;
        /** Version token in the file name (timestamped for some SNAPSHOTs). */
        final String resolvedVersion;
        final String requestedVersion;

        Resolved(String url, String fileName, String resolvedVersion, String requestedVersion) {
            this.url = url;
            this.fileName = fileName;
            this.resolvedVersion = resolvedVersion;
            this.requestedVersion = requestedVersion;
        }
    }

    private final String repoUrl;
    private final HttpClient http;

    MavenRepository(String repoUrl) {
        this.repoUrl = DownloadSettings.stripTrailingSlash(repoUrl);
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    String getRepoUrl() {
        return repoUrl;
    }

    String metadataUrl(String groupId, String artifactId) {
        return repoUrl + "/" + groupPath(groupId) + "/" + artifactId + "/maven-metadata.xml";
    }

    String versionMetadataUrl(String groupId, String artifactId, String version) {
        return repoUrl + "/" + groupPath(groupId) + "/" + artifactId + "/" + version + "/maven-metadata.xml";
    }

    /**
     * Resolve a Lucee loader jar. {@code variant} is {@code standard}, {@code light} or {@code zero}.
     * SNAPSHOT versions are resolved through that version's {@code maven-metadata.xml}.
     */
    Resolved resolveLuceeJar(String version, String variant) throws IOException {
        String classifier = "standard".equals(variant) ? null : variant;
        return resolve("org.lucee", "lucee", version, classifier, "jar");
    }

    /** Resolve the official Tomcat distribution zip ({@code org.apache.tomcat:tomcat}). */
    Resolved resolveTomcatZip(String tomcatVersion) throws IOException {
        return resolve("org.apache.tomcat", "tomcat", tomcatVersion, null, "zip");
    }

    Resolved resolve(String groupId, String artifactId, String version, String classifier, String extension)
            throws IOException {
        String resolvedVersion = version;
        if (isSnapshot(version)) {
            resolvedVersion = resolveSnapshotVersion(groupId, artifactId, version, classifier, extension);
        }
        String fileName = artifactFileName(artifactId, resolvedVersion, classifier, extension);
        String url = repoUrl + "/" + groupPath(groupId) + "/" + artifactId + "/" + version + "/" + fileName;
        return new Resolved(url, fileName, resolvedVersion, version);
    }

    /**
     * Read {@code maven-metadata.xml} for a SNAPSHOT and return the version token to use in the
     * file name (a timestamped value when the repository publishes one, otherwise the
     * {@code -SNAPSHOT} version itself).
     */
    String resolveSnapshotVersion(String groupId, String artifactId, String version,
                                  String classifier, String extension) throws IOException {
        String xml = fetchText(versionMetadataUrl(groupId, artifactId, version));
        if (xml == null) {
            return version;
        }
        String fromBlock = snapshotValue(xml, classifier, extension);
        if (fromBlock != null) {
            return fromBlock;
        }
        String timestamped = timestampedSnapshot(xml, version);
        return timestamped != null ? timestamped : version;
    }

    /** Parse every {@code <version>} from a artifact-level {@code maven-metadata.xml}. */
    static List<String> parseVersions(String metadataXml) {
        List<String> versions = new ArrayList<>();
        if (metadataXml == null) {
            return versions;
        }
        Matcher m = VERSION_TAG.matcher(metadataXml);
        while (m.find()) {
            versions.add(m.group(1).trim());
        }
        return versions;
    }

    /**
     * Newest first: numeric version descending, then finals before RC, BETA, ALPHA and SNAPSHOT
     * of the same number, so the existing distinctions stay visible in the list.
     */
    static List<String> sortVersions(List<String> versions) {
        List<String> sorted = new ArrayList<>(versions);
        sorted.sort(VERSION_ORDER);
        return sorted;
    }

    static final Comparator<String> VERSION_ORDER = (a, b) -> {
        int[] pa = LuceeServerConfig.parseLuceeVersionParts(a);
        int[] pb = LuceeServerConfig.parseLuceeVersionParts(b);
        for (int i = 0; i < 4; i++) {
            if (pa[i] != pb[i]) {
                return Integer.compare(pb[i], pa[i]);
            }
        }
        int qa = qualifierRank(a);
        int qb = qualifierRank(b);
        if (qa != qb) {
            return Integer.compare(qa, qb);
        }
        return b.compareTo(a);
    };

    private static int qualifierRank(String version) {
        String v = version.toUpperCase(Locale.ROOT);
        if (v.contains("-SNAPSHOT")) {
            return 4;
        }
        if (v.contains("-ALPHA")) {
            return 3;
        }
        if (v.contains("-BETA")) {
            return 2;
        }
        if (v.contains("-RC")) {
            return 1;
        }
        return 0;
    }

    static boolean isSnapshot(String version) {
        return version != null && version.toUpperCase(Locale.ROOT).endsWith("-SNAPSHOT");
    }

    /**
     * A final release has no {@code -RC}, {@code -BETA}, {@code -ALPHA} or
     * {@code -SNAPSHOT} qualifier.
     */
    static boolean isFinalRelease(String version) {
        if (version == null || version.isBlank()) {
            return false;
        }
        String v = version.toUpperCase(Locale.ROOT);
        return !v.contains("-SNAPSHOT") && !v.contains("-RC")
                && !v.contains("-BETA") && !v.contains("-ALPHA");
    }

    /**
     * The newest final Lucee version that meets the LuCLI minimum, compared
     * numerically (not as strings). {@code null} when the list has none.
     */
    static String latestFinal(List<String> versions) {
        if (versions == null || versions.isEmpty()) {
            return null;
        }
        for (String version : sortVersions(versions)) {
            if (version == null || version.isBlank()) {
                continue;
            }
            String trimmed = version.trim();
            if (isFinalRelease(trimmed) && LuceeServerConfig.isLuceeVersionSupportedForLucli(trimmed)) {
                return trimmed;
            }
        }
        return null;
    }

    static String groupPath(String groupId) {
        return groupId.replace('.', '/');
    }

    static String artifactFileName(String artifactId, String resolvedVersion, String classifier, String extension) {
        StringBuilder name = new StringBuilder(artifactId).append('-').append(resolvedVersion);
        if (classifier != null && !classifier.isBlank()) {
            name.append('-').append(classifier);
        }
        return name.append('.').append(extension).toString();
    }

    private static String snapshotValue(String xml, String classifier, String extension) {
        Matcher block = SNAPSHOT_VERSION_BLOCK.matcher(xml);
        while (block.find()) {
            String body = block.group(1);
            String ext = first(EXTENSION, body);
            if (ext == null || !ext.equals(extension)) {
                continue;
            }
            String cl = first(CLASSIFIER, body);
            boolean classifierMatch = (classifier == null || classifier.isBlank())
                    ? cl == null
                    : classifier.equals(cl);
            if (classifierMatch) {
                return first(VALUE, body);
            }
        }
        return null;
    }

    private static String timestampedSnapshot(String xml, String snapshotVersion) {
        String timestamp = first(TIMESTAMP, xml);
        String build = first(BUILD_NUMBER, xml);
        if (timestamp == null || build == null) {
            return null;
        }
        String base = snapshotVersion.substring(0, snapshotVersion.length() - "-SNAPSHOT".length());
        return base + "-" + timestamp + "-" + build;
    }

    private static String first(Pattern pattern, String text) {
        Matcher m = pattern.matcher(text);
        return m.find() ? m.group(1).trim() : null;
    }

    /** GET the URL as text; {@code null} on a non-retryable non-200. Network and 5xx failures are retried. */
    String fetchText(String url) throws IOException {
        return HttpRetries.call("GET " + url, () -> {
            try {
                HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(20))
                        .header("User-Agent", "LuCLI")
                        .GET()
                        .build();
                HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
                int code = response.statusCode();
                if (code == 200) {
                    return response.body();
                }
                if (code >= 500 || code == 429) {
                    throw new IOException("HTTP " + code + " for " + url);
                }
                return null;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while fetching " + url, e);
            } catch (IllegalArgumentException e) {
                throw new IOException("Invalid URL " + url, e);
            }
        });
    }
}
