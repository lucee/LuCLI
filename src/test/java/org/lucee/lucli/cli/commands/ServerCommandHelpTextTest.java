package org.lucee.lucli.cli.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.lucee.lucli.server.LogCommand;

import picocli.CommandLine;
import picocli.CommandLine.Model.CommandSpec;

class ServerCommandHelpTextTest {

    private static CommandSpec sub(String name) {
        return new CommandLine(new ServerCommand()).getSubcommands().get(name).getCommandSpec();
    }

    @Test
    void restartDescriptionDescribesRestart() {
        assertEquals("Restart a Lucee server instance", sub("restart").usageMessage().description()[0]);
    }

    @Test
    void logTypeOptionListsTheAcceptedLogTypes() {
        String description = String.join(" ", sub("log").findOption("--type").description());
        for (LogCommand.LogType type : LogCommand.LogType.values()) {
            assertTrue(description.contains(type.getName()),
                "--type description should list '" + type.getName() + "': " + description);
        }
        assertTrue(!description.contains("access") && !description.contains("error"),
            "--type description lists values that are not accepted: " + description);
    }
}
