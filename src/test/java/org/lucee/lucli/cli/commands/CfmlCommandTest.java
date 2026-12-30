package org.lucee.lucli.cli.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.concurrent.TimeUnit;

import javax.script.ScriptException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lucee.lucli.LuCLI;
import org.lucee.lucli.LuceeScriptEngine;
import org.lucee.lucli.cli.commands.logic.IfCommand;
import org.lucee.lucli.cli.commands.logic.XSetCommand;

import picocli.CommandLine;

/**
 * {@code lucli cfml}: a plain variable reference is read, not assigned, and the value of an
 * expression is printed once. Explicit output is checked in a separate process because Lucee
 * keeps the standard output stream it finds at startup.
 */
class CfmlCommandTest {

    @TempDir
    static Path home;

    private record Run(int exitCode, String out, String err) {}

    /** Runs the command in this JVM. Sees printed results and errors, not explicit CFML output. */
    private static Run cfml(String code) {
        return run(new CfmlCommand(), code);
    }

    private static Run run(Object command, String... args) {
        PrintStream originalOut = System.out;
        PrintStream originalErr = System.err;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try {
            LuceeScriptEngine.getInstance(); // its startup messages are not the command's output
            System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
            System.setErr(new PrintStream(err, true, StandardCharsets.UTF_8));
            int exitCode = new CommandLine(command).execute(args);
            return new Run(exitCode, out.toString(StandardCharsets.UTF_8).trim(),
                err.toString(StandardCharsets.UTF_8).trim());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            System.setOut(originalOut);
            System.setErr(originalErr);
        }
    }

