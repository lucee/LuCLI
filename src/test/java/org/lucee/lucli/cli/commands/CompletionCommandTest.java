package org.lucee.lucli.cli.commands;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CompletionCommandTest {

    private String previousBinaryName;

    @BeforeEach
    void saveBinaryName() {
        previousBinaryName = System.getProperty("lucli.binary.name");
    }

    @AfterEach
    void restoreBinaryName() {
        if (previousBinaryName == null) {
            System.clearProperty("lucli.binary.name");
        } else {
            System.setProperty("lucli.binary.name", previousBinaryName);
        }
    }

    private static String firstCommandsLine(String script) {
        Matcher m = Pattern.compile("local commands=\"([^\"]*)\"").matcher(script);
        assertTrue(m.find(), "no commands line in script");
        return m.group(1);
    }

    @Test
    void lucliCompletionOffersPublicCommandsOnly() {
        System.clearProperty("lucli.binary.name");
        String script = CompletionCommand.generateScript();

        List<String> top = List.of(firstCommandsLine(script).split(" "));
        assertTrue(top.contains("server"));
        assertTrue(top.contains("modules"));
        assertFalse(top.contains("parrot"), "parrot must not be offered: " + top);

        assertFalse(script.matches("(?s).*\\b(tart|runny)\\b.*"), "hidden start aliases must not be offered");
        // the command itself is still completed
        assertTrue(script.contains("local cmds") && script.contains("(server start)"));
    }

    @Test
    void aliasedBinaryDoesNotOfferLucliCommands() {
        System.setProperty("lucli.binary.name", "no-such-module-for-test");
        String script = CompletionCommand.generateScript();

        assertFalse(script.contains("server"), "LuCLI's own commands must not be offered under an alias");
        assertTrue(script.contains("complete -F _no_such_module_for_test_complete"));
        assertTrue(script.contains("--help"));
    }

    @Test
    void moduleScriptListsModuleCommands() {
        String script = CompletionCommand.moduleCompletionScript("wheels", List.of("generate", "migrate"));

        assertTrue(script.contains("compgen -W \"generate migrate --help --version\""), script);
        assertTrue(script.contains("complete -F _wheels_complete -o default wheels"));
        assertFalse(script.contains("server"));
    }
}
