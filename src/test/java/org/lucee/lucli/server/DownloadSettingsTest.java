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
    void defaultsPointAtTheOfficialLocations() {
        DownloadSettings s = DownloadSettings.resolve(NONE, NONE, NONE);

        assertEquals(DownloadSettings.DEFAULT_DOWNLOAD_URL, s.getDownloadUrl());
        assertEquals(DownloadSettings.DEFAULT_VERSION_LIST_URL, s.getVersionListUrl());
        assertEquals(DownloadSettings.DEFAULT_MAVEN_URL, s.getMavenUrl());
        assertEquals(DownloadSettings.ChecksumMode.WARN, s.getChecksumMode());
        assertFalse(s.isCustomDownloadUrl());
    }

    @Test
    void systemPropertyBeatsEnvironmentBeatsSettings() {
        Function<String, String> props = lookup(Map.of(DownloadSettings.PROP_DOWNLOAD_URL, "https://props.example/lucee"));
        Function<String, String> env = lookup(Map.of(
                DownloadSettings.ENV_DOWNLOAD_URL, "https://env.example/lucee",
                DownloadSettings.ENV_MAVEN_URL, "https://env.example/maven"));
        Function<String, String> settings = lookup(Map.of(
                "baseUrl", "https://settings.example/lucee",
                "mavenUrl", "https://settings.example/maven",
                "versionListUrl", "https://settings.example/versions"));

        DownloadSettings s = DownloadSettings.resolve(props, env, settings);

        assertEquals("https://props.example/lucee", s.getDownloadUrl());
        assertEquals("https://env.example/maven", s.getMavenUrl());
        assertEquals("https://settings.example/versions", s.getVersionListUrl());
        assertTrue(s.isCustomDownloadUrl());
    }

    @Test
    void blankValuesFallThroughToTheNextSource() {
        Function<String, String> props = lookup(Map.of(DownloadSettings.PROP_DOWNLOAD_URL, "  "));
        Function<String, String> env = lookup(Map.of(DownloadSettings.ENV_DOWNLOAD_URL, "https://env.example"));

        assertEquals("https://env.example", DownloadSettings.resolve(props, env, NONE).getDownloadUrl());
    }

    @Test
    void trailingSlashesAreRemoved() {
        Function<String, String> props = lookup(Map.of(DownloadSettings.PROP_DOWNLOAD_URL, "https://mirror.example/lucee//"));

        DownloadSettings s = DownloadSettings.resolve(props, NONE, NONE);

        assertEquals("https://mirror.example/lucee", s.getDownloadUrl());
        assertEquals("https://mirror.example/lucee/lucee-light-7.1.2.191.jar",
                s.downloadUrlFor(s.jarFileName("7.1.2.191", "light"), "7.1.2.191"));
    }

    @Test
    void versionPlaceholderInTheBaseUrlIsReplaced() {
        Function<String, String> props = lookup(Map.of(
                DownloadSettings.PROP_DOWNLOAD_URL, "https://github.com/lucee/Lucee/releases/download/{version}"));

        DownloadSettings s = DownloadSettings.resolve(props, NONE, NONE);

        assertEquals("https://github.com/lucee/Lucee/releases/download/6.2.2.91/lucee-express-6.2.2.91.zip",
                s.downloadUrlFor(s.expressFileName("6.2.2.91"), "6.2.2.91"));
    }

    @Test
    void fileNamesFollowTheOfficialDownloadLayout() {
        DownloadSettings s = DownloadSettings.defaults();

        assertEquals("lucee-express-6.2.2.91.zip", s.expressFileName("6.2.2.91"));
        assertEquals("lucee-6.2.2.91.jar", s.jarFileName("6.2.2.91", "standard"));
        assertEquals("lucee-light-6.2.2.91.jar", s.jarFileName("6.2.2.91", "light"));
        assertEquals("lucee-zero-6.2.2.91.jar", s.jarFileName("6.2.2.91", "zero"));
        assertEquals("https://cdn.lucee.org/lucee-6.2.2.91.jar", s.downloadUrlFor("lucee-6.2.2.91.jar", "6.2.2.91"));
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
