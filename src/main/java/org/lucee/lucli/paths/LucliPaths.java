package org.lucee.lucli.paths;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;

import org.lucee.lucli.LuCLI;

/**
 * Centralized LuCLI path resolution.
 *
 * Resolution order for LuCLI home:
 * 1) JVM system property: -Dlucli.home
 * 2) Environment variable: LUCLI_HOME
 * 3) Default: ~/.lucli
 */
public final class LucliPaths {

    public static final String LUCLI_HOME_SYSTEM_PROPERTY = "lucli.home";
    public static final String LUCLI_HOME_ENV_VAR = "LUCLI_HOME";
    public static final String LUCLI_BACKUPS_DIR_SYSTEM_PROPERTY = "lucli.backups.dir";
    public static final String LUCLI_BACKUPS_DIR_ENV_VAR = "LUCLI_BACKUPS_DIR";

    private LucliPaths() {
    }

    /**
     * Resolve paths using the current process environment.
     */
    public static ResolvedPaths resolve() {
        return resolve(
            System.getProperty(LUCLI_HOME_SYSTEM_PROPERTY),
            System.getenv(LUCLI_HOME_ENV_VAR),
            System.getProperty(LUCLI_BACKUPS_DIR_SYSTEM_PROPERTY),
            System.getenv(LUCLI_BACKUPS_DIR_ENV_VAR),
            System.getProperty("user.home")
        );
    }

    /**
     * Resolve paths from explicit values (primarily useful for tests).
     */
    public static ResolvedPaths resolve(String systemPropertyValue, String envValue, String userHome) {
        return resolve(systemPropertyValue, envValue, null, null, userHome);
    }

    /**
     * Resolve paths from explicit values (primarily useful for tests).
     */
    public static ResolvedPaths resolve(
        String systemPropertyValue,
        String envValue,
        String backupsPropertyValue,
        String backupsEnvValue,
        String userHome
    ) {
        Path resolvedHome;
        String source;
        if (systemPropertyValue != null && !systemPropertyValue.trim().isEmpty()) {
            resolvedHome = Paths.get(systemPropertyValue.trim());
            source = "system-property";
        } else if (envValue != null && !envValue.trim().isEmpty()) {
            resolvedHome = Paths.get(envValue.trim());
            source = "environment";
        } else {
            String resolvedUserHome = userHome;
            if (resolvedUserHome == null || resolvedUserHome.trim().isEmpty()) {
                resolvedUserHome = System.getProperty("user.home");
            }
            String homeDirName = LuCLI.getActiveProfile().homeDirName();
            resolvedHome = Paths.get(resolvedUserHome, homeDirName);
            source = "default";
        }

        Path resolvedBackups;
        if (backupsPropertyValue != null && !backupsPropertyValue.trim().isEmpty()) {
            resolvedBackups = Paths.get(backupsPropertyValue.trim());
        } else if (backupsEnvValue != null && !backupsEnvValue.trim().isEmpty()) {
            resolvedBackups = Paths.get(backupsEnvValue.trim());
        } else {
            Path normalizedHome = resolvedHome.toAbsolutePath().normalize();
            Path homeParent = normalizedHome.getParent();
            if (homeParent == null) {
                resolvedBackups = normalizedHome.resolveSibling(LuCLI.getActiveProfile().backupsDirName());
            } else {
                resolvedBackups = homeParent.resolve(LuCLI.getActiveProfile().backupsDirName());
            }
        }

        return forHome(resolvedHome, source, resolvedBackups);
    }

