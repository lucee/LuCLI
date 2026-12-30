package org.lucee.lucli.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lucee.lucli.config.LuceeLockFile;

/** The first server start fills in the blank lucee.version of a lucee.json that LuCLI generated. */
class NewConfigLuceeVersionTest {

    private static final String LATEST = "8.0.0.310";

    @TempDir
    Path tempDir;

    private Path project;
    private String previousHome;

    @BeforeEach
    void setUp() throws IOException {
        previousHome = System.getProperty("lucli.home");
        System.setProperty("lucli.home", tempDir.resolve("home").toString());
        // A server directory of another project: a start under this name stops before any download
        Files.createDirectories(tempDir.resolve("home/servers/taken"));
        project = Files.createDirectories(tempDir.resolve("project"));
        LatestLuceeVersion.setResolvedForTests(LATEST);
    }

    @AfterEach
    void tearDown() {
        LatestLuceeVersion.clearForTests();
        if (previousHome == null) {
            System.clearProperty("lucli.home");
        } else {
            System.setProperty("lucli.home", previousHome);
        }
    }

    private String json() throws IOException {
        return Files.readString(project.resolve("lucee.json"));
    }

    private void write(String json) throws IOException {
        Files.writeString(project.resolve("lucee.json"), json);
    }

    private String version() throws IOException {
        return LuceeServerConfig.loadConfig(project).lucee.version;
    }

    private String server(String... args) {
        return new ServerCommandHandler(true, project).executeCommand("server", args);
    }

    /** Runs start or run up to the name conflict, which comes after the version is recorded. */
    private void launch(String command, String... args) {
        String[] all = new String[args.length + 3];
        all[0] = command;
        all[1] = "--name";
        all[2] = "taken";
        System.arraycopy(args, 0, all, 3, args.length);
        String output = server(all);
        assertTrue(output.contains("--force"), output);
    }

    @Test
    void startRecordsTheVersionBeforeTheVariant() throws IOException {
        launch("start");
        assertTrue(json().replaceAll("\\s", "")
                .contains("\"lucee\":{\"version\":\"8.0.0.310\",\"variant\":\"standard\"}"), json());
    }

    @Test
    void foregroundRunRecordsTheVersionBeforeLaunch() throws IOException {
        launch("run");
        assertEquals(LATEST, version());
    }

    @Test
    void recordsWhenAnotherCommandGeneratedTheFile() throws IOException {
        server("run", "--dry-run");
        assertEquals("", version());
        launch("start");
        assertEquals(LATEST, version());
    }

    @Test
    void recordsTheVersionThatWasAskedFor() throws IOException {
        launch("start", "lucee.version=7.0.4.34");
        assertEquals("7.0.4.34", version());

        Files.delete(project.resolve("lucee.json"));
        launch("run", "--version", "7.0.4.34");
        assertEquals("7.0.4.34", version());
    }

    @Test
    void stayingBlankIsMadeUpForByALaterStart() throws IOException {
        LatestLuceeVersion.setResolvedForTests("8.0.0.99", false);
        launch("start");
        assertEquals("", version(), "latest version not confirmed");
        LatestLuceeVersion.setResolvedForTests(LATEST);

        launch("start", "--disable-lucee");
        assertEquals("", version(), "static server");

        launch("start");
        assertEquals(LATEST, version());
    }

    @Test
    void otherFilesAreLeftAlone() throws IOException {
        for (String original : new String[] {
            "{ \"name\": \"x\",   \"port\": 18080 }",
            "{ \"port\": 18080, \"lucee\": { \"variant\": \"light\" } }",
            "{ \"port\": 18080, \"lucee\": { \"version\": \"7.0.4.34\" } }",
            "{ \"port\": 18080, \"lucee\": { \"version\": \"\" }, \"runtime\": { \"type\": \"docker\" } }"
        }) {
            write(original);
            launch("start");
            launch("run");
            assertEquals(original, json());
        }
    }

    @Test
    void onlyTheBlankValueIsReplaced() throws IOException {
        String original = """
            {
              // keep this comment
              "port": "#env:NO_SUCH_PORT:-18080#",
              "environments": { "prod": { "lucee": { "version": "" } } },
              "lucee": { "variant": "light", "version": "%s" }
            }
            """;
        write(original.formatted(""));
        launch("start");
        assertEquals(original.formatted(LATEST), json());
    }

    @Test
    void aVersionFromTheEnvironmentIsNotRecordedForAll() throws IOException {
        String original = "{ \"port\": 18080, \"lucee\": { \"version\": \"\" },"
                + " \"environments\": { \"prod\": { \"lucee\": { \"version\": \"7.0.4.34\" } } } }";
        write(original);
        launch("start", "--env", "prod");
        assertEquals(original, json());
    }

    @Test
    void previewsAndSandboxesCreateNoFile() {
        server("start", "--dry-run");
        assertFalse(Files.exists(project.resolve("lucee.json")), "dry run");
        // An unsupported version stops the sandbox before any download
        String output = server("start", "--sandbox", "--version", "5.4.8.2");
        assertTrue(output.contains("5.4.8.2"), output);
        assertFalse(Files.exists(project.resolve("lucee.json")), "sandbox");
    }

    @Test
    void anotherLockedEnvironmentDoesNotReportDrift() throws IOException {
        write("{ \"port\": 18080, \"lucee\": { \"version\": \"\" }, \"environments\": { \"prod\": { \"port\": 18081 } } }");
        server("lock", "--env", "prod");
        launch("start");
        assertEquals(LATEST, version());
        assertEquals(LuceeLockFile.computeConfigHash(project.resolve("lucee.json")),
                LuceeLockFile.read(project).getServerLock("prod").configHash);

        // A locked environment runs its snapshot, so its own start changes nothing
        write(json().replace(LATEST, ""));
        launch("start", "--env", "prod");
        assertEquals("", version());
    }
}
