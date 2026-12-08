package org.lucee.lucli;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Only the process entry points may end the JVM. Commands throw
 * {@link CommandExitException} instead, so the daemon, the terminal and other
 * in-process callers keep running.
 */
class NoSystemExitTest {

    /** Files with their own {@code main} that may call System.exit. */
    private static final Set<String> ALLOWED = Set.of(
            "src/main/java/org/lucee/lucli/LuCLI.java",
            "src/main/java/org/lucee/lucli/debug/DebugExplorer.java");

    @Test
    void noSystemExitOutsideEntryPoints() throws IOException {
        Path root = Paths.get("src", "main", "java");
        List<String> hits = new ArrayList<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java"))::iterator) {
                String rel = f.toString().replace('\\', '/');
                if (ALLOWED.contains(rel)) {
                    continue;
                }
                List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) {
                    String t = lines.get(i).trim();
                    if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*")) {
                        continue;
                    }
                    if (t.contains("System.exit(") || t.contains("Runtime.getRuntime().exit(")
                            || t.contains("Runtime.getRuntime().halt(")) {
                        hits.add(rel + ":" + (i + 1) + ": " + t);
                    }
                }
            }
        }
        assertTrue(hits.isEmpty(), "Use 'throw new CommandExitException(code)' instead of System.exit:\n"
                + String.join("\n", hits));
    }

    @Test
    void luCliMainIsTheOnlyExitInLuCli() throws IOException {
        String src = Files.readString(Paths.get("src/main/java/org/lucee/lucli/LuCLI.java"), StandardCharsets.UTF_8);
        int count = src.split("System\\.exit\\(exitCode\\)", -1).length - 1;
        int any = src.split("System\\.exit\\(", -1).length - 1;
        assertTrue(count == 1 && any - countInComments(src) == 1,
                "LuCLI.java should call System.exit only once, in main()");
    }

    private static int countInComments(String src) {
        int n = 0;
        for (String line : src.split("\n")) {
            String t = line.trim();
            if ((t.startsWith("*") || t.startsWith("//")) && t.contains("System.exit(")) {
                n++;
            }
        }
        return n;
    }
}
