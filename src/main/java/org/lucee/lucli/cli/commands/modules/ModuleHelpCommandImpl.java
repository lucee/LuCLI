package org.lucee.lucli.cli.commands.modules;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;

import org.lucee.lucli.LuceeScriptEngine;
import org.lucee.lucli.modules.ModuleCommand;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * Shows a module's help, the same output as {@code lucli <module> --help}
 * (or {@code lucli <module> <command> --help} with {@code --command}).
 */
@Command(
    name = "help",
    description = "Show help for a module",
    mixinStandardHelpOptions = true
)
public class ModuleHelpCommandImpl  implements Callable<Integer>{

    @Option(
        names = {"-m", "--module"},
        description = "Name of the module to show help for",
        required = true
    )
    String moduleName;
    @Option(
        names = {"-c", "--command"},
        description = "Name of the command to show help for",
        required = false
    )
    String commandName = null;

    @Override
    public Integer call() throws Exception {
        String name = moduleName == null ? "" : moduleName.trim();
        if (name.isEmpty()) {
            System.err.println("Module name is required.");
            return 1;
        }
        if (!org.lucee.lucli.paths.LucliPaths.isSafeChildName(name)) {
            System.err.println("Invalid module name '" + name + "'.");
            return 1;
        }
        Path moduleFile = ModuleCommand.getModulesDirectory().resolve(name).resolve("Module.cfc");
        if (!Files.isRegularFile(moduleFile)) {
            System.err.println("Module '" + name + "' not found.");
            return 1;
        }

        String[] args = (commandName != null && !commandName.trim().isEmpty())
            ? new String[]{"showHelp", commandName.trim()}
            : new String[]{"showHelp"};
        LuceeScriptEngine.getInstance().executeModule(name, args);
        return 0;
    }
}
