package org.lucee.lucli.deps;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.lucee.lucli.Settings;
import org.lucee.lucli.StringOutput;
import org.lucee.lucli.config.DependencyConfig;

/**
 * Git dependency installer
 * Clones Git repositories and installs them with optional subPath support.
 *
 * Uses a shared cache under ~/.lucli/deps/git-cache so subsequent installs of
 * the same repository can reuse the clone. This behavior is controlled by the
 * usePersistentGitCache setting in ~/.lucli/settings.json (defaults to true).
 */
public class GitDependencyInstaller implements DependencyInstaller {
    
    private final Path projectDir;
    private final Path cacheRoot;
    private final Settings settings;
    /** Upper bound for a single git command (clone/fetch of a large repository included). */
    private Duration gitTimeout = DEFAULT_GIT_TIMEOUT;

    static final Duration DEFAULT_GIT_TIMEOUT = Duration.ofMinutes(30);
    
    public GitDependencyInstaller(Path projectDir) {
        this.projectDir = projectDir;
        this.settings = new Settings();
        
        String lucliHome = System.getProperty("lucli.home");
        if (lucliHome == null) {
            lucliHome = System.getenv("LUCLI_HOME");
        }
        if (lucliHome == null) {
            lucliHome = System.getProperty("user.home") + "/.lucli";
        }
        // Use ~/.lucli/deps/git-cache for git dependency clones
        this.cacheRoot = Paths.get(lucliHome, "deps", "git-cache");
    }
    
    /** For tests: shorten the per-command git timeout. */
    void setGitTimeout(Duration gitTimeout) {
        this.gitTimeout = gitTimeout;
    }

    @Override
    public boolean supports(DependencyConfig dep) {
        return "git".equals(dep.getSource());
    }
    
    @Override
    public LockedDependency install(DependencyConfig dep) throws Exception {
        GitUrlValidator.validateUrl(dep.getName(), dep.getUrl());
        GitUrlValidator.validateRef(dep.getName(), dep.getRef());

        StringOutput.Quick.info("  Installing " + dep.getName() + " from git...");
        
        boolean useCache = settings.usePersistentGitCache();
        String ref = dep.getRef() != null ? dep.getRef() : "main";
        
        if (useCache) {
            // Persistent cache: reuse clones by name+URL hash, always fetching
            Files.createDirectories(cacheRoot);
            String cacheKey = buildCacheKey(dep);
            Path repoDir = cacheRoot.resolve(cacheKey);
            
            try {
                try {
                    ensureRepository(repoDir, dep.getUrl());
                } catch (Exception e) {
                    // Cache corrupted or fetch failed - delete and re-clone once
                    StringOutput.Quick.info("    ⚠️  Cache for " + dep.getName() + " is invalid, recloning...");
                    deleteDirectory(repoDir);
                    cloneRepository(dep.getUrl(), repoDir);
                }
                
                return installFromRepoDir(dep, repoDir, ref);
            } catch (Exception e) {
                // We've already attempted a fresh clone once; surface the error
                throw e;
            }
        } else {
            // Non-persistent behavior: use a throwaway clone and delete it after
            Files.createDirectories(cacheRoot);
            String tempKey = buildCacheKey(dep) + "-" + System.nanoTime();
            Path tempDir = cacheRoot.resolve(tempKey);
            
            try {
                StringOutput.Quick.info("    🔄 Cloning " + dep.getUrl() + "...");
                cloneRepository(dep.getUrl(), tempDir);
                return installFromRepoDir(dep, tempDir, ref);
            } finally {
                if (Files.exists(tempDir)) {
                    deleteDirectory(tempDir);
                }
            }
        }
    }
    
    /**
     * Build a stable cache key from dependency name and URL.
     */
    private String buildCacheKey(DependencyConfig dep) {
        String name = dep.getName() != null ? dep.getName() : "dep";
        String url = dep.getUrl() != null ? dep.getUrl() : "";
        int urlHash = url.hashCode();
        return name + "-" + Integer.toHexString(urlHash);
    }
    
