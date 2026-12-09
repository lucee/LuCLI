package org.lucee.lucli.deps;

import org.lucee.lucli.config.DependencyConfig;
import org.lucee.lucli.server.ArtifactDownloader;
import org.lucee.lucli.server.DownloadSettings;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/**
 * Installer for Lucee extension (.lex) dependencies.
 * 
 * During install phase: Records extension metadata in lock file.
 * During server start: Deploys .lex files to lucee-server/deploy folder.
 * 
 * Handles three scenarios:
 * 1. Extension with only ID/slug - recorded for LUCEE_EXTENSIONS env var
 * 2. Extension with URL - downloaded at install time
 * 3. Extension with path - validated and installed from local file
 * 
 * More information on ways to install extensions with lucee can be found here:
 * https://docs.lucee.org/recipes/extension-installation.html
 */
public class ExtensionDependencyInstaller implements DependencyInstaller {
    
    private final Path projectDir;
    private final Path cacheDir;
    private final boolean materializeExtensionsOnInstall;

    public ExtensionDependencyInstaller(Path projectDir) {
        this(projectDir, true);
    }

    public ExtensionDependencyInstaller(Path projectDir, boolean materializeExtensionsOnInstall) {
        this.projectDir = projectDir != null ? projectDir : Paths.get(".");
        this.materializeExtensionsOnInstall = materializeExtensionsOnInstall;

        String lucliHome = System.getProperty("lucli.home");
        if (lucliHome == null) {
            lucliHome = System.getenv("LUCLI_HOME");
        }
        if (lucliHome == null) {
            lucliHome = System.getProperty("user.home") + "/.lucli";
        }
        this.cacheDir = Paths.get(lucliHome, "extensions-cache");
    }
    
    @Override
    public boolean supports(DependencyConfig dep) {
        return "extension".equals(dep.getType());
    }
    
    @Override
    public LockedDependency install(DependencyConfig dep) throws Exception {
        LockedDependency locked = new LockedDependency();
        locked.setType("extension");
        locked.setVersion(dep.getVersion() != null ? dep.getVersion() : "unknown");
        
        // 1) Path-based extension: validate source and either materialize into
        //    installPath (default) or record source path directly (opt-out).
        if (dep.getPath() != null && !dep.getPath().trim().isEmpty()) {
            String configured = dep.getPath().trim();
            Path configuredPath = Path.of(configured);
            Path resolvedPath = configuredPath.isAbsolute()
                ? configuredPath
                : projectDir.resolve(configuredPath).normalize();

            if (!Files.exists(resolvedPath)) {
                throw new IOException("Extension file not found: " + resolvedPath);
            }
            if (!Files.isRegularFile(resolvedPath)) {
                throw new IOException("Extension path is not a file: " + resolvedPath);
            }

            String sourceAbsPath = resolvedPath.toAbsolutePath().toString();
            locked.setResolved("file:" + sourceAbsPath);

            if (!materializeExtensionsOnInstall) {
                locked.setSource("path:" + sourceAbsPath);
                locked.setInstallPath(sourceAbsPath);
                System.out.println("  " + dep.getName() + " - recorded (extension from path: " + sourceAbsPath + ")");
                return locked;
            }

            Path targetPath = resolveInstallTarget(dep, resolvedPath.getFileName().toString());
            copyFileIfNeeded(resolvedPath, targetPath);

            String installedAbsPath = targetPath.toAbsolutePath().toString();
            locked.setSource("path:" + installedAbsPath);
            locked.setInstallPath(installedAbsPath);
            System.out.println("  " + dep.getName() + " - installed extension from path to " + installedAbsPath);
            return locked;
        }

        // 2) URL-based extension: download either into installPath (default)
        //    or shared cache (opt-out).
        if (dep.getUrl() != null && !dep.getUrl().trim().isEmpty()) {
            String urlString = dep.getUrl().trim();
            locked.setResolved(urlString);

            warnIfInsecure(urlString);
            CachedDownload cached = downloadExtensionToCache(urlString);
            locked.setIntegrity(cached.integrity);

            String absPath;
            if (materializeExtensionsOnInstall) {
                String fallbackFilename = extractFilenameFromUrl(urlString);
                Path targetPath = resolveInstallTarget(dep, fallbackFilename);
                copyIfDifferent(cached.file, targetPath);
                absPath = targetPath.toAbsolutePath().toString();
            } else {
                absPath = cached.file.toAbsolutePath().toString();
            }

            locked.setSource("path:" + absPath);
            locked.setInstallPath(absPath);
            System.out.println("  " + dep.getName() + " - downloaded extension to " + absPath);
            return locked;
        }

        // 3) Provider-based extension via LUCEE_EXTENSIONS. We resolve the
        //    extension ID from either the explicit "id" field or the dependency
        //    name (slug) using DependencyConfig.getId(). If it cannot be
        //    resolved, we warn but do not fail the install.
        String resolvedId = dep.getId();
        String keyForMsg = dep.getRawId() != null && !dep.getRawId().trim().isEmpty()
            ? dep.getRawId()
            : dep.getName();

        locked.setSource("extension-provider");

        if (resolvedId == null || resolvedId.trim().isEmpty()) {
            System.err.println(
                "Warning: Extension '" + keyForMsg + "' was not found in the Lucee extension registry. " +
                "It will NOT be included in LUCEE_EXTENSIONS."
            );
            // Leave ID null so it is ignored when building LUCEE_EXTENSIONS
            return locked;
        }

        locked.setId(resolvedId.trim());
        System.out.println("  " + dep.getName() + " - recorded (extension ID: " + locked.getId() + ")");
        return locked;
    }
    
