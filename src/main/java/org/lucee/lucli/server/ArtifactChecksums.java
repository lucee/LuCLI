package org.lucee.lucli.server;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Finds the published checksum of a Lucee artifact <em>before</em> it is downloaded, so the file
 * can be hashed while it streams to disk (no second read).
 *
 * <p>Sources, tried in this order:</p>
 * <ol>
 *   <li>a {@code .sha256} / {@code .sha1} file next to the download (only for a custom download
 *       location, so a mirror or internal build can publish its own checksums)</li>
 *   <li>the {@code .sha256} / {@code .sha1} files of the Lucee Maven repository (loader jars only)</li>
 *   <li>the SHA-256 digest GitHub records for each asset of the Lucee release (all artifacts,
 *       including the Express zip, and older versions)</li>
 * </ol>
 */
class ArtifactChecksums {

    static final String DEFAULT_GITHUB_API = "https://api.github.com";
    private static final Pattern HEX = Pattern.compile("^[0-9a-fA-F]+");

    /** An expected digest and where it came from. */
    static final class Expected {
        final String algorithm;   // "SHA-256" or "SHA-1"
        final String hex;         // lower case
        final String source;      // human readable, for messages

        Expected(String algorithm, String hex, String source) {
            this.algorithm = algorithm;
            this.hex = hex.toLowerCase(Locale.ROOT);
            this.source = source;
        }
    }

    private final DownloadSettings settings;
    private final String githubApi;
    private final HttpClient http;

    ArtifactChecksums(DownloadSettings settings) {
        this(settings, DEFAULT_GITHUB_API);
    }

    ArtifactChecksums(DownloadSettings settings, String githubApi) {
        this.settings = settings;
        this.githubApi = githubApi;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /**
     * @param version  the Lucee version
     * @param fileName the file name as published on the download location (e.g. {@code lucee-light-7.1.2.191.jar})
     * @param variant  {@code standard}, {@code light} or {@code zero} for loader jars, or {@code null} for other files (Express zip)
     * @param downloadUrl the URL the file is downloaded from
     */
    Optional<Expected> find(String version, String fileName, String variant, String downloadUrl) {
        if (settings.isCustomDownloadUrl()) {
            Optional<Expected> sidecar = sidecar(downloadUrl, "next to the download");
            if (sidecar.isPresent()) {
                return sidecar;
            }
        }
        if (variant != null) {
            String classifier = "standard".equals(variant) ? "" : "-" + variant;
            String mavenJar = settings.getMavenUrl() + "/org/lucee/lucee/" + version + "/lucee-" + version + classifier + ".jar";
            Optional<Expected> maven = sidecar(mavenJar, "Lucee Maven repository");
            if (maven.isPresent()) {
                return maven;
            }
        }
        return githubDigest(version, fileName);
    }

    private Optional<Expected> sidecar(String fileUrl, String label) {
        Optional<String> sha256 = fetchText(fileUrl + ".sha256");
        if (sha256.isPresent()) {
            Optional<String> hex = firstHex(sha256.get(), 64);
            if (hex.isPresent()) {
                return Optional.of(new Expected("SHA-256", hex.get(), label + " (.sha256)"));
            }
        }
        Optional<String> sha1 = fetchText(fileUrl + ".sha1");
        if (sha1.isPresent()) {
            Optional<String> hex = firstHex(sha1.get(), 40);
            if (hex.isPresent()) {
                return Optional.of(new Expected("SHA-1", hex.get(), label + " (.sha1)"));
            }
        }
        return Optional.empty();
    }

    private Optional<Expected> githubDigest(String version, String fileName) {
        Optional<String> body = fetchText(githubApi + "/repos/lucee/Lucee/releases/tags/" + version);
        if (body.isEmpty()) {
            return Optional.empty();
        }
        try {
            JsonNode assets = new ObjectMapper().readTree(body.get()).path("assets");
            for (JsonNode asset : assets) {
                if (fileName.equals(asset.path("name").asText())) {
                    String digest = asset.path("digest").asText("");
                    if (digest.startsWith("sha256:")) {
                        Optional<String> hex = firstHex(digest.substring("sha256:".length()), 64);
                        if (hex.isPresent()) {
                            return Optional.of(new Expected("SHA-256", hex.get(), "GitHub release " + version));
                        }
                    }
                }
            }
        } catch (IOException e) {
            // Not JSON: treat as "no checksum available".
        }
        return Optional.empty();
    }

    /** The first whitespace-separated token if it is hex of the expected length. */
    static Optional<String> firstHex(String text, int length) {
        if (text == null) {
            return Optional.empty();
        }
        String trimmed = text.trim();
        Matcher m = HEX.matcher(trimmed);
        if (m.find() && m.group().length() == length
                && (trimmed.length() == length || Character.isWhitespace(trimmed.charAt(length)))) {
            return Optional.of(m.group().toLowerCase(Locale.ROOT));
        }
        return Optional.empty();
    }

    /** GET the URL as text; empty on 404, any other error or a network failure. */
    private Optional<String> fetchText(String url) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(20))
                    .header("User-Agent", "LuCLI")
                    .GET()
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            return response.statusCode() == 200 ? Optional.of(response.body()) : Optional.empty();
        } catch (IOException | IllegalArgumentException e) {
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }
}
