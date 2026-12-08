package org.lucee.lucli.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * An explicit {@code "source": "git"} is kept for every git host, and a URL
 * without a source is inferred as git for the usual git URL forms (#193).
 */
class DependencySourceInferenceTest {

    @TempDir
    Path tempDir;

    private DependencyConfig parse(String depJson) throws Exception {
        Files.writeString(tempDir.resolve("lucee.json"),
                "{ \"name\": \"p\", \"dependencies\": { \"d\": " + depJson + " } }");
        List<DependencyConfig> deps = LuceeJsonConfig.load(tempDir).parseDependencies();
        assertEquals(1, deps.size());
        return deps.get(0);
    }

    @Test
    void explicitGitIsKeptForAnyHost() throws Exception {
        String[] urls = {
            "https://bitbucket.org/acme/lib.git",
            "https://git.example.com/acme/lib",
            "ssh://git@example.com/acme/lib.git",
            "file:///tmp/repo.git",
            "/tmp/repo"
        };
        for (String url : urls) {
            DependencyConfig dep = parse("{ \"type\": \"cfml\", \"source\": \"git\", \"url\": \"" + url + "\", \"ref\": \"main\" }");
            assertEquals("git", dep.getSource(), url);
            assertEquals("cfml", dep.getType(), url);
        }
    }

    @Test
    void gitUrlWithoutSourceIsInferredAsGit() throws Exception {
        String[] urls = {
            "https://example.com/acme/lib.git",
            "https://example.com/acme/lib.git/",
            "ssh://example.com/acme/lib",
            "deploy@example.com:acme/lib",
            "git@bitbucket.org:acme/lib.git",
            "https://github.com/acme/lib"
        };
        for (String url : urls) {
            DependencyConfig dep = parse("{ \"type\": \"cfml\", \"url\": \"" + url + "\" }");
            assertEquals("git", dep.getSource(), url);
        }
    }

    @Test
    void nonGitUrlWithoutSourceStaysHttp() throws Exception {
        DependencyConfig dep = parse("{ \"type\": \"cfml\", \"url\": \"https://example.com/downloads/lib.zip\" }");
        assertEquals("http", dep.getSource());
    }

    @Test
    void extensionAndJavaStillInferTheirSource() throws Exception {
        DependencyConfig lex = parse("{ \"type\": \"extension\", \"source\": \"git\", \"url\": \"https://example.com/x.lex\" }");
        assertEquals("http", lex.getSource());

        DependencyConfig provider = parse("{ \"type\": \"extension\", \"id\": \"ABC\" }");
        assertNull(provider.getSource());

        DependencyConfig maven = parse("{ \"groupId\": \"org.x\", \"artifactId\": \"y\", \"version\": \"1.0\" }");
        assertEquals("maven", maven.getSource());
    }

    @Test
    void noUrlNoSourceDefaultsToGit() throws Exception {
        DependencyConfig dep = parse("{ \"type\": \"cfml\" }");
        assertEquals("git", dep.getSource());
    }

    @Test
    void looksLikeGitUrl() {
        assertTrue(DependencyConfig.looksLikeGitUrl("https://example.com/a/b.git#v1.0.0"));
        assertTrue(DependencyConfig.looksLikeGitUrl("user@host:path/repo"));
        assertFalse(DependencyConfig.looksLikeGitUrl("https://example.com/a/b.zip"));
        assertFalse(DependencyConfig.looksLikeGitUrl("https://user@example.com:8443/a/b.zip"));
        assertFalse(DependencyConfig.looksLikeGitUrl(null));
    }
}
