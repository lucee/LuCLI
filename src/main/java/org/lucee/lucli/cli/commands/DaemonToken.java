package org.lucee.lucli.cli.commands;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

import org.lucee.lucli.server.TomcatConfigSupport;

/**
 * Per-session token for {@code lucli daemon} (JSON mode).
 *
 * <p>When the daemon starts it writes a random token to
 * {@code <LUCLI_HOME>/daemon/daemon-<port>.token}, readable only by the
 * current user. Every request must carry that token in its {@code token}
 * field; the built-in client ({@code lucli daemon --client}) reads it from the
 * same file.</p>
 */
final class DaemonToken {

    private static final SecureRandom RANDOM = new SecureRandom();

    private DaemonToken() {
    }

    /** Token file for a daemon on the given port under the active LuCLI home. */
    static Path tokenFile(int port) {
        return TomcatConfigSupport.getLucliHome().resolve("daemon").resolve("daemon-" + port + ".token");
    }

    /** Generates a new token and writes it to {@code file} with owner-only permissions. */
    static String create(Path file) throws IOException {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = HexFormat.of().formatHex(bytes);

        Path dir = file.toAbsolutePath().getParent();
        Files.createDirectories(dir);
        restrictToOwner(dir, true);

        Files.deleteIfExists(file);
        if (isPosix()) {
            Files.createFile(file, PosixFilePermissions.asFileAttribute(
                    EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)));
        } else {
            Files.createFile(file);
            restrictToOwner(file, false);
        }
        Files.writeString(file, token, StandardCharsets.US_ASCII);
        return token;
    }

    /** Reads the token from {@code file}, or returns {@code null} when there is none. */
    static String read(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            return null;
        }
        String token = Files.readString(file, StandardCharsets.US_ASCII).trim();
        return token.isEmpty() ? null : token;
    }

    /** Constant-time comparison of the expected and the presented token. */
    static boolean matches(String expected, String presented) {
        if (expected == null || presented == null) {
            return false;
        }
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),
                presented.getBytes(StandardCharsets.US_ASCII));
    }

    private static boolean isPosix() {
        return FileSystems.getDefault().supportedFileAttributeViews().contains("posix");
    }

    private static void restrictToOwner(Path path, boolean directory) throws IOException {
        if (isPosix()) {
            Set<PosixFilePermission> perms = directory
                    ? EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE)
                    : EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);
            Files.setPosixFilePermissions(path, perms);
            return;
        }
        AclFileAttributeView acl = Files.getFileAttributeView(path, AclFileAttributeView.class);
        if (acl == null) {
            return; // no ACL support: leave the platform defaults in place
        }
        UserPrincipal owner = Files.getOwner(path);
        AclEntry ownerOnly = AclEntry.newBuilder()
                .setType(AclEntryType.ALLOW)
                .setPrincipal(owner)
                .setPermissions(EnumSet.allOf(AclEntryPermission.class))
                .build();
        acl.setAcl(List.of(ownerOnly));
    }
}