    /**
     * Ensure the repository exists and is up to date:
     * - If repo dir doesn't exist: clone
     * - If it exists and is a git repo: fetch all branches and tags
     * - If it exists but is not a git repo: signal corruption
     */
    private void ensureRepository(Path repoDir, String url) throws Exception {
        if (Files.exists(repoDir.resolve(".git"))) {
            // Caches created by older versions were cloned with --single-branch
            // and only track the default branch; widen the refspec so every
            // branch is fetched.
            runGit(repoDir, "config", "remote.origin.fetch", "+refs/heads/*:refs/remotes/origin/*");
            ProcessResult fetch = runGit(repoDir, "fetch", "--tags", "--force", "--prune", "origin");
            if (fetch.exitCode != 0) {
                throw new RuntimeException("Git fetch failed: " + fetch.output);
            }
        } else if (Files.exists(repoDir)) {
            // Directory exists but is not a git repo - treat as corrupt cache
            throw new RuntimeException("Existing cache directory is not a git repository: " + repoDir);
        } else {
            StringOutput.Quick.info("    🔄 Cloning " + url + "...");
            cloneRepository(url, repoDir);
        }
    }
    
    /**
     * Common installation flow once we have a prepared git working directory.
     */
    private LockedDependency installFromRepoDir(DependencyConfig dep, Path repoDir, String ref) throws Exception {
        // 1. Checkout the specified ref
        StringOutput.Quick.info("    📌 Checking out " + ref + "...");
        checkoutRef(repoDir, ref);
        
        // 2. Get commit hash
        String commitHash = getCommitHash(repoDir);
        StringOutput.Quick.info("    📝 Commit: " + commitHash.substring(0, 8));
        
        // 3. Determine source directory (with subPath if specified)
        Path sourceDir = repoDir;
        if (dep.getSubPath() != null && !dep.getSubPath().trim().isEmpty()) {
            sourceDir = repoDir.resolve(dep.getSubPath());
            if (!Files.exists(sourceDir)) {
                throw new IOException("SubPath '" + dep.getSubPath() + "' not found in repository");
            }
            StringOutput.Quick.info("    📦 Extracting " + dep.getSubPath() + "/...");
        }
        
        // 4. Copy to install path
        Path installPath = projectDir.resolve(dep.getInstallPath());
        StringOutput.Quick.info("    📂 Installing to " + dep.getInstallPath() + "...");
        
        // Remove existing installation if present
        if (Files.exists(installPath)) {
            deleteDirectory(installPath);
        }
        
        // Copy files
        copyDirectory(sourceDir, installPath);
        
        // 5. Calculate checksum
        String checksum = ChecksumCalculator.calculate(installPath);
        
        // 6. Create lock file entry
        LockedDependency locked = new LockedDependency();
        locked.setVersion(ref);
        locked.setResolved(dep.getUrl() + "#" + ref);
        locked.setIntegrity("sha512-" + checksum);
        locked.setSource("git");
        locked.setType(dep.getType());
        locked.setInstallPath(dep.getInstallPath());
        locked.setMapping(dep.getMapping());
        locked.setGitCommit(commitHash);
        if (dep.getSubPath() != null) {
            locked.setSubPath(dep.getSubPath());
        }
        
        StringOutput.Quick.success("    ✓ Installed " + dep.getName());
        return locked;
    }
    
    /**
     * Clone a Git repository
     * All branches are cloned so any branch can be checked out as a ref.
     */
    private void cloneRepository(String url, Path targetDir) throws Exception {
        ProcessResult clone = runGit(null, "clone", "--", url, targetDir.toString());
        if (clone.exitCode != 0) {
            throw new RuntimeException("Git clone failed: " + clone.output);
        }
    }
    
    /**
     * Checkout a specific ref (tag, branch, or commit).
     *
     * <p>The ref is resolved to a commit as a tag first, then as the remote
     * branch {@code origin/<ref>}, then as a commit, and that commit is checked
     * out detached. A local branch is never checked out: it would not move when
     * the remote branch does, so a cached clone would keep installing an old
     * commit.</p>
     */
    private void checkoutRef(Path repoDir, String ref) throws Exception {
        String commit = resolveRef(repoDir, ref);
        if (commit == null) {
            // Tags that are not reachable from any branch are not part of a clone
            runGit(repoDir, "fetch", "--tags", "--force", "origin");
            commit = resolveRef(repoDir, ref);
        }
        if (commit == null) {
            throw new RuntimeException("Git checkout failed for ref '" + ref
                    + "': no tag, branch or commit with that name in the repository");
        }
        ProcessResult checkout = runGit(repoDir, "checkout", "--quiet", "--force", "--detach", commit);
        if (checkout.exitCode != 0) {
            throw new RuntimeException("Git checkout failed for ref '" + ref + "': " + checkout.output);
        }
    }

