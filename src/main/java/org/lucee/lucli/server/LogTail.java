package org.lucee.lucli.server;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Platform independent {@code tail -n} / {@code tail -f} for log files.
 *
 * <p>The last lines are found by reading backwards from the end of the file in
 * blocks, so only the requested tail is read, not the whole file. Bytes that are
 * not valid UTF-8 are replaced instead of failing.</p>
 */
final class LogTail {

    private static final int BLOCK_SIZE = 8192;

    private LogTail() {
    }

    /** The last {@code n} lines of the file. */
    static List<String> lastLines(Path file, int n) throws IOException {
        try (SeekableByteChannel ch = Files.newByteChannel(file, StandardOpenOption.READ)) {
            return lastLines(ch, ch.size(), n);
        }
    }

    /** The last {@code n} lines of the first {@code end} bytes of the channel. */
    static List<String> lastLines(SeekableByteChannel ch, long end, int n) throws IOException {
        List<String> result = new ArrayList<>();
        if (n <= 0 || end <= 0) {
            return result;
        }
        // A trailing newline terminates the last line; it does not start a new one.
        long scanEnd = end;
        if (byteAt(ch, end - 1) == '\n') {
            scanEnd = end - 1;
        }

        long start = 0;
        int newlines = 0;
        ByteBuffer buf = ByteBuffer.allocate(BLOCK_SIZE);
        long pos = scanEnd;
        outer:
        while (pos > 0) {
            int len = (int) Math.min(BLOCK_SIZE, pos);
            pos -= len;
            buf.clear().limit(len);
            readFully(ch, buf, pos);
            for (int i = len - 1; i >= 0; i--) {
                if (buf.get(i) == '\n') {
                    newlines++;
                    if (newlines == n) {
                        start = pos + i + 1;
                        break outer;
                    }
                }
            }
        }

        long size = scanEnd - start;
        if (size > Integer.MAX_VALUE - 8) {
            throw new IOException("Requested log tail is too large");
        }
        ByteBuffer tail = ByteBuffer.allocate((int) size);
        readFully(ch, tail, start);
        String text = new String(tail.array(), 0, tail.limit(), StandardCharsets.UTF_8);
        for (String line : text.split("\n", -1)) {
            result.add(stripCr(line));
        }
        return result;
    }

    /** Print the whole file line by line without loading it into memory. */
    static void printAll(Path file, PrintStream out) throws IOException {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(Files.newInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                out.println(line);
            }
        }
    }

    /**
     * Print lines appended to the file from {@code position} on, until
     * {@code keepRunning} returns false. When the file shrinks (truncated or
     * rotated and recreated) following restarts at its beginning; while the file
     * is missing (during rotation) it waits for it to come back.
     */
    static void follow(Path file, long position, PrintStream out, BooleanSupplier keepRunning, long pollMillis)
            throws IOException, InterruptedException {
        ByteArrayOutputStream pending = new ByteArrayOutputStream();
        ByteBuffer buf = ByteBuffer.allocate(BLOCK_SIZE);
        long pos = position;
        while (keepRunning.getAsBoolean()) {
            long size;
            try {
                size = Files.size(file);
            } catch (NoSuchFileException e) {
                Thread.sleep(pollMillis);
                continue;
            }
            if (size < pos) {
                flushPending(pending, out);
                pos = 0;
            }
            if (size > pos) {
                try (SeekableByteChannel ch = Files.newByteChannel(file, StandardOpenOption.READ)) {
                    ch.position(pos);
                    while (pos < size) {
                        buf.clear();
                        int read = ch.read(buf);
                        if (read <= 0) {
                            break;
                        }
                        pos += read;
                        emitLines(buf.array(), read, pending, out);
                    }
                } catch (NoSuchFileException e) {
                    // rotated away between size() and open; pick it up on the next poll
                }
                out.flush();
                continue;
            }
            Thread.sleep(pollMillis);
        }
        flushPending(pending, out);
    }

    /** Size of the file, used as the start position for {@link #follow}. */
    static long size(Path file) throws IOException {
        return Files.size(file);
    }

    private static void emitLines(byte[] data, int len, ByteArrayOutputStream pending, PrintStream out) {
        int lineStart = 0;
        for (int i = 0; i < len; i++) {
            if (data[i] == '\n') {
                pending.write(data, lineStart, i - lineStart);
                out.println(stripCr(new String(pending.toByteArray(), StandardCharsets.UTF_8)));
                pending.reset();
                lineStart = i + 1;
            }
        }
        if (lineStart < len) {
            pending.write(data, lineStart, len - lineStart);
        }
    }

    private static void flushPending(ByteArrayOutputStream pending, PrintStream out) {
        if (pending.size() > 0) {
            out.println(stripCr(new String(pending.toByteArray(), StandardCharsets.UTF_8)));
            pending.reset();
            out.flush();
        }
    }

    private static String stripCr(String line) {
        return line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
    }

    private static byte byteAt(SeekableByteChannel ch, long pos) throws IOException {
        ByteBuffer one = ByteBuffer.allocate(1);
        readFully(ch, one, pos);
        return one.get(0);
    }

    private static void readFully(SeekableByteChannel ch, ByteBuffer buf, long pos) throws IOException {
        ch.position(pos);
        while (buf.hasRemaining()) {
            if (ch.read(buf) < 0) {
                throw new IOException("Unexpected end of file while reading log");
            }
        }
        buf.flip();
    }
}
