package org.lucee.lucli.deps;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.lucee.lucli.config.DependencyConfig;

/**
 * Git subprocesses must not hang when they print more than the pipe buffer,
 * and a git command that never finishes is stopped (#195).
 */
class GitDependencyInstallerProcessTest {

    @TempDir
    Path tempDir;

    private String savedHome;

    @BeforeEach
    void isolateHome() throws IOException {
        savedHome = System.getProperty("lucli.home");
        Path home = tempDir.resolve("lucli-home");
        Files.createDirectories(home);
        System.setProperty("lucli.home", home.toString());
    }

    @AfterEach
    void restoreHome() {
        if (savedHome == null) {
            System.clearProperty("lucli.home");
        } else {
            System.setProperty("lucli.home", savedHome);
        }
    }

    private static String javaBin() {
        return Path.of(System.getProperty("java.home"), "bin", "java").toString();
    }

    private Path javaProgram(String className, String mainBody) throws IOException {
        Path src = tempDir.resolve(className + ".java");
        Files.writeString(src, "public class " + className + " { public static void main(String[] a) throws Exception { "
                + mainBody + " } }", StandardCharsets.UTF_8);
        return src;
    }

    @Test
    @Timeout(value = 120, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void largeOutputDoesNotBlockTheProcess() throws Exception {
        // ~1 MB on stderr, far above any OS pipe buffer
        Path src = javaProgram("Chatty",
                "String line = \"x\".repeat(99); for (int i = 0; i < 10000; i++) System.err.println(line);");
        GitDependencyInstaller.ProcessResult result = GitDependencyInstaller.run(
                List.of(javaBin(), src.toString()), tempDir, Duration.ofSeconds(90));
        assertEquals(0, result.exitCode);
        assertTrue(result.output.length() >= 1_000_000, "output length " + result.output.length());
    }

    @Test
    @Timeout(value = 120, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void processThatNeverFinishesIsStopped() throws Exception {
        Path src = javaProgram("Sleeper", "Thread.sleep(600_000);");
        long start = System.nanoTime();
        IOException e = assertThrows(IOException.class, () -> GitDependencyInstaller.run(
                List.of(javaBin(), src.toString()), tempDir, Duration.ofSeconds(5)));
        assertTrue(e.getMessage().contains("did not finish"), e.getMessage());
        assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start) < 60);
    }

    @Test
    @Timeout(value = 180, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void installOfATagOnARepositoryWithManyTagsCompletes() throws Exception {
        assumeTrue(gitAvailable(), "git not installed");

        Path src = tempDir.resolve("src");
        Files.createDirectories(src);
        git(src, "init", "-q");
        git(src, "checkout", "-q", "-b", "main");
        Files.writeString(src.resolve("a.txt"), "main");
        git(src, "add", "a.txt");
        git(src, "-c", "user.email=t@example.com", "-c", "user.name=t", "commit", "-q", "-m", "main");
        git(src, "checkout", "-q", "-b", "side");
        Files.writeString(src.resolve("a.txt"), "side");
        git(src, "-c", "user.email=t@example.com", "-c", "user.name=t", "commit", "-q", "-am", "side");
        String sideSha = git(src, "rev-parse", "HEAD").trim();
        git(src, "checkout", "-q", "main");

        // 3000 long tag names on a commit that is not reachable from main:
        // "git fetch --tags" prints one line per tag (well above 64 KB)
        StringBuilder packed = new StringBuilder();
        for (int i = 0; i < 3000; i++) {
            packed.append(sideSha).append(" refs/tags/a-rather-long-release-tag-name-for-output-volume-").append(i).append('\n');
        }
        Files.writeString(src.resolve(".git").resolve("packed-refs"), packed.toString(), StandardCharsets.UTF_8);

        Path bare = tempDir.resolve("repo.git");
        git(tempDir, "clone", "-q", "--bare", src.toString(), bare.toString());
        git(bare, "symbolic-ref", "HEAD", "refs/heads/main");

        Path project = tempDir.resolve("project");
        Files.createDirectories(project);
        DependencyConfig dep = new DependencyConfig("tagged");
        dep.setType("cfml");
        dep.setSource("git");
        dep.setUrl(bare.toUri().toString());
        dep.setRef("a-rather-long-release-tag-name-for-output-volume-2999");
        dep.applyDefaults();

        GitDependencyInstaller installer = new GitDependencyInstaller(project);
        installer.install(dep);

        assertEquals("side", Files.readString(project.resolve(dep.getInstallPath()).resolve("a.txt")).trim());
    }

    private static boolean gitAvailable() {
        try {
            return GitDependencyInstaller.run(List.of("git", "--version"), null, Duration.ofSeconds(30)).exitCode == 0;
        } catch (Exception e) {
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