    /** The commit a ref names (tag, then remote branch, then commit), or null. */
    private String resolveRef(Path repoDir, String ref) throws Exception {
        String[] candidates = {
            "refs/tags/" + ref,
            "refs/remotes/origin/" + ref,
            ref
        };
        for (String candidate : candidates) {
            ProcessResult r = runGit(repoDir, "rev-parse", "--verify", "--quiet",
                    candidate + "^{commit}");
            if (r.exitCode == 0 && !r.output.isBlank()) {
                return r.output.trim();
            }
        }
        return null;
    }
    
    /**
     * Get the current commit hash
     */
    private String getCommitHash(Path repoDir) throws Exception {
        ProcessResult revParse = runGit(repoDir, "rev-parse", "HEAD");
        String output = revParse.output.trim();
        if (revParse.exitCode != 0) {
            throw new RuntimeException("Git rev-parse failed: " + output);
        }
        
        return output;
    }
    
    /** Exit code and combined stdout/stderr of a finished process. */
    static final class ProcessResult {
        final int exitCode;
        final String output;

        ProcessResult(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output;
        }
    }

    private ProcessResult runGit(Path dir, String... args) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(args.length + 1);
        command.add("git");
        command.addAll(Arrays.asList(args));
        return run(command, dir, gitTimeout);
    }

    /**
     * Run a process and wait for it, reading its combined output while it runs.
     * Reading only after {@code waitFor()} deadlocks as soon as the process writes
     * more than the OS pipe buffer (e.g. {@code git fetch --tags} on a repository
     * with thousands of tags). A process that is still running after
     * {@code timeout} is killed and reported as an error.
     */
    static ProcessResult run(List<String> command, Path dir, Duration timeout)
            throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(command);
        if (dir != null) {
            pb.directory(dir.toFile());
        }
        pb.redirectErrorStream(true);
        Process process = pb.start();
        process.getOutputStream().close();

        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            try (InputStream in = process.getInputStream()) {
                in.transferTo(buffer);
            } catch (IOException ignored) {
                // process was killed or closed its output
            }
        }, "lucli-process-output");
        reader.setDaemon(true);
        reader.start();

        if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            process.waitFor(10, TimeUnit.SECONDS);
            reader.join(TimeUnit.SECONDS.toMillis(5));
            throw new IOException("'" + String.join(" ", command) + "' did not finish within "
                    + timeout.toSeconds() + " seconds and was stopped.");
        }
        reader.join();
        return new ProcessResult(process.exitValue(), buffer.toString(StandardCharsets.UTF_8));
    }

    /**
     * Copy directory recursively
     */
    private void copyDirectory(Path source, Path target) throws IOException {
        Files.createDirectories(target);
        
        try (Stream<Path> stream = Files.walk(source)) {
            stream.forEach(sourcePath -> {
                try {
                    Path targetPath = target.resolve(source.relativize(sourcePath));
                    
                    // Skip .git directory
                    if (sourcePath.toString().contains("/.git/") || 
                        sourcePath.toString().endsWith("/.git")) {
                        return;
                    }
                    
                    if (Files.isDirectory(sourcePath)) {
                        Files.createDirectories(targetPath);
                    } else {
                        Files.copy(sourcePath, targetPath, StandardCopyOption.REPLACE_EXISTING);
                    }
                } catch (IOException e) {
                    throw new RuntimeException("Failed to copy " + sourcePath, e);
                }
            });
        }
    }
    
    /**
     * Delete directory recursively
     */
    private void deleteDirectory(Path dir) throws IOException {
        if (Files.exists(dir)) {
            try (Stream<Path> stream = Files.walk(dir)) {
                stream.sorted(Comparator.reverseOrder())
                      .map(Path::toFile)
                      .forEach(File::delete);
            }
        }
    }
}
