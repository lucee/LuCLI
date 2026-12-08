package org.lucee.lucli.cli.commands.deps;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lucee.lucli.StringOutput;

import picocli.CommandLine;

/**
 * {@code deps install} exits non-zero when a dependency fails, after trying
 * the remaining dependencies (#196).
 */
class InstallCommandExitCodeTest {

    @TempDir
    Path tempDir;

    private Path project;
    private String savedHome;

    @BeforeEach
    void setUp() throws Exception {
        savedHome = System.getProperty("lucli.home");
        Path home = tempDir.resolve("lucli-home");
        Files.createDirectories(home);
        System.setProperty("lucli.home", home.toString());
        project = tempDir.resolve("project");
        Files.createDirectories(project.resolve("source"));
        Files.writeString(project.resolve("source").resolve("good.lex"), "extension-bytes");
    }

    @AfterEach
    void restoreHome() {
        if (savedHome == null) {
            System.clearProperty("lucli.home");
        } else {
            System.setProperty("lucli.home", savedHome);
        }
    }

    private String run(int expectedExit) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PrintStream capture = new PrintStream(out, true, StandardCharsets.UTF_8);
        PrintStream originalOut = System.out;
        PrintStream originalErr = System.err;
        StringOutput so = StringOutput.getInstance();
        PrintStream soOut = so.getOutputStream();
        PrintStream soErr = so.getErrorStream();
        try {
            System.setOut(capture);
            System.setErr(capture);
            so.setOutputStream(capture);
            so.setErrorStream(capture);
            int exit = new CommandLine(new InstallCommand(project)).execute();
            assertEquals(expectedExit, exit, out.toString(StandardCharsets.UTF_8));
        } finally {
            System.setOut(originalOut);
            System.setErr(originalErr);
            so.setOutputStream(soOut);
            so.setErrorStream(soErr);
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    @Test
    void failingDependencyMakesTheCommandFailAfterInstallingTheOthers() throws Exception {
        Files.writeString(project.resolve("lucee.json"), """
            {
              "name": "exit-code-test",
              "dependencies": {
                "missing": { "type": "extension", "path": "source/missing.lex" },
                "good":    { "type": "extension", "path": "source/good.lex" }
              }
            }
            """);

        String output = run(1);

        assertTrue(output.contains("1 dependencies failed: missing"), output);
        assertTrue(Files.exists(project.resolve("extensions").resolve("good.lex")), output);
    }

    @Test
    void allDependenciesInstalledExitsZero() throws Exception {
        Files.writeString(project.resolve("lucee.json"), """
            {
              "name": "exit-code-test",
              "dependencies": {
                "good": { "type": "extension", "path": "source/good.lex" }
              }
            }
            """);

        run(0);
    }
}
