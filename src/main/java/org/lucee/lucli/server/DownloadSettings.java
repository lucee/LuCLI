package org.lucee.lucli.server;

import java.util.Locale;
import java.util.function.Function;

import com.fasterxml.jackson.databind.JsonNode;
import org.lucee.lucli.Settings;

/**
 * Where LuCLI downloads Lucee from, where it looks up the list of available
 * versions, and how strictly downloads are verified.
 *
 * <p>Every option can be set in three places. The first one that has a value wins:</p>
 * <ol>
 *   <li>a Java system property (e.g. {@code -Dlucli.lucee.downloadUrl=...})</li>
 *   <li>an environment variable (e.g. {@code LUCLI_LUCEE_DOWNLOAD_URL})</li>
 *   <li>the {@code downloads} block in {@code ~/.lucli/settings.json}</li>
 * </ol>
 * <p>If none is set the official Lucee locations are used.</p>
 */
public final class DownloadSettings {

    /** How a downloaded file is verified. */
    public enum ChecksumMode {
        /** Verify when a published checksum is found; warn and continue when none is available. */
        WARN,
        /** Verify every download; fail when no checksum is available. */
        STRICT,
        /** Do not look up or verify checksums. */
        OFF;

        static ChecksumMode parse(String value) {
            if (value == null || value.isBlank()) {
                return WARN;
            }
            switch (value.trim().toLowerCase(Locale.ROOT)) {
                case "strict":
                case "true":
                case "required":
                    return STRICT;
                case "off":
                case "false":
                case "none":
                case "skip":
                    return OFF;
                case "warn":
                default:
                    return WARN;
            }
        }
    }

    public static final String DEFAULT_DOWNLOAD_URL = "https://cdn.lucee.org";
    public static final String DEFAULT_VERSION_LIST_URL = "https://update.lucee.org/rest/update/provider/list";
    public static final String DEFAULT_MAVEN_URL = "https://maven.lucee-services.com";

    static final String PROP_DOWNLOAD_URL = "lucli.lucee.downloadUrl";
    static final String ENV_DOWNLOAD_URL = "LUCLI_LUCEE_DOWNLOAD_URL";
    static final String PROP_VERSION_LIST_URL = "lucli.lucee.versionListUrl";
    static final String ENV_VERSION_LIST_URL = "LUCLI_LUCEE_VERSION_LIST_URL";
    static final String PROP_MAVEN_URL = "lucli.lucee.mavenUrl";
    static final String ENV_MAVEN_URL = "LUCLI_LUCEE_MAVEN_URL";
    static final String PROP_CHECKSUM = "lucli.download.checksum";
    static final String ENV_CHECKSUM = "LUCLI_DOWNLOAD_CHECKSUM";

    private final String downloadUrl;
    private final String versionListUrl;
    private final String mavenUrl;
    private final ChecksumMode checksumMode;

    DownloadSettings(String downloadUrl, String versionListUrl, String mavenUrl, ChecksumMode checksumMode) {
        this.downloadUrl = stripTrailingSlash(downloadUrl);
        this.versionListUrl = versionListUrl;
        this.mavenUrl = stripTrailingSlash(mavenUrl);
        this.checksumMode = checksumMode;
    }

    /** The defaults, ignoring system properties, environment variables and settings.json. */
    public static DownloadSettings defaults() {
        return new DownloadSettings(DEFAULT_DOWNLOAD_URL, DEFAULT_VERSION_LIST_URL, DEFAULT_MAVEN_URL, ChecksumMode.WARN);
    }

    /** Resolve from system properties, environment variables and {@code ~/.lucli/settings.json}. */
    public static DownloadSettings load() {
        JsonNode[] block = new JsonNode[1];
        // settings.json is only read when something is not already set by a property or env var.
        Function<String, String> settingsLookup = key -> {
            try {
                if (block[0] == null) {
                    block[0] = new Settings().getNestedSetting("downloads");
                }
                JsonNode node = block[0].path(key);
                return node.isMissingNode() || node.isNull() ? null : node.asText();
            } catch (RuntimeException e) {
                return null;
            }
        };
        return resolve(System::getProperty, System::getenv, settingsLookup);
    }

    /** Resolve from the given lookups (system property, environment variable, settings.json key). */
    static DownloadSettings resolve(Function<String, String> props,
                                    Function<String, String> env,
                                    Function<String, String> settings) {
        return new DownloadSettings(
            pick(props, PROP_DOWNLOAD_URL, env, ENV_DOWNLOAD_URL, settings, "baseUrl", DEFAULT_DOWNLOAD_URL),
            pick(props, PROP_VERSION_LIST_URL, env, ENV_VERSION_LIST_URL, settings, "versionListUrl", DEFAULT_VERSION_LIST_URL),
            pick(props, PROP_MAVEN_URL, env, ENV_MAVEN_URL, settings, "mavenUrl", DEFAULT_MAVEN_URL),
            ChecksumMode.parse(pick(props, PROP_CHECKSUM, env, ENV_CHECKSUM, settings, "checksum", "warn")));
    }

    private static String pick(Function<String, String> props, String prop,
                               Function<String, String> env, String envName,
                               Function<String, String> settings, String settingsKey,
                               String fallback) {
        String value = props.apply(prop);
        if (value == null || value.isBlank()) {
            value = env.apply(envName);
        }
        if (value == null || value.isBlank()) {
            value = settings.apply(settingsKey);
        }
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static String stripTrailingSlash(String url) {
        String result = url;
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    /** True when the Lucee download location is not the official one. */
    public boolean isCustomDownloadUrl() {
        return !DEFAULT_DOWNLOAD_URL.equals(downloadUrl);
    }

    /**
     * Base URL for Lucee downloads. May contain {@code {version}}, which is replaced with the
     * Lucee version (useful for locations that keep one directory per version).
     */
    public String getDownloadUrl() {
        return downloadUrl;
    }

    public String getVersionListUrl() {
        return versionListUrl;
    }

    public String getMavenUrl() {
        return mavenUrl;
    }

    public ChecksumMode getChecksumMode() {
        return checksumMode;
    }

    /** URL of a file below the download location, e.g. {@code lucee-express-6.2.2.91.zip}. */
    public String downloadUrlFor(String fileName, String version) {
        return downloadUrl.replace("{version}", version) + "/" + fileName;
    }

    public String expressFileName(String version) {
        return "lucee-express-" + version + ".zip";
    }

    /** File name of a loader jar; {@code variant} is {@code standard}, {@code light} or {@code zero}. */
    public String jarFileName(String version, String variant) {
        return "standard".equals(variant) ? "lucee-" + version + ".jar" : "lucee-" + variant + "-" + version + ".jar";
    }
}
