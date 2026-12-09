package org.lucee.lucli.paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LucliPathsChildOfTest {

    @TempDir
    Path tempDir;

    @Test
    void acceptsPlainNames() {
        Path root = tempDir.resolve("modules");
        assertEquals(root.toAbsolutePath().normalize().resolve("my-module"),
            LucliPaths.childOf(root, "my-module", "module"));
        assertEquals(root.toAbsolutePath().normalize().resolve("my.server_1"),
            LucliPaths.childOf(root, "my.server_1", "server"));
        assertEquals(root.toAbsolutePath().normalize().resolve("My Project"),
            LucliPaths.childOf(root, "My Project", "server"));
        assertTrue(LucliPaths.isSafeChildName("..hidden"));
        assertTrue(LucliPaths.isSafeChildName("#env:UNSET_VAR#"));
    }

    @Test
    void rejectsTraversalAndAbsoluteNames() {
        Path root = tempDir.resolve("modules");
        for (String bad : new String[] { "..", ".", "../sentinel", "a/../..", "/tmp/victim", "a/b",
                "..\\x", "C:\\x", "C:", "c:x", "", "   ", "a\u0000b" }) {
            assertFalse(LucliPaths.isSafeChildName(bad), "should reject: " + bad);
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> LucliPaths.childOf(root, bad, "module"), "should reject: " + bad);
            assertTrue(e.getMessage().startsWith("Invalid module name"), e.getMessage());
        }
        assertFalse(LucliPaths.isSafeChildName(null));
    }
}
