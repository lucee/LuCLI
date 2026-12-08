package org.lucee.lucli.modules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Module root detection for archive installs (#200).
 */
class ModuleArchiveLayoutTest {

    @TempDir
    Path tempDir;

    @Test
    void flatZipWithSubfoldersUsesArchiveRoot() throws Exception {
        Path zip = zip("flat.zip",
            "module.json", "{\"name\":\"zipmod\"}",
            "Module.cfc", "component {}",
            "lib/a.txt", "a",
            "templates/t.cfm", "t");

        Path root = ModuleCommand.installFromArchiveUrl(tempDir.resolve("w1"), zip.toUri().toString());

        assertTrue(Files.isRegularFile(root.resolve("module.json")), "module root: " + root);
        assertTrue(Files.isRegularFile(root.resolve("Module.cfc")));
        assertTrue(Files.isRegularFile(root.resolve("lib/a.txt")));
    }

    @Test
    void githubStyleZipUsesSingleTopLevelFolder() throws Exception {
        Path zip = zip("gh.zip",
            "repo-main/module.json", "{\"name\":\"zipmod\"}",
            "repo-main/Module.cfc", "component {}",
            "repo-main/lib/a.txt", "a");

        Path root = ModuleCommand.installFromArchiveUrl(tempDir.resolve("w2"), zip.toUri().toString());

        assertEquals("repo-main", root.getFileName().toString());
        assertTrue(Files.isRegularFile(root.resolve("module.json")));
    }

    @Test
    void githubStyleZipIgnoresMacosMetadataFolder() throws Exception {
        Path zip = zip("mac.zip",
            "__MACOSX/repo-main/._module.json", "x",
            "repo-main/module.json", "{\"name\":\"zipmod\"}",
            "repo-main/Module.cfc", "component {}");

        Path root = ModuleCommand.installFromArchiveUrl(tempDir.resolve("w3"), zip.toUri().toString());

        assertEquals("repo-main", root.getFileName().toString());
    }

    @Test
    void unknownLayoutFallsBackToArchiveRoot() throws Exception {
        Path extract = tempDir.resolve("extract");
        Files.createDirectories(extract.resolve("a"));
        Files.createDirectories(extract.resolve("b"));

        assertEquals(extract, ModuleCommand.resolveArchiveModuleRoot(extract));
    }

    private Path zip(String name, String... pathAndContent) throws IOException {
        Path zip = tempDir.resolve(name);
        try (OutputStream out = Files.newOutputStream(zip); ZipOutputStream zos = new ZipOutputStream(out)) {
            for (int i = 0; i < pathAndContent.length; i += 2) {
                zos.putNextEntry(new ZipEntry(pathAndContent[i]));
                zos.write(pathAndContent[i + 1].getBytes(java.nio.charset.StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
        return zip;
    }
}
