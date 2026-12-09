package org.lucee.lucli.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

import org.lucee.lucli.CommandExitException;
import org.lucee.lucli.StringOutput;

/**
 * Handles server log operations - viewing different types of logs with optional follow functionality
 */
public class LogCommand {
    
    public enum LogType {
        TOMCAT("tomcat", "Tomcat server logs"),
        SERVER("server", "Lucee server logs"),
        WEB("web", "Lucee web application logs");
        
        private final String name;
        private final String description;
        
        LogType(String name, String description) {
            this.name = name;
            this.description = description;
        }
        
        public String getName() { return name; }
        public String getDescription() { return description; }
        
        public static LogType fromString(String name) {
            for (LogType type : values()) {
                if (type.name.equalsIgnoreCase(name)) {
                    return type;
                }
            }
            return null;
        }
    }
    
    /**
     * Execute the log command with the given arguments
     */
    public static void executeLog(String[] args) {
        LogOptions options = parseArguments(args);
        
        if (options.showHelp) {
            showHelp();
            return;
        }
        
        try {
            Path currentDir = Paths.get(System.getProperty("user.dir"));
            LuceeServerManager serverManager = new LuceeServerManager();
            
            // Get the server instance for the current directory
            LuceeServerManager.ServerInstance serverInstance = serverManager.getRunningServer(currentDir);
            if (serverInstance == null) {
                System.err.println("No running server found for the current directory.");
                System.err.println("Use 'lucli server start' to start a server first.");
                throw new CommandExitException(1);
            }
            
            // Get the log file path based on the type and log name
            Path logFile = getLogFile(serverInstance.getServerDir(), options);
            
            if (!Files.exists(logFile)) {
                System.err.println("Log file not found: " + logFile);
                if (options.logType == LogType.WEB) {
                    System.err.println("Web logs may not exist until the web context is initialized.");
                    System.err.println("Try accessing your application first to generate web logs.");
                }
                throw new CommandExitException(1);
            }
            
            // Display the log
            if (options.follow) {
                followLog(logFile, options.lines);
            } else {
                displayLog(logFile, options.lines);
            }
            
        } catch (Exception e) {
            System.err.println("Error accessing server logs: " + e.getMessage());
            throw new CommandExitException(1);
        }
    }
    
    /**
     * Get the appropriate log file based on type and options
     */
    private static Path getLogFile(Path serverDir, LogOptions options) {
        switch (options.logType) {
            case TOMCAT:
                return getTomcatLogFile(serverDir, options.logName);
            case SERVER:
                return getServerLogFile(serverDir, options.logName);
            case WEB:
                return getWebLogFile(serverDir, options.logName);
            default:
                throw new IllegalArgumentException("Unknown log type: " + options.logType);
        }
    }
    
    /**
     * Get Tomcat log file
     */
    private static Path getTomcatLogFile(Path serverDir, String logName) {
        Path logsDir = serverDir.resolve("logs");
        
        if (logName != null) {
            // Specific log file requested
            Path specificLog = logsDir.resolve(logName);
            if (Files.exists(specificLog)) {
                return specificLog;
            }
            // Try with .log extension
            specificLog = logsDir.resolve(logName + ".log");
            if (Files.exists(specificLog)) {
                return specificLog;
            }
        }
        
        // Default to catalina log with current date
        String today = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd"));
        Path catalinaLog = logsDir.resolve("catalina." + today + ".log");
        if (Files.exists(catalinaLog)) {
            return catalinaLog;
        }
        
        // Fallback to server.err
        return logsDir.resolve("server.err");
    }
    
    /**
     * Get Lucee server log file
     */
    private static Path getServerLogFile(Path serverDir, String logName) {
        Path serverLogsDir = serverDir.resolve("lucee-server/context/logs");
        
        if (logName != null) {
            Path specificLog = serverLogsDir.resolve(logName);
            if (Files.exists(specificLog)) {
                return specificLog;
            }
            // Try with .log extension
            specificLog = serverLogsDir.resolve(logName + ".log");
            if (Files.exists(specificLog)) {
                return specificLog;
            }
        }
        
        // Default to application.log
        Path appLog = serverLogsDir.resolve("application.log");
        if (Files.exists(appLog)) {
            return appLog;
        }
        
        // Fallback to out.log which usually has content
        return serverLogsDir.resolve("out.log");
    }
    