    /** Runs {@code lucli cfml} in its own process, with everything it prints. */
    private static Run cfmlProcess(String code) throws Exception {
        Path out = Files.createTempFile(home, "out", ".txt");
        Path err = Files.createTempFile(home, "err", ".txt");
        ProcessBuilder pb = new ProcessBuilder(
            Paths.get(System.getProperty("java.home"), "bin", "java").toString(),
            "-Dlucli.home=" + home, LuCLI.class.getName(), "cfml", code)
            .redirectOutput(out.toFile()).redirectError(err.toFile());
        pb.environment().put("CLASSPATH", System.getProperty("java.class.path"));
        Process process = pb.start();
        if (!process.waitFor(90, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("lucli did not finish: " + code);
        }
        return new Run(process.exitValue(),
            Files.readString(out, StandardCharsets.UTF_8).trim(),
            Files.readString(err, StandardCharsets.UTF_8).trim());
    }

    private static void assertPrints(String expected, String code, Run run) {
        assertEquals(0, run.exitCode(), run.err());
        assertEquals(expected, run.out(), code);
    }

    // --- evaluation ---

    @Test
    void readsServerScopeReferences() throws Exception {
        for (String code : List.of(
            "server.lucee.version", "server.lucee.version;", "(server.lucee.version)",
            "server[\"lucee\"][\"version\"]", "server.java.version", "server.os.name"
        )) {
            LuceeScriptEngine engine = LuceeScriptEngine.getInstance();
            Object expected = engine.eval("__expected = " + code.replace(";", "") + ";");
            assertFalse(expected.toString().isEmpty());
            assertEquals(expected, engine.evalUserCode(code), code);
        }
    }

    @Test
    void readingAVariableDoesNotResetIt() throws Exception {
        LuceeScriptEngine engine = LuceeScriptEngine.getInstance();
        engine.evalUserCode("cfmlCommandTest = {a: 'kept'}");
        assertEquals("kept", engine.evalUserCode("cfmlCommandTest.a"));
        assertEquals("kept", engine.evalUserCode("cfmlCommandTest.a"));
    }

    @Test
    void readsReferencesFollowedByASemicolonAndAComment() throws Exception {
        LuceeScriptEngine engine = LuceeScriptEngine.getInstance();
        engine.evalUserCode("cfmlCommandTest = 'kept'");
        for (String end : List.of("; /* c */", "; // c", "; // c;", ";\n// a\n/* b */ ;", " /* a */ ; // it's", "; /* \" */")) {
            assertEquals("kept", engine.evalUserCode("cfmlCommandTest" + end), end);
        }
        assertEquals("kept", engine.evalUserCode("cfmlCommandTest"));
        // The same characters inside a string are not a comment
        for (String text : List.of("a; // b", "a; /* b */", "it''s; // b")) {
            assertEquals(text.replace("''", "'"), engine.evalUserCode("'" + text + "'; // c"), text);
            assertEquals(text, engine.evalUserCode("\"" + text + "\""), text);
        }
    }

    @Test
    void undefinedVariableIsAnError() throws Exception {
        LuceeScriptEngine engine = LuceeScriptEngine.getInstance();
        assertThrows(ScriptException.class, () -> engine.evalUserCode("noSuchVariableHere"));
    }

    @Test
    void recognisesExpressions() throws Exception {
        for (String code : List.of(
            "now()", "1+2", "1 + 2 // note", "not true", "true ? 1 : 2", "x == 5", "'a;b'", "[1,2]", "{a:1}",
            "[1,2].map(function(i){ return i*2; })"
        )) {
            assertTrue(LuceeScriptEngine.getInstance().isExpression(code), code);
        }
    }

    @Test
    void leavesStatementsAlone() throws Exception {
        for (String code : List.of(
            "x=5", "var x=5", "x=5; y=6;", "a\nb", "if(true){ x=1; }", "function f(){ return 7; }",
            "return 5", "abort;", "this is not valid cfml", "", ";"
        )) {
            assertFalse(LuceeScriptEngine.getInstance().isExpression(code), code);
        }
    }

    @Test
    void bareStatementsStillRunAsStatements() throws Exception {
        LuceeScriptEngine engine = LuceeScriptEngine.getInstance();
        for (String code : List.of(
            "flush;", "dump;", "silent;", "setting;", "transaction;", "lock;", "thread;", "FLUSH ;",
            "/* c */ flush;", "flush /* c */;", "// c\nflush;", "// c\nreturn;", "/* a */ /* b */ return;"
        )) {
            assertFalse(engine.isExpression(code), code);
            engine.evalUserCode(code);
        }
        for (String code : List.of("/* c */ abort;", "abort /* c */;", "abort // c", "query;", "throw;",
            "abort; // c", "flush; // c", "query; /* c */ ;")) {
            assertFalse(engine.isExpression(code), code);
        }
        ScriptException thrown = assertThrows(ScriptException.class, () -> engine.evalUserCode("throw;"));
        assertFalse(thrown.getMessage().contains("does not exist"), thrown.getMessage());
    }

    @Test
    void variablesNamedLikeATagAreReadNotReset() throws Exception {
        LuceeScriptEngine engine = LuceeScriptEngine.getInstance();
        for (String name : List.of("query", "content", "log")) {
            engine.evalUserCode(name + " = 'kept'");
            assertEquals("kept", engine.evalUserCode(name), name);
            assertEquals("kept", engine.evalUserCode("/* c */ " + name + " // c"), name);
        }
    }

    @Test
    void checkingAnExpressionDoesNotRunIt() throws Exception {
        LuceeScriptEngine engine = LuceeScriptEngine.getInstance();
        engine.eval("cfmlCommandCalls = []");
        assertTrue(engine.isExpression("arrayAppend(cfmlCommandCalls, 1)"));
        assertEquals("0", engine.formatResult(engine.evalUserCode("arrayLen(cfmlCommandCalls)")));
        engine.evalUserCode("arrayAppend(cfmlCommandCalls, 1)");
        assertEquals("1", engine.formatResult(engine.evalUserCode("arrayLen(cfmlCommandCalls)")));
    }

    @Test
    void formatsResults() throws Exception {
        LuceeScriptEngine engine = LuceeScriptEngine.getInstance();
        assertEquals("3", engine.formatResult(engine.evalUserCode("1+2")));
        assertEquals("[1,{\"a\":2}]", engine.formatResult(engine.evalUserCode("[1,{'a':2}]")));
        assertEquals("Query with 0 rows", engine.formatResult(engine.evalUserCode("queryNew('a')")));
        assertFalse(engine.formatResult(engine.evalUserCode("createObject('java','java.lang.Object')")).isEmpty());
    }

    @Test
    void reportsWhetherTheCodeWasAnExpression() throws Exception {
        LuceeScriptEngine engine = LuceeScriptEngine.getInstance();
        LuceeScriptEngine.UserCodeResult sum = engine.runUserCode("1+2");
        assertTrue(sum.expression());
        assertEquals("3", engine.formatResult(sum.value()));
        assertFalse(engine.runUserCode("cfmlCommandTest = 5").expression());
        assertFalse(engine.runUserCode("flush;").expression());
    }

    // --- the command's output and exit code ---

    @Test
    void printsExpressionResults() throws Exception {
        String version = LuceeScriptEngine.getInstance().getVersion();
        assertPrints(version, "server.lucee.version", cfml("server.lucee.version"));
        assertPrints("3", "1+2", cfml("1+2"));
        assertPrints("true", "1 eq 1", cfml("1 eq 1"));
        Run now = cfml("now()");
        assertTrue(now.out().matches("\\{ts '[^']+'\\}"), now.out());
    }

    @Test
    void assignmentsAndStatementsPrintNoResult() {
        for (String code : List.of("x=5", "x=5; y=x+6;", "if(true){ x=1; }")) {
            assertPrints("", code, cfml(code));
        }
    }

    @Test
    void compoundAssignmentsPrintTheirNewValue() throws Exception {
        LuceeScriptEngine.getInstance().evalUserCode("cfmlCommandTest = 'a'");
        assertPrints("ab", "&=", cfml("cfmlCommandTest &= 'b'"));
        assertPrints("abc", "&=;", cfml("cfmlCommandTest &= 'c'; // note"));
    }

    @Test
    void capturedErrorsAreNotUsedAsAValue() throws Exception {
        Run failed = run(new XSetCommand(), "CFML_TEST=$(cfml noSuchVariableHere)");
        assertEquals("Set CFML_TEST =", failed.out());
        assertEquals("", LuCLI.scriptEnvironment.get("CFML_TEST"));
        assertTrue(failed.err().contains("noSuchVariableHere"), failed.err());

        // An integer result becomes the exit code, but it is still a value
        run(new XSetCommand(), "CFML_TEST=$(cfml arrayLen([1,2]))");
        assertEquals("2", LuCLI.scriptEnvironment.get("CFML_TEST"));
        LuCLI.scriptEnvironment.remove("CFML_TEST");
    }

    @Test
    void ifTreatsAFailedConditionAsFalse() throws Exception {
        LuceeScriptEngine engine = LuceeScriptEngine.getInstance();
        engine.evalUserCode("cfmlCommandTest = 'before'");
        run(new IfCommand(), "$(cfml noSuchVariableHere)", "$(cfml cfmlCommandTest=1)");
        assertEquals("before", engine.evalUserCode("cfmlCommandTest"));
        run(new IfCommand(), "$(cfml 1 eq 1)", "$(cfml cfmlCommandTest=1)");
        assertEquals("1", engine.formatResult(engine.evalUserCode("cfmlCommandTest")));
    }

    @Test
    void explicitOutputIsPrintedOnce() throws Exception {
        String code = "writeOutput(server.lucee.version)";
        assertPrints(LuceeScriptEngine.getInstance().getVersion(), code, cfmlProcess(code));
        code = "x=5;\ny=x+6;\nfor(i=0; i<3; i++){ writeOutput(i); }\nwriteOutput(y);";
        assertPrints("01211", code, cfmlProcess(code));
    }

    @Test
    void noResultFollowsOutputFromInsideAnExpression() throws Exception {
        for (String[] test : new String[][] {
            {"[1,2].each(function(v){ writeOutput(v); })", "12"},
            {"/* c */ writeOutput('hi')", "hi"},
            {"true ? writeOutput('a') : writeOutput('b')", "a"},
            {"[1,2].each(function(v){ systemOutput(v); })", "12"}
        }) {
            assertPrints(test[1], test[0], cfmlProcess(test[0]));
        }
    }

    @Test
    void emptyOutputPrintsNothing() {
        assertPrints("", "writeOutput('')", cfml("writeOutput('')"));
    }

    @Test
    void errorsAreReportedWithExitCodeOne() {
        for (String code : List.of("this is not valid cfml", "throw(message='boom')", "noSuchVariableHere", "1+")) {
            Run run = cfml(code);
            assertEquals(1, run.exitCode(), code);
            assertEquals("", run.out(), code);
            assertTrue(run.err().contains("Error in cfml command: "), run.err());
        }
    }

    @Test
    void lucliScriptsReadPlainReferences() throws Exception {
        Path script = home.resolve("reference.lucli");
        Path output = home.resolve("reference.txt");
        Files.writeString(script, "cfml server.lucee.version > " + output + "\n");
        assertEquals(0, LuCLI.executeLucliScript(script.toString()));
        assertEquals(LuceeScriptEngine.getInstance().getVersion(), Files.readString(output).trim());
    }
}