    /**
     * True when {@code name} can be used as a single directory entry below a LuCLI
     * managed directory (module or server name): not blank, not {@code .} or
     * {@code ..}, and without path separators, a drive prefix or control characters.
     */
    public static boolean isSafeChildName(String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        if (name.equals(".") || name.equals("..")) {
            return false;
        }
        // Windows drive prefix (C:, C:x) would resolve against another root
        if (name.length() >= 2 && name.charAt(1) == ':' && Character.isLetter(name.charAt(0))) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '/' || c == '\\' || c < 0x20 || c == 0x7f) {
                return false;
            }
        }
        return true;
    }

    /**
     * Resolve {@code name} as a direct child of {@code root}.
     *
     * <p>Rejects names that are not a single path segment (see
     * {@link #isSafeChildName(String)}) and verifies that the normalized result is
     * a direct child of the normalized root, so a module or server name can never
     * point outside the directory it belongs to.</p>
     *
     * @param kind label used in the error message, e.g. {@code "module"} or {@code "server"}
     * @throws IllegalArgumentException if the name is invalid
     */
    public static Path childOf(Path root, String name, String kind) {
        String label = (kind == null || kind.isBlank()) ? "" : kind + " ";
        if (!isSafeChildName(name)) {
            throw new IllegalArgumentException("Invalid " + label + "name '" + name
                + "': a name must not be empty, '.', '..' or contain path separators.");
        }
        Path normalizedRoot = root.toAbsolutePath().normalize();
        Path child;
        try {
            child = normalizedRoot.resolve(name).normalize();
        } catch (java.nio.file.InvalidPathException e) {
            throw new IllegalArgumentException("Invalid " + label + "name '" + name + "': " + e.getReason() + ".");
        }
        if (!normalizedRoot.equals(child.getParent())) {
            throw new IllegalArgumentException("Invalid " + label + "name '" + name
                + "': it resolves outside " + normalizedRoot + ".");
        }
        return child;
    }

    /**
     * Build a resolved paths object for a known LuCLI home path.
     */
    public static ResolvedPaths forHome(Path lucliHome, String source) {
        Path normalizedHome = lucliHome.toAbsolutePath().normalize();
        Path parent = normalizedHome.getParent();
        Path defaultBackups = parent == null
            ? normalizedHome.resolveSibling(LuCLI.getActiveProfile().backupsDirName())
            : parent.resolve(LuCLI.getActiveProfile().backupsDirName());
        return forHome(normalizedHome, source, defaultBackups);
    }

    /**
     * Build a resolved paths object for a known LuCLI home path and backups path.
     */
    public static ResolvedPaths forHome(Path lucliHome, String source, Path backupsDir) {
        Path normalizedHome = lucliHome.toAbsolutePath().normalize();
        Path normalizedBackups = backupsDir.toAbsolutePath().normalize();
        String normalizedSource = (source == null || source.isBlank()) ? "unknown" : source;
        return new ResolvedPaths(normalizedHome, normalizedSource, normalizedBackups);
    }

    /**
     * All core LuCLI paths derived from the same home directory.
     */
    public record ResolvedPaths(Path home, String homeSource, Path backupsHome) {

        public Path serversDir() {
            return home.resolve("servers");
        }

        public Path expressDir() {
            return home.resolve("express");
        }

        public Path depsDir() {
            return home.resolve("deps");
        }

        public Path depsGitCacheDir() {
            return depsDir().resolve("git-cache");
        }

        public Path modulesDir() {
            return home.resolve("modules");
        }

        public Path backupsDir() {
            return backupsHome;
        }

        public Path secretsDir() {
            return home.resolve("secrets");
        }

        public Path secretsStoreFile() {
            return secretsDir().resolve("local.json");
        }
        public Path aiDir() {
            return home.resolve("ai");
        }
        public Path aiSettingsFile() {
            return aiDir().resolve("settings.json");
        }

        public Path aiEndpointsFile() {
            // Backward-compatible alias for earlier first-pass naming.
            return aiSettingsFile();
        }

        public Path aiSkillsFile() {
            return aiDir().resolve("skills.json");
        }

        public Path aiSkillPathsFile() {
            return aiDir().resolve("skill-paths.json");
        }

        public Path settingsFile() {
            return home.resolve("settings.json");
        }

        public Map<String, String> asDisplayMap() {
            Map<String, String> values = new LinkedHashMap<>();
            values.put("home", home.toString());
            values.put("homeSource", homeSource);
            values.put("serversDir", serversDir().toString());
            values.put("expressDir", expressDir().toString());
            values.put("depsDir", depsDir().toString());
            values.put("depsGitCacheDir", depsGitCacheDir().toString());
            values.put("modulesDir", modulesDir().toString());
            values.put("backupsDir", backupsDir().toString());
            values.put("secretsDir", secretsDir().toString());
            values.put("secretsStoreFile", secretsStoreFile().toString());
            values.put("aiDir", aiDir().toString());
            values.put("aiSettingsFile", aiSettingsFile().toString());
            values.put("aiEndpointsFile", aiEndpointsFile().toString());
            values.put("aiSkillsFile", aiSkillsFile().toString());
            values.put("aiSkillPathsFile", aiSkillPathsFile().toString());
            values.put("settingsFile", settingsFile().toString());
            return values;
        }
    }
}
