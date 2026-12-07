package org.lucee.lucli.cli.commands.deps;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import org.lucee.lucli.LuCLI;
import org.lucee.lucli.StringOutput;
import org.lucee.lucli.config.DependencyConfig;
import org.lucee.lucli.config.LuceeJsonConfig;

import com.fasterxml.jackson.databind.ObjectMapper;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * Lists the dependencies from lucee.json the way LuCLI interprets them:
 * shorthand entries expanded, defaults and inferred values filled in, and the
 * selected environment applied.
 */
@Command(
    name = "list",
    aliases = {"ls"},
    description = "List dependencies from lucee.json as LuCLI understands them (defaults and inferred values applied)"
)
public class ListCommand implements Callable<Integer> {

    @Option(names = {"--env"}, description = "Environment whose overrides to apply")
    private String environment;

    @Option(names = {"--production"}, description = "List only production dependencies")
    private boolean production;

    @Option(names = {"--json"}, description = "Print as JSON")
    private boolean json;

    private final Path projectDir;

    public ListCommand() {
        this(Paths.get("."));
    }

    ListCommand(Path projectDir) {
        this.projectDir = projectDir != null ? projectDir : Paths.get(".");
    }

    @Override
    public Integer call() {
        LuceeJsonConfig config;
        try {
            config = LuceeJsonConfig.load(projectDir);
            if (environment != null && !environment.trim().isEmpty()) {
                config.applyEnvironment(environment.trim());
            }
        } catch (Exception e) {
            StringOutput.Quick.error("❌ Error reading lucee.json from " + projectDir + ": " + e.getMessage());
            if (LuCLI.verbose || LuCLI.debug) {
                e.printStackTrace();
            }
            return 1;
        }

        List<Map<String, Object>> deps = describeAll(config.parseDependencies());
        List<Map<String, Object>> devDeps = production ? null : describeAll(config.parseDevDependencies());

        if (json) {
            Map<String, Object> root = new LinkedHashMap<>();
            root.put("dependencies", deps);
            if (devDeps != null) {
                root.put("devDependencies", devDeps);
            }
            try {
                System.out.println(new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(root));
            } catch (Exception e) {
                StringOutput.Quick.error("❌ Error: " + e.getMessage());
                return 1;
            }
            return 0;
        }

        StringBuilder out = new StringBuilder();
        appendSection(out, "Dependencies", deps);
        if (devDeps != null) {
            out.append('\n');
            appendSection(out, "Dev dependencies", devDeps);
        }
        System.out.print(out);
        return 0;
    }

    private static List<Map<String, Object>> describeAll(List<DependencyConfig> deps) {
        List<Map<String, Object>> result = new ArrayList<>(deps.size());
        for (DependencyConfig dep : deps) {
            result.add(describe(dep));
        }
        return result;
    }

    /**
     * The effective fields of one dependency, in display order. Fields that do
     * not apply (null) are left out; {@code ref} is only shown for git sources,
     * where it is used.
     */
    static Map<String, Object> describe(DependencyConfig dep) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", dep.getName());
        put(m, "type", dep.getType());
        put(m, "source", dep.getSource());
        put(m, "version", dep.getVersion());
        if ("git".equals(dep.getSource())) {
            put(m, "ref", dep.getRef());
        }
        put(m, "url", dep.getUrl());
        put(m, "subPath", dep.getSubPath());
        put(m, "path", dep.getPath());
        put(m, "groupId", dep.getGroupId());
        put(m, "artifactId", dep.getArtifactId());
        put(m, "repository", dep.getRepository());
        if ("extension".equals(dep.getType())) {
            String resolved = dep.getId();
            m.put("id", resolved != null ? resolved : "(unresolved: " + (dep.getRawId() != null ? dep.getRawId() : dep.getName()) + ")");
        } else {
            put(m, "id", dep.getRawId());
        }
        put(m, "installPath", dep.getInstallPath());
        put(m, "mapping", dep.getMapping());
        m.put("enabled", dep.isEnabled());
        return m;
    }

    private static void put(Map<String, Object> m, String key, String value) {
        if (value != null && !value.isEmpty()) {
            m.put(key, value);
        }
    }

    private static void appendSection(StringBuilder out, String title, List<Map<String, Object>> deps) {
        out.append(title).append(" (").append(deps.size()).append("):\n");
        if (deps.isEmpty()) {
            out.append("  (none)\n");
            return;
        }
        for (Map<String, Object> dep : deps) {
            out.append("  ").append(dep.get("name"));
            if (Boolean.FALSE.equals(dep.get("enabled"))) {
                out.append(" (disabled)");
            }
            out.append('\n');
            for (Map.Entry<String, Object> e : dep.entrySet()) {
                String key = e.getKey();
                if ("name".equals(key) || "enabled".equals(key)) {
                    continue;
                }
                out.append("    ").append(String.format("%-12s", key + ":")).append(' ').append(e.getValue()).append('\n');
            }
        }
    }
}
