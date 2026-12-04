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

/**
 * Finds the published checksum of a Maven artifact <em>before</em> it is downloaded,
 * so the file can be hashed while it streams to disk (no second read).
 *
 * <p>Looks for a {@code .sha256}, {@code .sha512} or {@code .sha1} sidecar next to
 * the artifact URL, in that order.</p>
 */
class ArtifactChecksums {

    private static final Pattern HEX = Pattern.compile("^[0-9a-fA-F]+");

    /** An expected digest and where it came from. */
    static final class Expected {
        final String algorithm;   // "SHA-256", "SHA-512" or "SHA-1"
        final String hex;
        final String source;

        Expected(String algorithm, String hex, String source) {
            this.algorithm = algorithm;
            this.hex = hex.toLowerCase(Locale.ROOT);
            this.source = source;
        }
    }

    private final HttpClient http;

    ArtifactChecksums() {
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /** Look up the sidecar checksum for the file at {@code downloadUrl}. */
    Optional<Expected> find(String downloadUrl) {
        Optional<Expected> sha256 = sidecar(downloadUrl, "SHA-256", 64, ".sha256");
        if (sha256.isPresent()) {
            return sha256;
        }
        Optional<Expected> sha512 = sidecar(downloadUrl, "SHA-512", 128, ".sha512");
        if (sha512.isPresent()) {
            return sha512;
        }
        return sidecar(downloadUrl, "SHA-1", 40, ".sha1");
    }

    private Optional<Expected> sidecar(String fileUrl, String algorithm, int length, String suffix) {
        Optional<String> body = fetchText(fileUrl + suffix);
        if (body.isEmpty()) {
            return Optional.empty();
        }
        return firstHex(body.get(), length)
                .map(hex -> new Expected(algorithm, hex, "Maven sidecar (" + suffix + ")"));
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

    private Optional<String> fetchText(String url) {
        try {
            return Optional.ofNullable(HttpRetries.call("GET " + url, () -> getText(url)));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private String getText(String url) throws IOException {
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
    }
}
