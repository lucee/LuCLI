package org.lucee.lucli.paths;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PathDisplayTest {

    @TempDir
    Path tempDir;

    @Test
    void pathInsideHomeStartsWithTilde() {
        Path home = tempDir.resolve("jane");
        Path project = home.resolve("projects").resolve("site");
        assertEquals("~" + File.separator + "projects" + File.separator + "site", PathDisplay.withTilde(project, home));
    }

    @Test
    void homeItselfIsTilde() {
        Path home = tempDir.resolve("jane");
        assertEquals("~", PathDisplay.withTilde(home, home));
    }

    @Test
    void pathOutsideHomeIsUnchanged() {
        Path home = tempDir.resolve("jane");
        Path other = tempDir.resolve("srv").resolve("site");
        assertEquals(other.toString(), PathDisplay.withTilde(other, home));
    }

    @Test
    void siblingWithHomeAsPrefixIsUnchanged() {
        Path home = tempDir.resolve("jane");
        Path sibling = tempDir.resolve("janet").resolve("site");
        assertEquals(sibling.toString(), PathDisplay.withTilde(sibling, home));
    }

    @Test
    void nullPathAndMissingHome() {
        assertEquals(null, PathDisplay.withTilde(null, tempDir));
        Path p = tempDir.resolve("x");
        assertEquals(p.toString(), PathDisplay.withTilde(p, null));
    }
}
