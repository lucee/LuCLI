package org.lucee.lucli.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lucee.lucli.server.runtime.JettyBaseConfigGenerator;

/**
 * JMX JVM arguments: the endpoint follows the server's bind address
 * (loopback by default) and only leaves loopback with a password file.
 */
class JmxOptionsTest {

    @TempDir
    Path tempDir;

    private static LuceeServerConfig.ServerConfig config(String bindAddress) {
        LuceeServerConfig.ServerConfig config = new LuceeServerConfig.ServerConfig();
        config.name = "jmx-test";
        config.port = 8181;
        config.bindAddress = bindAddress;
        config.monitoring.enabled = true;
        config.monitoring.jmx.port = 9011;
        return config;
    }

    private static List<String> catalinaOpts(LuceeServerConfig.ServerConfig config) {
        try {
            return new LuceeServerManager().buildCatalinaOpts(config, null, null);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Test
    void defaultBindsJmxToLoopback() {
        List<String> opts = catalinaOpts(config(null));
        assertTrue(opts.contains("-Dcom.sun.management.jmxremote"));
        assertTrue(opts.contains("-Dcom.sun.management.jmxremote.port=9011"));
        assertTrue(opts.contains("-Dcom.sun.management.jmxremote.rmi.port=9011"));
        assertTrue(opts.contains("-Dcom.sun.management.jmxremote.host=127.0.0.1"), opts.toString());
        assertTrue(opts.contains("-Djava.rmi.server.hostname=127.0.0.1"), opts.toString());
        assertTrue(opts.contains("-Dcom.sun.management.jmxremote.authenticate=false"));
        assertNull(JmxOptions.notice(config(null)));
    }

    @Test
    void followsLoopbackBindAddress() {
        List<String> opts = catalinaOpts(config("127.0.0.2"));
        assertTrue(opts.contains("-Dcom.sun.management.jmxremote.host=127.0.0.2"), opts.toString());
    }

    @Test
    void allInterfacesWithoutPasswordFileStaysOnLoopback() {
        LuceeServerConfig.ServerConfig config = config("0.0.0.0");
        List<String> opts = catalinaOpts(config);
        assertTrue(opts.contains("-Dcom.sun.management.jmxremote.host=127.0.0.1"), opts.toString());
        assertTrue(opts.contains("-Dcom.sun.management.jmxremote.authenticate=false"));
        assertNotNull(JmxOptions.notice(config));
    }

    @Test
    void explicitNonLoopbackJmxHostWithoutPasswordFileStaysOnLoopback() {
        LuceeServerConfig.ServerConfig config = config(null);
        config.monitoring.jmx.host = "192.168.1.10";
        List<String> opts = catalinaOpts(config);
        assertTrue(opts.contains("-Dcom.sun.management.jmxremote.host=127.0.0.1"), opts.toString());
        assertFalse(opts.stream().anyMatch(o -> o.contains("192.168.1.10")), opts.toString());
    }

    @Test
    void nonLoopbackHostWithPasswordFileEnablesAuthentication() {
        LuceeServerConfig.ServerConfig config = config(null);
        config.monitoring.jmx.host = "192.168.1.10";
        config.monitoring.jmx.passwordFile = "/etc/lucee/jmx.password";
        config.monitoring.jmx.accessFile = "/etc/lucee/jmx.access";
        List<String> opts = catalinaOpts(config);
        assertTrue(opts.contains("-Dcom.sun.management.jmxremote.host=192.168.1.10"), opts.toString());
        assertTrue(opts.contains("-Djava.rmi.server.hostname=192.168.1.10"));
        assertTrue(opts.contains("-Dcom.sun.management.jmxremote.authenticate=true"));
        assertTrue(opts.contains("-Dcom.sun.management.jmxremote.password.file=/etc/lucee/jmx.password"));
        assertTrue(opts.contains("-Dcom.sun.management.jmxremote.access.file=/etc/lucee/jmx.access"));
        assertFalse(opts.contains("-Dcom.sun.management.jmxremote.authenticate=false"));
        assertNull(JmxOptions.notice(config));
    }

    @Test
    void wildcardWithPasswordFileUsesServerHostForRmiStub() {
        LuceeServerConfig.ServerConfig config = config("*");
        config.host = "dev.example.test";
        config.monitoring.jmx.passwordFile = "/etc/lucee/jmx.password";
        List<String> opts = catalinaOpts(config);
        assertTrue(opts.contains("-Dcom.sun.management.jmxremote.host=0.0.0.0"), opts.toString());
        assertTrue(opts.contains("-Djava.rmi.server.hostname=dev.example.test"), opts.toString());
    }

    @Test
    void disabledMonitoringAddsNothing() {
        LuceeServerConfig.ServerConfig config = config(null);
        config.monitoring.enabled = false;
        assertTrue(JmxOptions.build(config).isEmpty());
        assertFalse(catalinaOpts(config).stream().anyMatch(o -> o.contains("jmxremote")));
    }

    @Test
    void jettyJvmIniUsesTheSameArguments() throws Exception {
        LuceeServerConfig.ServerConfig config = config("0.0.0.0");
        Path jettyBase = tempDir.resolve("jetty-base");
        Files.createDirectories(jettyBase.resolve("start.d"));
        java.lang.reflect.Method m = JettyBaseConfigGenerator.class.getDeclaredMethod("generateJvmIni",
                Path.class, LuceeServerConfig.ServerConfig.class, Path.class);
        m.setAccessible(true);
        m.invoke(new JettyBaseConfigGenerator(), jettyBase, config, tempDir);
        String ini = Files.readString(jettyBase.resolve("start.d").resolve("jvm.ini"));
        for (String arg : JmxOptions.build(config)) {
            assertTrue(ini.contains(arg + "\n"), "jvm.ini should contain " + arg + "\n" + ini);
        }
        assertTrue(ini.contains("-Dcom.sun.management.jmxremote.host=127.0.0.1\n"), ini);
    }

    @Test
    void loopbackDetection() {
        assertTrue(JmxOptions.isLoopback("127.0.0.1"));
        assertTrue(JmxOptions.isLoopback("localhost"));
        assertTrue(JmxOptions.isLoopback("::1"));
        assertFalse(JmxOptions.isLoopback("0.0.0.0"));
        assertFalse(JmxOptions.isLoopback("10.0.0.1"));
        assertEquals("127.0.0.1", JmxOptions.effectiveHost(config("10.0.0.1")));
    }
}
