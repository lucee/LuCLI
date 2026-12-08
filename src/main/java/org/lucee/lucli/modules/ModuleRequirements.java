package org.lucee.lucli.modules;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks the minimum LuCLI and Lucee versions a module declares in its
 * {@code module.json}:
 *
 * <pre>
 * "requires": { "lucli": "0.7.0", "lucee": ">=7.0.0" }
 * </pre>
 *
 * Each value is a minimum version (inclusive), written as {@code 7.0.0} or {@code >=7.0.0}.
 * Versions are compared by their numeric parts (missing parts count as 0); a qualifier
 * such as {@code -SNAPSHOT} or {@code -RC} is ignored.
 *
 * The check is only done when a module declares a requirement, and the Lucee version is
 * only looked up when {@code requires.lucee} is present.
 */
public final class ModuleRequirements {

    private static final Pattern MINIMUM = Pattern.compile("^(?:>=\\s*)?(\\d+(?:\\.\\d+)*)(?:[-+].*)?$");

    private ModuleRequirements() {
    }

    /**
     * @param moduleName name used in the messages
     * @param config the module's parsed {@code module.json}
     * @param lucliVersion the running LuCLI version
     * @param luceeVersion supplier of the running Lucee version (only called when needed)
     * @return a message for each unmet or invalid requirement; empty when the module can run
     */
    public static List<String> unmet(String moduleName, ModuleConfig config, String lucliVersion,
                                     Supplier<String> luceeVersion) {
        List<String> problems = new ArrayList<>();
        check(problems, moduleName, "LuCLI", "lucli", config.getRequiresLucli(), () -> lucliVersion,
                "Update LuCLI to use this module.");
        check(problems, moduleName, "Lucee", "lucee", config.getRequiresLucee(), luceeVersion,
                "Use a LuCLI release that bundles a newer Lucee.");
        return problems;
    }

    /** The whole message to show a user, or null when the module's requirements are met. */
    public static String unmetMessage(String moduleName, ModuleConfig config, String lucliVersion,
                                      Supplier<String> luceeVersion) {
        List<String> problems = unmet(moduleName, config, lucliVersion, luceeVersion);
        return problems.isEmpty() ? null : String.join("\n", problems);
    }

    private static void check(List<String> problems, String moduleName, String product, String key,
                              String requirement, Supplier<String> actualSupplier, String hint) {
        if (requirement == null) {
            return;
        }
        Matcher m = MINIMUM.matcher(requirement.trim());
        if (!m.matches()) {
            problems.add("Module '" + moduleName + "' has an invalid requires." + key + " in module.json: '"
                    + requirement + "'. Use a minimum version such as \"7.0.0\" or \">=7.0.0\".");
            return;
        }
        String minimum = m.group(1);
        String actual = actualSupplier.get();
        if (!startsWithDigit(actual)) {
            return; // version unknown: do not block
        }
        if (compare(actual, minimum) >= 0) {
            return;
        }
        problems.add("Module '" + moduleName + "' requires " + product + " " + minimum + " or newer, but this is "
                + product + " " + actual + ". " + hint);
    }

    private static boolean startsWithDigit(String version) {
        return version != null && !version.isBlank() && Character.isDigit(version.trim().charAt(0));
    }

    /**
     * Compare two versions by their numeric parts; qualifiers after '-' or '+' are ignored.
     *
     * @return negative, zero or positive like {@link Comparable#compareTo}
     */
    static int compare(String a, String b) {
        long[] x = numericParts(a);
        long[] y = numericParts(b);
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            long xi = i < x.length ? x[i] : 0;
            long yi = i < y.length ? y[i] : 0;
            if (xi != yi) {
                return Long.compare(xi, yi);
            }
        }
        return 0;
    }

    private static long[] numericParts(String version) {
        String core = version.trim();
        int cut = indexOfQualifier(core);
        if (cut >= 0) {
            core = core.substring(0, cut);
        }
        String[] parts = core.split("\\.");
        long[] out = new long[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try {
                out[i] = Long.parseLong(parts[i].trim());
            } catch (NumberFormatException e) {
                out[i] = 0;
            }
        }
        return out;
    }

    private static int indexOfQualifier(String v) {
        int dash = v.indexOf('-');
        int plus = v.indexOf('+');
        if (dash < 0) return plus;
        if (plus < 0) return dash;
        return Math.min(dash, plus);
    }
}
