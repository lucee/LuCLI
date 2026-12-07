package org.lucee.lucli.paths;

import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Formats paths for display.
 */
public final class PathDisplay {

    private PathDisplay() {
    }

    /**
     * Replaces the user's home directory at the start of {@code path} with {@code ~},
     * e.g. {@code /Users/jane/projects/site} becomes {@code ~/projects/site}.
     * Paths outside the home directory are returned unchanged. For display only;
     * never pass the result back to file APIs.
     */
    public static String withTilde(Path path) {
        String home = System.getProperty("user.home");
        return withTilde(path, home == null || home.isEmpty() ? null : Paths.get(home));
    }

    static String withTilde(Path path, Path home) {
        if (path == null) {
            return null;
        }
        if (home == null) {
            return path.toString();
        }
        Path normalizedPath = path.toAbsolutePath().normalize();
        Path normalizedHome = home.toAbsolutePath().normalize();
        if (normalizedHome.getNameCount() == 0 || !normalizedPath.startsWith(normalizedHome)) {
            return path.toString();
        }
        Path relative = normalizedHome.relativize(normalizedPath);
        String rest = relative.toString();
        return rest.isEmpty() ? "~" : "~" + File.separator + rest;
    }
}
