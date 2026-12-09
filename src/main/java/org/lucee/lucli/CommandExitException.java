package org.lucee.lucli;

/**
 * Ends the current command with an exit code, in place of {@code System.exit}.
 *
 * <p>Only {@link LuCLI#main(String[])} terminates the JVM. Commands throw this
 * instead, so in-process callers (the daemon, the interactive terminal, MCP,
 * tests) get the exit code back and keep running.</p>
 *
 * <p>It extends {@link Error} on purpose: like {@code System.exit}, it must not
 * be swallowed by the many {@code catch (Exception e)} blocks between the
 * failing check and the command entry point. It is caught by
 * {@link org.lucee.lucli.cli.LuCLIExecutionStrategy} and
 * {@link LuCLI#executeInProcess(String[])}. It carries no stack trace, as the
 * message has already been printed by the code that throws it.</p>
 */
public class CommandExitException extends Error {

    private static final long serialVersionUID = 1L;

    private final int exitCode;

    public CommandExitException(int exitCode) {
        super("exit " + exitCode, null, false, false);
        this.exitCode = exitCode;
    }

    public int getExitCode() {
        return exitCode;
    }
}