    /**
     * Deploy extensions to server's lucee-server/deploy folder.
     * Called during server start.
     * 
     * @param extensions List of extension locked dependencies
     * @param serverInstanceDir Path to server instance directory
     */
    public static void deployExtensions(java.util.Collection<LockedDependency> extensions, Path serverInstanceDir) throws Exception {
        if (extensions == null || extensions.isEmpty()) {
            return;
        }
        
        Path deployDir = serverInstanceDir.resolve("lucee-server").resolve("deploy");
        Files.createDirectories(deployDir);
        
        for (LockedDependency ext : extensions) {
            if (!"extension".equals(ext.getType())) {
                continue;
            }
            
            String source = ext.getSource();
            if (source == null || "extension-provider".equals(source)) {
                // ID-only extension, handled via LUCEE_EXTENSIONS env var
                continue;
            }
            
            if (source.startsWith("path:")) {
                deployExtensionFromPath(source.substring(5), deployDir);
            } else {
                // Backwards compatibility: older lock files may still use the
                // raw URL as the source. In that case, download directly to the
                // deploy directory.
                deployExtensionFromUrl(source, deployDir);
            }
        }
    }
    
    /**
     * Download .lex file from URL and deploy it to deploy folder
     */
    private static void deployExtensionFromUrl(String urlString, Path deployDir) throws Exception {
        String filename = extractFilenameFromUrl(urlString);
        Path targetFile = deployDir.resolve(filename);

        // Skip if already exists (downloads are moved into place only when complete)
        if (Files.exists(targetFile)) {
            System.out.println("  Extension already deployed: " + filename);
            return;
        }

        warnIfInsecure(urlString);
        new ArtifactDownloader(DownloadSettings.load()).downloadFile(filename, urlString, targetFile);
        System.out.println("  Downloaded extension: " + filename);
    }
    
    /**
     * Copy .lex file from local path to deploy folder
     */
    private static void deployExtensionFromPath(String pathString, Path deployDir) throws Exception {
        Path sourcePath = Path.of(pathString);
        
        if (!Files.exists(sourcePath)) {
            throw new IOException("Extension file not found: " + pathString);
        }
        
        if (!Files.isRegularFile(sourcePath)) {
            throw new IOException("Extension path is not a file: " + pathString);
        }
        
        // Determine filename
        String filename = sourcePath.getFileName().toString();
        Path targetFile = deployDir.resolve(filename);
        
        // Skip if already exists and is same file
        if (Files.exists(targetFile)) {
            try {
                if (Files.isSameFile(sourcePath, targetFile)) {
                    System.out.println("  Extension already deployed: " + filename);
                    return;
                }
            } catch (IOException e) {
                // Not same file, continue with copy
            }
        }
        
        // Copy file
        Files.copy(sourcePath, targetFile, StandardCopyOption.REPLACE_EXISTING);
        System.out.println("  Copied extension: " + filename);
    }
    
