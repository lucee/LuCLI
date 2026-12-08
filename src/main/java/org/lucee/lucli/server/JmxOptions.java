package org.lucee.lucli.server;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Builds the JVM system properties for the server's JMX endpoint
 * ({@code monitoring.enabled=true}).
 *
 * <p>The endpoint (RMI registry and connector on the same port) is bound to
 * {@code monitoring.jmx.host}, or to the server's {@code bindAddress} when no
 * JMX host is set, so it is loopback-only by default like the HTTP connector.
 * A non-loopback JMX host is only used together with
 * {@code monitoring.jmx.passwordFile} (JMX authentication); without it the
 * endpoint stays on {@value LuceeServerConfig#DEFAULT_BIND_ADDRESS}.</p>
 */
public final class JmxOptions {

    private JmxOptions() {
    }

    /** JVM arguments for JMX, or an empty list when monitoring is disabled. */
    public static List<String> build(LuceeServerConfig.ServerConfig config) {
        if (!isEnabled(config)) {
            return Collections.emptyList();
        }
        LuceeServerConfig.JmxConfig jmx = config.monitoring.jmx;
        boolean authenticate = hasAuthentication(jmx);
        String host = effectiveHost(config);

        List<String> opts = new ArrayList<>(10);
        opts.add("-Dcom.sun.management.jmxremote");
        opts.add("-Dcom.sun.management.jmxremote.port=" + jmx.port);
        opts.add("-Dcom.sun.management.jmxremote.rmi.port=" + jmx.port);
        opts.add("-Dcom.sun.management.jmxremote.host=" + host);
        opts.add("-Djava.rmi.server.hostname=" + rmiHostname(config, host));
        opts.add("-Dcom.sun.management.jmxremote.authenticate=" + authenticate);
        if (authenticate) {
            opts.add("-Dcom.sun.management.jmxremote.password.file=" + jmx.passwordFile.trim());
            if (notBlank(jmx.accessFile)) {
                opts.add("-Dcom.sun.management.jmxremote.access.file=" + jmx.accessFile.trim());
            }
        }
        opts.add("-Dcom.sun.management.jmxremote.ssl=false");
        return opts;
    }

    /**
     * The address the JMX endpoint listens on: {@code monitoring.jmx.host}, else
     * the server's bind address, falling back to loopback when that address is
     * not loopback and no JMX password file is configured.
     */
    public static String effectiveHost(LuceeServerConfig.ServerConfig config) {
        String requested = requestedHost(config);
        if (isLoopback(requested)) {
            return requested;
        }
        LuceeServerConfig.JmxConfig jmx = config != null && config.monitoring != null ? config.monitoring.jmx : null;
        if (!hasAuthentication(jmx)) {
            return LuceeServerConfig.DEFAULT_BIND_ADDRESS;
        }
        return isWildcard(requested) ? "0.0.0.0" : requested;
    }

    /**
     * A message to show when the requested JMX host was replaced with loopback
     * because no password file is configured, otherwise {@code null}.
     */
    public static String notice(LuceeServerConfig.ServerConfig config) {
        if (!isEnabled(config)) {
            return null;
        }
        String requested = requestedHost(config);
        if (isLoopback(requested) || hasAuthentication(config.monitoring.jmx)) {
            return null;
        }
        return "JMX listens on " + LuceeServerConfig.DEFAULT_BIND_ADDRESS + ":" + config.monitoring.jmx.port
                + " only. To open it on " + requested
                + ", set monitoring.jmx.passwordFile (and optionally monitoring.jmx.accessFile) in lucee.json.";
    }

    static boolean isLoopback(String host) {
        if (host == null) {
            return false;
        }
        String h = host.trim().toLowerCase(Locale.ROOT);
        return h.equals("localhost") || h.startsWith("127.") || h.equals("::1") || h.equals("[::1]");
    }

    private static boolean isEnabled(LuceeServerConfig.ServerConfig config) {
        return config != null && config.monitoring != null && config.monitoring.enabled && config.monitoring.jmx != null;
    }

    private static String requestedHost(LuceeServerConfig.ServerConfig config) {
        LuceeServerConfig.JmxConfig jmx = config != null && config.monitoring != null ? config.monitoring.jmx : null;
        if (jmx != null && notBlank(jmx.host)) {
            return jmx.host.trim();
        }
        return LuceeServerConfig.getEffectiveBindAddress(config);
    }

    private static String rmiHostname(LuceeServerConfig.ServerConfig config, String host) {
        if (isWildcard(host)) {
            // Clients need a concrete name in the RMI stub, not the wildcard.
            return LuceeServerConfig.getEffectiveHost(config);
        }
        return host;
    }

    private static boolean hasAuthentication(LuceeServerConfig.JmxConfig jmx) {
        return jmx != null && notBlank(jmx.passwordFile);
    }

    private static boolean isWildcard(String host) {
        return "0.0.0.0".equals(host) || "::".equals(host) || "[::]".equals(host) || "*".equals(host);
    }

    private static boolean notBlank(String s) {
        return s != null && !s.trim().isEmpty();
    }
}
