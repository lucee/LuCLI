package org.lucee.lucli;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lucee.lucli.profile.CliProfile;
import org.lucee.lucli.profile.DefaultProfile;
import org.lucee.lucli.profile.WheelsProfile;

class LuCLIVersionInfoTest {

    @TempDir
    Path tempHome;

    private CliProfile savedProfile;
    private String savedBinaryName;
    private String savedLucliHome;

    @BeforeEach
    void saveState() {
        savedProfile = LuCLI.getActiveProfile();
        savedBinaryName = System.getProperty("lucli.binary.name");
        savedLucliHome = System.getProperty("lucli.home");
        System.setProperty("lucli.home", tempHome.toString());
        System.clearProperty("lucli.binary.name");
        LuCLI.setActiveProfile(new DefaultProfile());
    }

    @AfterEach
    void restoreState() {
        LuCLI.setActiveProfile(savedProfile);
        restore("lucli.binary.name", savedBinaryName);
        restore("lucli.home", savedLucliHome);
    }

    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    @Test
    void versionInfo_isOneFactPerLineWithoutBannerOrCopyright() {
        String[] lines = LuCLI.getVersionInfo(false).split("\\R");

        assertEquals(2, lines.length, String.join("|", lines));
        assertEquals("LuCLI " + LuCLI.getVersion(), lines[0]);
        assertTrue(lines[1].startsWith("Java "), lines[1]);
        String all = String.join("\n", lines);
        assertFalse(all.contains("Copyright"));
        assertFalse(all.contains("Repository:"));
        assertFalse(all.contains("|_"), "banner must not be part of --version");
    }

    @Test
    void versionLongInfo_keepsBannerAndCredit() {
        String info = LuCLI.getVersionLongInfo(false);

        assertTrue(info.startsWith("LuCLI " + LuCLI.getVersion() + "\n"));
        assertTrue(info.contains("Build Commit: "));
        assertTrue(info.contains("Copyright (c) Mark Drew"));
    }

    @Test
    void wrapper_plainLucliHasNoWrapperLine() {
        assertNull(LuCLI.getWrapperVersionLine());
    }

    @Test
    void wrapper_aliasedBinaryShowsModuleNameAndVersion() throws Exception {
        Path module = Files.createDirectories(tempHome.resolve("modules").resolve("mymod"));
        Files.writeString(module.resolve("module.json"), "{\"name\":\"mymod\",\"version\":\"4.0.1\"}");
        System.setProperty("lucli.binary.name", "mymod");

        assertEquals("mymod 4.0.1", LuCLI.getWrapperVersionLine());
        String[] lines = LuCLI.getVersionInfo(false).split("\\R");
        assertEquals("mymod 4.0.1", lines[0]);
        assertEquals("LuCLI " + LuCLI.getVersion(), lines[1]);
    }

    @Test
    void wrapper_knownProfileUsesItsDisplayName() throws Exception {
        Path module = Files.createDirectories(tempHome.resolve("modules").resolve("wheels"));
        Files.writeString(module.resolve("module.json"), "{\"name\":\"wheels\",\"version\":\"4.0.0\"}");
        System.setProperty("lucli.binary.name", "wheels");
        LuCLI.setActiveProfile(new WheelsProfile());

        assertEquals("Wheels 4.0.0", LuCLI.getWrapperVersionLine());
    }

    @Test
    void wrapper_withoutKnownVersionDoesNotShowLucliVersionUnderItsName() {
        System.setProperty("lucli.binary.name", "unknown-wrapper");
        LuCLI.setActiveProfile(new WheelsProfile());

        assertNull(LuCLI.getWrapperVersionLine());
        assertFalse(LuCLI.getVersionInfo(false).contains("Wheels"));
    }

    @Test
    void getVersion_returnsNonBlankVersion() {
        String version = LuCLI.getVersion();
        assertFalse(version == null || version.trim().isEmpty());
    }

    @Test
    void getVersionInfo_includesBuildMetadataLines() {
        String versionInfo = LuCLI.getVersionInfo(false);

        assertTrue(versionInfo.contains("Java "));
        assertFalse(versionInfo.contains("Build Timestamp: "));
        assertFalse(versionInfo.contains("Build Commit: "));
        assertFalse(versionInfo.contains("Build Branch: "));
        assertFalse(versionInfo.contains("Build JDK: "));
    }

    @Test
    void getVersionLongInfo_includesBuildMetadataLines() {
        String versionLongInfo = LuCLI.getVersionLongInfo(true);
        assertTrue(versionLongInfo.contains("Build Timestamp: "));
        assertTrue(versionLongInfo.contains("Build Commit: "));
        assertTrue(versionLongInfo.contains("Build Branch: "));
        assertTrue(versionLongInfo.contains("Build JDK: "));
    }

    @Test
    void getBuildInfo_containsOnlyBuildMetadataLines() {
        String buildInfo = LuCLI.getBuildInfo();

        assertTrue(buildInfo.contains("Build Timestamp: "));
        assertTrue(buildInfo.contains("Build Commit: "));
        assertTrue(buildInfo.contains("Build Branch: "));
        assertTrue(buildInfo.contains("Build JDK: "));
        assertFalse(buildInfo.contains("Lucee "));
        assertFalse(buildInfo.contains("Java "));
    }
}
