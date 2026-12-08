package org.lucee.lucli.deps;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * Validates the Git repository URL and ref of a dependency before they are passed to git.
 *
 * Only the format is checked. Authentication and reachability are left to git.
 *
 * Accepted URL forms: https://, http://, ssh://, git://, file://, scp-style
 * ({@code [user@]host:path}) and local paths (absolute, relative, {@code ~/...}, Windows drive paths).
 */
public final class GitUrlValidator {

    private static final Set<String> ALLOWED_SCHEMES = Set.of("https", "http", "ssh", "git", "file");

    private static final Pattern SCHEME = Pattern.compile("^([A-Za-z][A-Za-z0-9+.-]*)://(.*)$");
    // git transport helpers, e.g. "ext::command"
    private static final Pattern TRANSPORT_HELPER = Pattern.compile("^[A-Za-z0-9+.-]+::.*$");
    // [user@]host:path, where host is a name or a bracketed IPv6 address
    private static final Pattern SCP_STYLE = Pattern.compile(
            "^(?:[A-Za-z0-9_][A-Za-z0-9._~+-]*@)?(?:[A-Za-z0-9][A-Za-z0-9._-]*|\\[[0-9A-Fa-f:.]+\\]):.+$");
    private static final Pattern WINDOWS_DRIVE = Pattern.compile("^[A-Za-z]:[\\\\/].*$");

    private GitUrlValidator() {
    }

    /**
     * Validate a Git URL.
     *
     * @param depName name of the dependency, used in the error message (may be null)
     * @param url the URL to check
     * @throws IllegalArgumentException with a message naming the dependency when the URL is not valid
     */
    public static void validateUrl(String depName, String url) {
        String label = label(depName);

        if (url == null || url.isEmpty()) {
            throw new IllegalArgumentException("Invalid git URL for " + label + ": the url is empty.");
        }
        for (int i = 0; i < url.length(); i++) {
            char c = url.charAt(i);
            if (Character.isWhitespace(c) || Character.isISOControl(c)) {
                throw new IllegalArgumentException("Invalid git URL for " + label
                        + ": the url must not contain whitespace or control characters.");
            }
        }
        if (url.charAt(0) == '-') {
            throw new IllegalArgumentException("Invalid git URL for " + label + ": the url must not start with '-'.");
        }
        if (TRANSPORT_HELPER.matcher(url).matches()) {
            throw new IllegalArgumentException("Invalid git URL for " + label
                    + ": transport helpers ('" + url.substring(0, url.indexOf("::")) + "::') are not supported.");
        }

        var m = SCHEME.matcher(url);
        if (m.matches()) {
            String scheme = m.group(1).toLowerCase();
            String rest = m.group(2);
            if (!ALLOWED_SCHEMES.contains(scheme)) {
                throw new IllegalArgumentException("Invalid git URL for " + label + ": unsupported scheme '" + scheme
                        + "://'. Use https://, http://, ssh://, git://, file://, user@host:path or a local path.");
            }
            if (rest.isEmpty()) {
                throw new IllegalArgumentException("Invalid git URL for " + label + ": nothing follows '" + scheme + "://'.");
            }
            if (!"file".equals(scheme)) {
                String authority = rest.contains("/") ? rest.substring(0, rest.indexOf('/')) : rest;
                String host = authority.contains("@") ? authority.substring(authority.lastIndexOf('@') + 1) : authority;
                if (host.isEmpty() || host.startsWith("-") || authority.startsWith("-")) {
                    throw new IllegalArgumentException("Invalid git URL for " + label + ": missing or invalid host in '" + url + "'.");
                }
            }
            return;
        }

        if (url.startsWith("/") || url.startsWith("./") || url.startsWith("../") || url.startsWith("~")
                || WINDOWS_DRIVE.matcher(url).matches()) {
            return; // local path
        }
        if (url.indexOf(':') < 0) {
            return; // relative local path
        }
        if (SCP_STYLE.matcher(url).matches()) {
            return;
        }
        throw new IllegalArgumentException("Invalid git URL for " + label + ": '" + url
                + "' is not a recognised format. Use https://, http://, ssh://, git://, file://, user@host:path or a local path.");
    }

    /**
     * Validate a Git ref (branch, tag or commit). A null or empty ref is allowed.
     *
     * @throws IllegalArgumentException when the ref could be read as a git option or contains whitespace/control characters
     */
    public static void validateRef(String depName, String ref) {
        if (ref == null || ref.isEmpty()) {
            return;
        }
        String label = label(depName);
        if (ref.charAt(0) == '-') {
            throw new IllegalArgumentException("Invalid git ref for " + label + ": the ref must not start with '-'.");
        }
        for (int i = 0; i < ref.length(); i++) {
            char c = ref.charAt(i);
            if (Character.isWhitespace(c) || Character.isISOControl(c)) {
                throw new IllegalArgumentException("Invalid git ref for " + label
                        + ": the ref must not contain whitespace or control characters.");
            }
        }
    }

    private static String label(String depName) {
        return (depName == null || depName.isBlank()) ? "git source" : "dependency '" + depName + "'";
    }
}
