package org.lucee.lucli.cli.commands.deps;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import picocli.CommandLine;

class ListCommandTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path tempDir;

    private Path project(String json) throws Exception {
        Files.writeString(tempDir.resolve("lucee.json"), json, StandardCharsets.UTF_8);
        return tempDir;
    }

    private static final String LUCEE_JSON = "{\n"
        + "  \"name\": \"list-test\",\n"
        + "  \"dependencies\": {\n"
        + "    \"short\": \"1.2.3\",\n"
        + "    \"lib\": {\"url\": \"https://github.com/example/lib.git\", \"ref\": \"v1.0.0\", \"subPath\": \"src\", \"installPath\": \"vendor/lib\", \"mapping\": \"/vendorlib\"},\n"
        + "    \"commons\": {\"groupId\": \"org.apache.commons\", \"artifactId\": \"commons-lang3\", \"version\": \"3.14.0\"},\n"
        + "    \"off\": {\"url\": \"https://github.com/example/off.git\", \"enabled\": false}\n"
        + "  },\n"
        + "  \"devDependencies\": {\"testbox\": {\"source\": \"forgebox\", \"version\": \"6.0.0\"}},\n"
        + "  \"environments\": {\"prod\": {\"dependencies\": {\"lib\": {\"ref\": \"v2.0.0\"}}}}\n"
        + "}\n";

    private static String run(Path dir, int expectedExit, String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PrintStream original = System.out;
        try {
            System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
            assertEquals(expectedExit, new CommandLine(new ListCommand(dir)).execute(args));
        } finally {
            System.setOut(original);
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    @Test
    void jsonShowsNormalizedShorthandAndExplicitDependencies() throws Exception {
        JsonNode root = MAPPER.readTree(run(project(LUCEE_JSON), 0, "--json"));

        JsonNode deps = root.path("dependencies");
        assertEquals(4, deps.size());

        JsonNode shorthand = deps.get(0);
        assertEquals("short", shorthand.path("name").asText());
        assertEquals("cfml", shorthand.path("type").asText());
        assertEquals("git", shorthand.path("source").asText());
        assertEquals("1.2.3", shorthand.path("version").asText());
        assertEquals("main", shorthand.path("ref").asText());
        assertEquals("dependencies/short", shorthand.path("installPath").asText());
        assertEquals("/short", shorthand.path("mapping").asText());

        JsonNode lib = deps.get(1);
        assertEquals("v1.0.0", lib.path("ref").asText());
        assertEquals("src", lib.path("subPath").asText());
        assertEquals("vendor/lib", lib.path("installPath").asText());
        assertEquals("/vendorlib", lib.path("mapping").asText());

        JsonNode commons = deps.get(2);
        assertEquals("java", commons.path("type").asText());
        assertEquals("maven", commons.path("source").asText());
        assertEquals("lib/commons-lang3-3.14.0.jar", commons.path("installPath").asText());
        assertFalse(commons.has("ref"), "ref only applies to git sources");
        assertFalse(commons.has("mapping"));

        assertFalse(deps.get(3).path("enabled").asBoolean());

        JsonNode dev = root.path("devDependencies");
        assertEquals(1, dev.size());
        assertEquals("forgebox", dev.get(0).path("source").asText());
    }

    @Test
    void environmentOverridesAreApplied() throws Exception {
        JsonNode root = MAPPER.readTree(run(project(LUCEE_JSON), 0, "--json", "--env", "prod"));
        JsonNode lib = root.path("dependencies").get(1);
        assertEquals("v2.0.0", lib.path("ref").asText());
        assertEquals("https://github.com/example/lib.git", lib.path("url").asText());
    }

    @Test
    void productionLeavesOutDevDependencies() throws Exception {
        JsonNode root = MAPPER.readTree(run(project(LUCEE_JSON), 0, "--json", "--production"));
        assertFalse(root.has("devDependencies"));
    }

    @Test
    void textOutputListsBothSections() throws Exception {
        String out = run(project(LUCEE_JSON), 0);
        assertTrue(out.contains("Dependencies (4):"), out);
        assertTrue(out.contains("Dev dependencies (1):"), out);
        assertTrue(out.contains("off (disabled)"), out);
        assertTrue(out.contains("installPath: dependencies/short"), out);
    }

    @Test
    void missingLuceeJsonFails() {
        run(tempDir, 1);
    }
}
