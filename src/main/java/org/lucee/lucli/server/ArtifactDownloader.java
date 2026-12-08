package org.lucee.lucli.server;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.net.URLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;

import org.lucee.lucli.ui.ProgressBar;

/**
 * Downloads a Lucee artifact and verifies it against its published checksum.
 *
 * <p>The file is hashed while it streams to disk and written to a temporary {@code .part} file;
 * it only gets its final name once it is complete and (when a checksum is available) verified.
 * A failed or mismatching download never leaves a file behind that looks like a finished one.</p>
 */
public class ArtifactDownloader {

    /** Digest of a downloaded file as written to disk. */
    public static final class Downloaded {
        /** {@code SHA-256}, {@code SHA-512} or {@code SHA-1}. */
        public final String algorithm;
        public final String hex;
        /** True when the digest was checked against a published checksum. */
        public final boolean verified;

        Downloaded(String algorithm, String hex, boolean verified) {
            this.algorithm = algorithm;
            this.hex = hex;
            this.verified = verified;
        }
    }

    private final DownloadSettings settings;
    private final ArtifactChecksums checksums;

    public ArtifactDownloader(DownloadSettings settings) {
        this(settings, new ArtifactChecksums());
    }

    ArtifactDownloader(DownloadSettings settings, ArtifactChecksums checksums) {
        this.settings = settings;
        this.checksums = checksums;
    }

    /**
     * @param variant {@code standard}, {@code light}, {@code zero} for loader jars, {@code null} for other files
     */
    void download(String version, String fileName, String variant, String url, Path destination, boolean showProgress)
            throws IOException {
        HttpRetries.call("download " + fileName, () -> downloadOnce(fileName, url, destination, showProgress, null));
    }

    /**
     * Download any file (for example a Lucee extension) with the same guarantees as
     * Lucee artifacts: written to a {@code .part} file and moved into place only when
     * complete, verified against a published {@code .sha256}/{@code .sha512}/{@code .sha1}
     * sidecar according to {@code downloads.checksum}.
     *
     * @return the digest of the written file (the verified algorithm, or SHA-256 when no
     *         published checksum was available)
     */
    public Downloaded downloadFile(String fileName, String url, Path destination) throws IOException {
        return HttpRetries.call("download " + fileName, () -> downloadOnce(fileName, url, destination, false, "SHA-256"));
    }

    private Downloaded downloadOnce(String fileName, String url, Path destination, boolean showProgress,
            String fallbackAlgorithm) throws IOException {
        Files.createDirectories(destination.getParent());

        DownloadSettings.ChecksumMode mode = settings.getChecksumMode();
        ArtifactChecksums.Expected expected = null;
        if (mode != DownloadSettings.ChecksumMode.OFF) {
            Optional<ArtifactChecksums.Expected> found = checksums.find(url);
            if (found.isPresent()) {
                expected = found.get();
            } else if (mode == DownloadSettings.ChecksumMode.STRICT) {
                throw new IOException("No published checksum found for " + fileName
                        + " and checksum verification is strict (downloads.checksum=strict); not downloading.");
            } else {
                System.err.println("Warning: no published checksum found for " + fileName
                        + "; downloading without verification.");
            }
        }

        String algorithm = expected != null ? expected.algorithm : fallbackAlgorithm;
        Path part = destination.resolveSibling(destination.getFileName() + ".part");
        String actual;
        try {
            actual = copy(url, part, algorithm, showProgress);
            if (expected != null && !expected.hex.equals(actual)) {
                throw new IOException("Checksum mismatch for " + fileName + " (" + expected.algorithm + "): expected "
                        + expected.hex + " from " + expected.source + " but the download has " + actual
                        + ". The file was deleted.");
            }
            Files.move(part, destination, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(part);
        }
        if (expected != null) {
            System.out.println("Verified " + expected.algorithm + " checksum (" + expected.source + ")");
        }
        return algorithm == null ? null : new Downloaded(algorithm, actual, expected != null);
    }

    /** Streams the URL into {@code target}; returns the hex digest, or null when {@code algorithm} is null. */
    private String copy(String urlString, Path target, String algorithm, boolean showProgress) throws IOException {
        MessageDigest digest = newDigest(algorithm);
        URLConnection connection = new URL(urlString).openConnection();
        connection.setConnectTimeout(15_000);
        connection.setReadTimeout(60_000);
        long contentLength = connection.getContentLengthLong();
        ProgressBar progress = showProgress ? new ProgressBar("Downloading", contentLength > 0 ? contentLength : -1L) : null;

        try (InputStream in = connection.getInputStream();
             OutputStream out = Files.newOutputStream(target)) {
            byte[] buffer = new byte[64 * 1024];
            long total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                if (digest != null) {
                    digest.update(buffer, 0, read);
                }
                total += read;
                if (progress != null) {
                    progress.update(total);
                }
            }
            if (contentLength > 0 && total != contentLength) {
                throw new IOException("Incomplete download of " + urlString + ": got " + total + " of " + contentLength + " bytes");
            }
        }
        if (progress != null) {
            progress.complete("Download complete!");
        }
        return digest == null ? null : HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest newDigest(String algorithm) throws IOException {
        if (algorithm == null) {
            return null;
        }
        try {
            return MessageDigest.getInstance(algorithm);
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("Checksum algorithm not available: " + algorithm, e);
        }
    }
}
