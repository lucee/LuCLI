package org.lucee.lucli.deps;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lucee.lucli.config.DependencyConfig;

class GitUrlValidatorTest {

    @Test
    void acceptsValidUrls() {
        for (String url : new String[] {
        "https://github.com/lucee/LuCLI.git",
        "http://example.com/repo.git",
        "https://user:token@git.example.com/org/repo.git",
        "ssh://git@github.com/org/repo.git",
        "ssh://git@example.com:2222/org/repo.git",
        "git://example.com/org/repo.git",
        "file:///srv/git/repo.git",
        "git@github.com:org/repo.git",
        "github.com:org/repo.git",
        "git@[::1]:org/repo.git",
        "/srv/git/repo.git",
        "./repo",
        "../repo",
        "~/repo",
        "repo",
        "relative/path/repo.git",
        "C:\\repos\\repo",
        "C:/repos/repo"
        }) {
            assertDoesNotThrow(() -> GitUrlValidator.validateUrl("dep", url), url);
        }
    }

    @Test
    void rejectsInvalidUrls() {
        for (String url : new String[] {
        "--upload-pack=touch /tmp/x",
        "-oProxyCommand=x",
        "-",
        "https://example.com/repo .git",
        "https://example.com/repo\n.git",
        "https://example.com/repo\u0000",
        "ext::sh -c touch% /tmp/x",
        "ftp://example.com/repo.git",
        "https://",
        "https:///repo.git",
        "ssh://-oProxyCommand=x/repo",
        "ssh://git@-host/repo",
        "git@host:",
        "host:"
        }) {
            assertThrows(IllegalArgumentException.class, () -> GitUrlValidator.validateUrl("dep", url), url);
        }
    }

    @Test
    void rejectsEmptyAndNull() {
        assertThrows(IllegalArgumentException.class, () -> GitUrlValidator.validateUrl("dep", ""));
        assertThrows(IllegalArgumentException.class, () -> GitUrlValidator.validateUrl("dep", null));
    }

    @Test
    void errorNamesTheDependency() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> GitUrlValidator.validateUrl("my-lib", "-bad"));
        assertTrue(e.getMessage().contains("my-lib"), e.getMessage());
        assertTrue(e.getMessage().contains("'-'"), e.getMessage());
    }

    @Test
    void refValidation() {
        assertDoesNotThrow(() -> GitUrlValidator.validateRef("dep", null));
        assertDoesNotThrow(() -> GitUrlValidator.validateRef("dep", "main"));
        assertDoesNotThrow(() -> GitUrlValidator.validateRef("dep", "v1.2.0"));
        assertDoesNotThrow(() -> GitUrlValidator.validateRef("dep", "feature/foo"));
        assertThrows(IllegalArgumentException.class, () -> GitUrlValidator.validateRef("dep", "--force"));
        assertThrows(IllegalArgumentException.class, () -> GitUrlValidator.validateRef("dep", "a b"));
    }

    @Test
    void installerRejectsBadUrlBeforeRunningGit(@TempDir Path tempDir) throws Exception {
        Path project = Files.createDirectories(tempDir.resolve("project"));
        DependencyConfig dep = new DependencyConfig("evil");
        dep.setSource("git");
        dep.setUrl("--upload-pack=touch " + tempDir.resolve("pwned"));

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new GitDependencyInstaller(project).install(dep));
        assertTrue(e.getMessage().contains("evil"), e.getMessage());
        assertFalse(Files.exists(tempDir.resolve("pwned")));
    }
}