    /**
     * Get Lucee web log file
     */
    private static Path getWebLogFile(Path serverDir, String logName) {
        // Check if lucee-web/logs exists (our new configuration)
        Path webLogsDir = serverDir.resolve("lucee-web/logs");
        
        // If it doesn't exist, web context hasn't been initialized yet
        if (!Files.exists(webLogsDir)) {
            // Return a path that will trigger the "not found" message
            return webLogsDir.resolve("application.log");
        }
        
        if (logName != null) {
            Path specificLog = webLogsDir.resolve(logName);
            if (Files.exists(specificLog)) {
                return specificLog;
            }
            // Try with .log extension
            specificLog = webLogsDir.resolve(logName + ".log");
            if (Files.exists(specificLog)) {
                return specificLog;
            }
        }
        
        // Default to application.log
        return webLogsDir.resolve("application.log");
    }
    
    /**
     * Display the last {@code lines} lines of the log, or the whole log when
     * {@code lines} is not positive. Implemented in Java, so it works the same on
     * all platforms and only reads the requested tail of large logs.
     */
    private static void displayLog(Path logFile, int lines) throws IOException {
        if (lines > 0) {
            for (String line : LogTail.lastLines(logFile, lines)) {
                System.out.println(line);
            }
        } else {
            LogTail.printAll(logFile, System.out);
        }
    }
    
    /**
     * Follow log file (like tail -f), in Java so it also works on Windows.
     */
    private static void followLog(Path logFile, int initialLines) {
        try {
            long start;
            try (java.nio.channels.SeekableByteChannel ch = Files.newByteChannel(logFile)) {
                start = ch.size();
                if (initialLines > 0) {
                    for (String line : LogTail.lastLines(ch, start, initialLines)) {
                        System.out.println(line);
                    }
                }
            }
            System.out.flush();

            java.util.concurrent.atomic.AtomicBoolean running = new java.util.concurrent.atomic.AtomicBoolean(true);
            Thread follower = Thread.currentThread();
            // Handle Ctrl-C to stop following
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                running.set(false);
                follower.interrupt();
                System.out.println("\nStopped following log file.");
            }));

            LogTail.follow(logFile, start, System.out, running::get, 250L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            System.err.println("Error following log file: " + e.getMessage());
        }
    }
    
    /**
     * Parse command line arguments
     */
    private static LogOptions parseArguments(String[] args) {
        LogOptions options = new LogOptions();
        
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            
            switch (arg) {
                case "--help":
                case "-h":
                    options.showHelp = true;
                    break;
                    
                case "--follow":
                case "-f":
                    options.follow = true;
                    break;
                    
                case "--type":
                case "-t":
                    if (i + 1 < args.length) {
                        LogType type = LogType.fromString(args[++i]);
                        if (type == null) {
                            System.err.println("Invalid log type: " + args[i]);
                            System.err.println("Valid types are: tomcat, server, web");
                            throw new CommandExitException(1);
                        }
                        options.logType = type;
                    }
                    break;
                    
                case "--log-name":
                case "-l":
                    if (i + 1 < args.length) {
                        options.logName = args[++i];
                    }
                    break;
                    
                case "--lines":
                case "-n":
                    if (i + 1 < args.length) {
                        try {
                            options.lines = Integer.parseInt(args[++i]);
                        } catch (NumberFormatException e) {
                            System.err.println("Invalid number of lines: " + args[i]);
                            throw new CommandExitException(1);
                        }
                    }
                    break;
                    
                default:
                    // If it's not a flag, treat it as log name if none specified
                    if (!arg.startsWith("-") && options.logName == null) {
                        options.logName = arg;
                    }
            }
        }
        
        return options;
    }
    
    /**
     * Show help for the log command
     */
    private static void showHelp() {
        System.out.println(StringOutput.loadText("/text/log-help.txt"));
    }
    
    /**
     * Options for log command
     */
    private static class LogOptions {
        LogType logType = LogType.TOMCAT;
        String logName = null;
        boolean follow = false;
        int lines = 50;
        boolean showHelp = false;
    }
}
