package org.lucee.lucli.server;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.Locale;

/**
 * Retries transient download and metadata failures against Maven repositories.
 * Permanent errors such as HTTP 404 are not retried.
 */
final class HttpRetries {

    static final int MAX_ATTEMPTS = 3;
    static final long BASE_BACKOFF_MS = 200L;

    @FunctionalInterface
    interface IoAction<T> {
        T run() throws IOException;
    }

    private HttpRetries() {
    }

    static <T> T call(String what, IoAction<T> action) throws IOException {
        return call(what, action, MAX_ATTEMPTS, BASE_BACKOFF_MS);
    }

    static <T> T call(String what, IoAction<T> action, int maxAttempts, long baseBackoffMs) throws IOException {
        IOException last = null;
        int attempts = Math.max(1, maxAttempts);
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                return action.run();
            } catch (IOException e) {
                last = e;
                if (attempt == attempts || !isRetryable(e)) {
                    throw e;
                }
                System.err.println("Retrying " + what + " after attempt " + attempt + " failed: " + e.getMessage());
                sleep(baseBackoffMs * attempt);
            }
        }
        throw last;
    }

    static boolean isRetryable(IOException e) {
        if (e instanceof FileNotFoundException) {
            return false;
        }
        String message = e.getMessage() == null ? "" : e.getMessage().toLowerCase(Locale.ROOT);
        if (message.contains("http 401") || message.contains("http 403") || message.contains("http 404")
                || message.contains(" 401 ") || message.contains(" 403 ") || message.contains(" 404 ")) {
            return false;
        }
        if (message.contains("no published checksum") || message.contains("checksum mismatch")) {
            return false;
        }
        return true;
    }

    private static void sleep(long millis) throws IOException {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while waiting to retry a download", e);
        }
    }
}