    /**
     * Extract filename from URL, falling back to timestamp-based name
     */
    private static String extractFilenameFromUrl(String urlString) {
        String path = urlString;
        
        // Remove query parameters
        int queryIndex = path.indexOf('?');
        if (queryIndex != -1) {
            path = path.substring(0, queryIndex);
        }
        
        // Get last path segment
        int lastSlash = path.lastIndexOf('/');
        if (lastSlash != -1 && lastSlash < path.length() - 1) {
            String filename = path.substring(lastSlash + 1);
            if (filename.endsWith(".lex")) {
                return filename;
            }
        }
        
        // Fallback to a name derived from the full URL
        return "extension-" + sha256Hex(urlString).substring(0, 16) + ".lex";
    }

    /**
     * Resolve where extension artifacts should be materialized for deps install.
     */
    private Path resolveInstallTarget(DependencyConfig dep, String fallbackFilename) throws IOException {
        String install = dep.getInstallPath();
        if (install == null || install.trim().isEmpty()) {
            install = "extensions/" + fallbackFilename;
        }

        Path configuredInstall = Path.of(install.trim());
        Path targetPath = configuredInstall.isAbsolute()
            ? configuredInstall
            : projectDir.resolve(configuredInstall).normalize();

        boolean looksLikeDirectory = install.endsWith("/") || install.endsWith("\\");
        if (looksLikeDirectory || (Files.exists(targetPath) && Files.isDirectory(targetPath))) {
            targetPath = targetPath.resolve(fallbackFilename);
        }

        Path parent = targetPath.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        return targetPath;
    }

    /**
     * Copy source extension file to target path if needed.
     */
    private void copyFileIfNeeded(Path sourcePath, Path targetPath) throws IOException {
        Path normalizedSource = sourcePath.toAbsolutePath().normalize();
        Path normalizedTarget = targetPath.toAbsolutePath().normalize();

        if (normalizedSource.equals(normalizedTarget)) {
            return;
        }

        Path parent = normalizedTarget.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.copy(normalizedSource, normalizedTarget, StandardCopyOption.REPLACE_EXISTING);
    }

    /** A .lex file in the shared cache and its integrity string for the lock file. */
    static final class CachedDownload {
        final Path file;
        final String integrity;

        CachedDownload(Path file, String integrity) {
            this.file = file;
            this.integrity = integrity;
        }
    }

    /**
     * Download an extension .lex file into the shared cache directory.
     *
     * <p>The cache entry is keyed by a SHA-256 of the full URL
     * ({@code extensions-cache/<sha256(url)>/<filename>}), so two URLs that end in
     * the same file name never share an entry. Files only get their final name once
     * the download is complete and, when a published checksum exists, verified, so
     * an existing cache entry can be reused as-is.</p>
     */
    CachedDownload downloadExtensionToCache(String urlString) throws Exception {
        String filename = extractFilenameFromUrl(urlString);
        Path targetFile = cacheDir.resolve(sha256Hex(urlString)).resolve(filename);

        if (Files.isRegularFile(targetFile)) {
            return new CachedDownload(targetFile, "sha256-" + sha256Hex(targetFile));
        }
        Files.createDirectories(targetFile.getParent());
        ArtifactDownloader.Downloaded downloaded =
            new ArtifactDownloader(DownloadSettings.load()).downloadFile(filename, urlString, targetFile);
        // Always record SHA-256 so the lock entry is stable whether the file was
        // just downloaded (and maybe verified with another algorithm) or reused.
        String sha256 = "SHA-256".equals(downloaded.algorithm) ? downloaded.hex : sha256Hex(targetFile);
        return new CachedDownload(targetFile, "sha256-" + sha256);
    }

    /**
     * Copy {@code source} to {@code target} unless the target already has the same
     * content. The copy goes to a temporary file first and is moved into place.
     */
    private static void copyIfDifferent(Path source, Path target) throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        if (Files.isRegularFile(target)
                && Files.size(target) == Files.size(source)
                && Files.mismatch(source, target) == -1L) {
            return;
        }
        Path part = target.resolveSibling(target.getFileName() + ".part");
        try {
            Files.copy(source, part, StandardCopyOption.REPLACE_EXISTING);
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(part);
        }
    }

    private static void warnIfInsecure(String urlString) {
        if (urlString.toLowerCase(Locale.ROOT).startsWith("http://")) {
            System.err.println("Warning: extension URL uses plain http and can be tampered with in transit: "
                + urlString + " (use https)");
        }
    }

    static String sha256Hex(String value) {
        return HexFormat.of().formatHex(sha256().digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private static String sha256Hex(Path file) throws IOException {
        MessageDigest digest = sha256();
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
