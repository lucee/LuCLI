package org.lucee.lucli.cli.commands;

import java.util.concurrent.Callable;
import java.util.regex.Pattern;

import org.lucee.lucli.LuCLI;
import org.lucee.lucli.LuceeScriptEngine;
import org.lucee.lucli.Timer;

import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;
import picocli.CommandLine.Model.CommandSpec;

/**
 * CFML command for executing CFML expressions directly from command line
 */
@Command(
    name = "cfml",
    description = "Execute CFML expressions or code",
    footer = {
        "",
        "Examples:",
        "  lucli cfml 'now()'                    # Execute CFML expression",
        "  lucli cfml 'writeDump(server.lucee)'  # Dump server information",
        "  lucli cfml '1 + 2'                    # Simple expression",
        "  lucli cfml 'arrayNew(1)'              # Create array"
    }
)
public class CfmlCommand implements Callable<Object> {

    private static final Pattern OUTPUT_CALL = Pattern.compile(
        "[\\s(]*(writeOutput|echo|systemOutput|writeDump|dump)\\s*\\(", Pattern.CASE_INSENSITIVE);

    @Spec
    CommandSpec spec;

    // These are now in the root
    // @Option(names = {"-v", "--verbose"}, description = "Enable verbose output")
    // private boolean verbose = false;

    // @Option(names = {"-d", "--debug"}, description = "Enable debug output")
    // private boolean debug = false;

    // @Option(names = {"-t", "--timing"}, description = "Enable timing output")
    // private boolean timing = false;
    @Parameters(
        paramLabel = "EXPRESSION", 
        description = "CFML expression or code to execute",
        arity = "1..*"
    )
    private String[] cfmlParts;


    public Object call() throws Exception {
      
        // Initialize timing if requested
        Timer.start("CFML Command Execution");
        Object result = null;
        try {
            if (cfmlParts == null || cfmlParts.length == 0) {
                System.err.println("Error: cfml command requires an expression. Example: cfml now()");
                return 1;
            }

            // Join all parts into a single CFML expression
            String cfmlCode = String.join(" ", cfmlParts);
            LuceeScriptEngine engine = LuceeScriptEngine.getInstance();
            long outputBefore = engine.getOutputCount();
            LuceeScriptEngine.UserCodeResult evaluated = engine.runUserCode(cfmlCode);
            result = evaluated.value();
            boolean hasOutput = engine.getOutputCount() != outputBefore;

            // Print what an expression evaluates to, unless the code wrote its own output.
            // Statements and plain assignments (x=5) never print a result.
            if (evaluated.expression() && result != null && !hasOutput && !isOutputCall(cfmlCode, result)) {
                System.out.println(engine.formatResult(result));
            }
        } 
        catch (Exception e) {
            System.err.println("Error in cfml command: " + e.getMessage());
            LuCLI.debugStack(e);
            return 1;
        }
        finally {
            Timer.stop("CFML Command Execution");
        }
        // Explicitly set the execution result so picocli.getExecutionResult() returns it
        if (spec != null && spec.commandLine() != null) {
            spec.commandLine().setExecutionResult(result);
        }
        return result;
    }

    /** An output function returns true even when it wrote nothing, as in {@code writeOutput("")}. */
    private static boolean isOutputCall(String cfmlCode, Object result) {
        return Boolean.TRUE.equals(result) && OUTPUT_CALL.matcher(cfmlCode).lookingAt();
    }

}