package org.lucee.lucli.ci;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Guards the GitHub Actions workflows: third-party actions are pinned to a
 * full commit SHA (with the version as a comment), and secrets are never
 * expanded inside a {@code run:} script.
 */
class WorkflowHardeningTest {

    private static final Path WORKFLOWS = Paths.get(".github", "workflows");
    private static final Path DEPENDABOT = Paths.get(".github", "dependabot.yml");

    private static final Pattern USES = Pattern.compile("^\\s*(?:-\\s+)?uses:\\s*([^\\s#]+)\\s*(#.*)?$");
    private static final Pattern PINNED = Pattern.compile("^[^@]+@[0-9a-f]{40}$");
    private static final Pattern SECRET_EXPR = Pattern.compile("\\$\\{\\{[^}]*\\bsecrets\\.");
    private static final Pattern RUN = Pattern.compile("^(\\s*)(?:-\\s+)?run:.*$");

    @Test
    void thirdPartyActionsArePinnedToCommitShas() throws IOException {
        List<String> problems = new ArrayList<>();
        for (Path wf : workflows()) {
            List<String> lines = Files.readAllLines(wf, StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                Matcher m = USES.matcher(lines.get(i));
                if (!m.matches()) {
                    continue;
                }
                String ref = m.group(1);
                if (ref.startsWith("./") || ref.startsWith("actions/") || ref.startsWith("github/")) {
                    continue; // local reusable workflows and GitHub-owned actions
                }
                String comment = m.group(2);
                if (!PINNED.matcher(ref).matches() || comment == null || !comment.matches("#\\s*v\\d.*")) {
                    problems.add(wf.getFileName() + ":" + (i + 1) + " " + lines.get(i).trim());
                }
            }
        }
        assertTrue(problems.isEmpty(),
                "Third-party actions must use '<owner>/<action>@<40-char sha> # vX.Y.Z':\n" + String.join("\n", problems));
    }

    @Test
    void secretsAreNotExpandedInsideRunScripts() throws IOException {
        List<String> problems = new ArrayList<>();
        for (Path wf : workflows()) {
            List<String> lines = Files.readAllLines(wf, StandardCharsets.UTF_8);
            int runIndent = -1;
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                int indent = line.length() - line.stripLeading().length();
                if (runIndent >= 0 && !line.isBlank() && indent <= runIndent) {
                    runIndent = -1;
                }
                Matcher run = RUN.matcher(line);
                if (run.matches()) {
                    runIndent = run.group(1).length();
                }
                if (runIndent >= 0 && SECRET_EXPR.matcher(line).find()) {
                    problems.add(wf.getFileName() + ":" + (i + 1) + " " + line.trim());
                }
            }
        }
        assertTrue(problems.isEmpty(),
                "Pass secrets to run: steps via env:, never inline:\n" + String.join("\n", problems));
    }

    @Test
    void dependabotUpdatesActionPins() throws IOException {
        assertTrue(Files.exists(DEPENDABOT), ".github/dependabot.yml should exist");
        String cfg = Files.readString(DEPENDABOT, StandardCharsets.UTF_8);
        assertTrue(cfg.contains("package-ecosystem: github-actions"),
                "dependabot.yml should keep the github-actions pins up to date");
    }

    private static List<Path> workflows() throws IOException {
        try (Stream<Path> s = Files.list(WORKFLOWS)) {
            return s.filter(p -> p.toString().endsWith(".yml") || p.toString().endsWith(".yaml")).sorted().toList();
        }
    }
}
