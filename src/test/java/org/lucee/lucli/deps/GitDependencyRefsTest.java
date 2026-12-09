package org.lucee.lucli.deps;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.lucee.lucli.config.DependencyConfig;

/**
 * Git dependencies resolve branches other than the default, follow a branch
 * when it moves upstream (with and without the persistent cache), and install
 * tags and commits that are not on the default branch (#194).
 */
@Timeout(value = 180, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class GitDependencyRefsTest {

    @TempDir
    Path tempDir;

    private String savedHome;
    private Path home;
    private Path src;
    private Path bare;
    private Path project;
    private String url;

    @BeforeEach
    void setUp() throws Exception {
        assumeTrue(gitAvailable(), "git not installed");
        savedHome = System.getProperty("lucli.home");
        home = tempDir.resolve("lucli-home");
        Files.createDirectories(home);
        System.setProperty("lucli.home", home.toString());

        src = tempDir.resolve("src");
        Files.createDirectories(src);
        git(src, "init", "-q");
        git(src, "checkout", "-q", "-b", "main");
        commit("a.txt", "v1", "v1");
        git(src, "checkout", "-q", "-b", "develop");
        commit("a.txt", "dev", "dev");
        git(src, "checkout", "-q", "-b", "side", "main");
        commit("a.txt", "side", "side");
        git(src, "tag", "side-tag");
        git(src, "checkout", "-q", "main");

        bare = tempDir.resolve("repo.git");
        git(tempDir, "clone", "-q", "--bare", "--no-tags", src.toString(), bare.toString());
        git(bare, "symbolic-ref", "HEAD", "refs/heads/main");
        // the tag lives on a branch that is not pushed: only the tag reaches the remote
        git(src, "push", "-q", bare.toString(), "refs/tags/side-tag", "refs/heads/develop");
        git(bare, "update-ref", "-d", "refs/heads/side");

        project = tempDir.resolve("project");
        Files.createDirectories(project);
        url = bare.toUri().toString();
    }

    @AfterEach
    void restoreHome() {
        if (savedHome == null) {
            System.clearProperty("lucli.home");
        } else {
            System.setProperty("lucli.home", savedHome);
        }
    }

    @Test
    void nonDefaultBranchInstalls() throws Exception {
        assertEquals("dev", install("lib", "develop"));
    }

    @Test
    void branchFollowsUpstreamWithPersistentCache() throws Exception {
        assertEquals("v1", install("lib", "main"));
        commit("a.txt", "v2", "v2");
        git(src, "push", "-q", bare.toString(), "main");
        assertEquals("v2", install("lib", "main"));
    }

    @Test
    void branchFollowsUpstreamWithoutPersistentCache() throws Exception {
        Files.writeString(home.resolve("settings.json"), "{ \"usePersistentGitCache\": false }");
        assertEquals("v1", install("lib", "main"));
        commit("a.txt", "v2", "v2");
        git(src, "push", "-q", bare.toString(), "main");
        assertEquals("v2", install("lib", "main"));
    }

    @Test
    void tagNotOnAnyBranchInstalls() throws Exception {
        assertEquals("side", install("lib", "side-tag"));
    }

    @Test
    void commitNotOnDefaultBranchInstalls() throws Exception {
        String devSha = git(src, "rev-parse", "develop").trim();
        assertEquals("dev", install("lib", devSha));
    }

    @Test
    void legacySingleBranchCacheCanInstallOtherBranches() throws Exception {
        // a cache entry as created by earlier versions (git clone --single-branch)
        Path cacheDir = home.resolve("deps").resolve("git-cache")
                .resolve("lib-" + Integer.toHexString(url.hashCode()));
        Files.createDirectories(cacheDir.getParent());
        git(tempDir, "clone", "-q", "--single-branch", url, cacheDir.toString());
        assertEquals("dev", install("lib", "develop"));
    }

    private String install(String name, String ref) throws Exception {
        DependencyConfig dep = new DependencyConfig(name);
        dep.setType("cfml");
        dep.setSource("git");
        dep.setUrl(url);
        dep.setRef(ref);
        dep.applyDefaults();
        new GitDependencyInstaller(project).install(dep);
        return Files.readString(project.resolve(dep.getInstallPath()).resolve("a.txt")).trim();
    }

    private void commit(String file, String content, String message) throws Exception {
        Files.writeString(src.resolve(file), content, StandardCharsets.UTF_8);
        git(src, "add", file);
        git(src, "-c", "user.email=t@example.com", "-c", "user.name=t", "commit", "-q", "-m", message);
    }

    private static boolean gitAvailable() {
        try {
            return GitDependencyInstaller.run(List.of("git", "--version"), null, Duration.ofSeconds(30)).exitCode == 0;
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }

    private static String git(Path dir, String... args) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.addAll(Arrays.asList(args));
        GitDependencyInstaller.ProcessResult r = GitDependencyInstaller.run(cmd, dir, Duration.ofSeconds(60));
        assertEquals(0, r.exitCode, String.join(" ", cmd) + ": " + r.output);
        return r.output;
    }
}
