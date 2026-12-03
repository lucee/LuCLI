package org.lucee.lucli.server;

import java.util.Locale;
import java.util.function.Function;

import com.fasterxml.jackson.databind.JsonNode;
import org.lucee.lucli.Settings;

/**
 * Where LuCLI downloads Lucee and Tomcat from, and how strictly those
 * downloads are verified.
 *
 * <p>Every option can be set in three places. The first one that has a value wins:</p>
 * <ol>
 *   <li>a Java system property (e.g. {@code -Dlucli.lucee.mavenUrl=...})</li>
 *   <li>an environment variable (e.g. {@code LUCLI_LUCEE_MAVEN_URL})</li>
 *   <li>the {@code downloads} block in {@code ~/.lucli/settings.json}</li>
 * </ol>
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

    public static final String DEFAULT_MAVEN_URL = "https://maven.lucee-services.com";
    public static final String DEFAULT_MAVEN_CENTRAL_URL = "https://repo1.maven.org/maven2";
    public static final String DEFAULT_TOMCAT_VERSION = "11.0.29";
    public static final String DEFAULT_LUCEE_VERSION = "7.1.2.195";

    static final String PROP_MAVEN_URL = "lucli.lucee.mavenUrl";
    static final String ENV_MAVEN_URL = "LUCLI_LUCEE_MAVEN_URL";
    static final String PROP_MAVEN_CENTRAL_URL = "lucli.maven.centralUrl";
    static final String ENV_MAVEN_CENTRAL_URL = "LUCLI_MAVEN_CENTRAL_URL";
    static final String PROP_TOMCAT_VERSION = "lucli.tomcat.version";
    static final String ENV_TOMCAT_VERSION = "LUCLI_TOMCAT_VERSION";
    static final String PROP_CHECKSUM = "lucli.download.checksum";
    static final String ENV_CHECKSUM = "LUCLI_DOWNLOAD_CHECKSUM";

    private final String mavenUrl;
    private final String mavenCentralUrl;
    private final String tomcatVersion;
    private final ChecksumMode checksumMode;

    DownloadSettings(String mavenUrl, String mavenCentralUrl, String tomcatVersion, ChecksumMode checksumMode) {
        this.mavenUrl = stripTrailingSlash(mavenUrl);
        this.mavenCentralUrl = stripTrailingSlash(mavenCentralUrl);
        this.tomcatVersion = tomcatVersion;
        this.checksumMode = checksumMode;
    }

    /** The defaults, ignoring system properties, environment variables and settings.json. */
    public static DownloadSettings defaults() {
        return new DownloadSettings(DEFAULT_MAVEN_URL, DEFAULT_MAVEN_CENTRAL_URL, DEFAULT_TOMCAT_VERSION, ChecksumMode.WARN);
    }

    /** Resolve from system properties, environment variables and {@code ~/.lucli/settings.json}. */
    public static DownloadSettings load() {
        JsonNode[] block = new JsonNode[1];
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
            pick(props, PROP_MAVEN_URL, env, ENV_MAVEN_URL, settings, "mavenUrl", DEFAULT_MAVEN_URL),
            pick(props, PROP_MAVEN_CENTRAL_URL, env, ENV_MAVEN_CENTRAL_URL, settings, "mavenCentralUrl", DEFAULT_MAVEN_CENTRAL_URL),
            pick(props, PROP_TOMCAT_VERSION, env, ENV_TOMCAT_VERSION, settings, "tomcatVersion", DEFAULT_TOMCAT_VERSION),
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

    static String stripTrailingSlash(String url) {
        String result = url;
        while (result != null && result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    public String getMavenUrl() {
        return mavenUrl;
    }

    public String getMavenCentralUrl() {
        return mavenCentralUrl;
    }

    public String getTomcatVersion() {
        return tomcatVersion;
    }

    public ChecksumMode getChecksumMode() {
        return checksumMode;
    }

    /** Metadata URL for the Lucee core artifact, used as the version list. */
    public String luceeMetadataUrl() {
        return mavenUrl + "/org/lucee/lucee/maven-metadata.xml";
    }

    /**
     * File name used in the local jar cache. Kept as {@code lucee-light-VERSION.jar}
     * (not the Maven classifier name) so already-cached files keep working.
     */
    public String localJarFileName(String version, String variant) {
        return "standard".equals(variant) ? "lucee-" + version + ".jar" : "lucee-" + variant + "-" + version + ".jar";
    }
}
