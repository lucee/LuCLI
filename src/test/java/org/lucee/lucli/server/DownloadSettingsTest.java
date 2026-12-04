package org.lucee.lucli.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

class DownloadSettingsTest {

    private static Function<String, String> lookup(Map<String, String> values) {
        return values::get;
    }

    private static final Function<String, String> NONE = key -> null;

    @Test
    void defaultsPointAtMavenAndPinnedTomcat() {
        DownloadSettings s = DownloadSettings.resolve(NONE, NONE, NONE);

        assertEquals(DownloadSettings.DEFAULT_MAVEN_URL, s.getMavenUrl());
        assertEquals(DownloadSettings.DEFAULT_MAVEN_CENTRAL_URL, s.getMavenCentralUrl());
        assertEquals(DownloadSettings.DEFAULT_TOMCAT_VERSION, s.getTomcatVersion());
        assertEquals(DownloadSettings.ChecksumMode.WARN, s.getChecksumMode());
        assertEquals("https://maven.lucee-services.com/org/lucee/lucee/maven-metadata.xml", s.luceeMetadataUrl());
    }

    @Test
    void systemPropertyBeatsEnvironmentBeatsSettings() {
        Function<String, String> props = lookup(Map.of(
                DownloadSettings.PROP_MAVEN_URL, "https://props.example/maven",
                DownloadSettings.PROP_TOMCAT_VERSION, "11.0.1"));
        Function<String, String> env = lookup(Map.of(
                DownloadSettings.ENV_MAVEN_URL, "https://env.example/maven",
                DownloadSettings.ENV_MAVEN_CENTRAL_URL, "https://env.example/central"));
        Function<String, String> settings = lookup(Map.of(
                "mavenUrl", "https://settings.example/maven",
                "mavenCentralUrl", "https://settings.example/central",
                "tomcatVersion", "10.1.0"));

        DownloadSettings s = DownloadSettings.resolve(props, env, settings);

        assertEquals("https://props.example/maven", s.getMavenUrl());
        assertEquals("https://env.example/central", s.getMavenCentralUrl());
        assertEquals("11.0.1", s.getTomcatVersion());
    }

    @Test
    void blankValuesFallThroughToTheNextSource() {
        Function<String, String> props = lookup(Map.of(DownloadSettings.PROP_MAVEN_URL, "  "));
        Function<String, String> env = lookup(Map.of(DownloadSettings.ENV_MAVEN_URL, "https://env.example/maven"));

        assertEquals("https://env.example/maven", DownloadSettings.resolve(props, env, NONE).getMavenUrl());
    }

    @Test
    void trailingSlashesAreRemoved() {
        Function<String, String> props = lookup(Map.of(DownloadSettings.PROP_MAVEN_URL, "https://mirror.example/maven//"));

        assertEquals("https://mirror.example/maven", DownloadSettings.resolve(props, NONE, NONE).getMavenUrl());
    }

    @Test
    void localJarFileNamesKeepTheCacheLayout() {
        DownloadSettings s = DownloadSettings.defaults();

        assertEquals("lucee-7.1.2.195.jar", s.localJarFileName("7.1.2.195", "standard"));
        assertEquals("lucee-light-7.1.2.195.jar", s.localJarFileName("7.1.2.195", "light"));
        assertEquals("lucee-zero-7.1.2.195.jar", s.localJarFileName("7.1.2.195", "zero"));
    }

    @Test
    void checksumModeIsParsedLeniently() {
        assertEquals(DownloadSettings.ChecksumMode.WARN, DownloadSettings.ChecksumMode.parse(null));
        assertEquals(DownloadSettings.ChecksumMode.WARN, DownloadSettings.ChecksumMode.parse("warn"));
        assertEquals(DownloadSettings.ChecksumMode.WARN, DownloadSettings.ChecksumMode.parse("nonsense"));
        assertEquals(DownloadSettings.ChecksumMode.STRICT, DownloadSettings.ChecksumMode.parse(" STRICT "));
        assertEquals(DownloadSettings.ChecksumMode.STRICT, DownloadSettings.ChecksumMode.parse("true"));
        assertEquals(DownloadSettings.ChecksumMode.OFF, DownloadSettings.ChecksumMode.parse("off"));
        assertEquals(DownloadSettings.ChecksumMode.OFF, DownloadSettings.ChecksumMode.parse("false"));
    }

    @Test
    void checksumModeCanBeSetThroughEachSource() {
        assertEquals(DownloadSettings.ChecksumMode.STRICT,
                DownloadSettings.resolve(lookup(Map.of(DownloadSettings.PROP_CHECKSUM, "strict")), NONE, NONE).getChecksumMode());
        assertEquals(DownloadSettings.ChecksumMode.OFF,
                DownloadSettings.resolve(NONE, lookup(Map.of(DownloadSettings.ENV_CHECKSUM, "off")), NONE).getChecksumMode());
        assertEquals(DownloadSettings.ChecksumMode.STRICT,
                DownloadSettings.resolve(NONE, NONE, lookup(Map.of("checksum", "strict"))).getChecksumMode());
    }
}
