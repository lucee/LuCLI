package org.lucee.lucli.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Java implementation of {@code server log -n} and {@code --follow} (#202).
 */
class LogTailTest {

    @TempDir
    Path tempDir;

    @Test
    void lastLinesReturnsTheRequestedTail() throws Exception {
        Path log = tempDir.resolve("a.log");
        Files.writeString(log, "one\ntwo\nthree\nfour\n");

        assertEquals(List.of("three", "four"), LogTail.lastLines(log, 2));
        assertEquals(List.of("one", "two", "three", "four"), LogTail.lastLines(log, 10));
        assertEquals(List.of(), LogTail.lastLines(log, 0));
    }

    @Test
    void lastLinesHandlesMissingTrailingNewlineCrLfAndEmptyFiles() throws Exception {
        Path log = tempDir.resolve("b.log");
        Files.writeString(log, "one\r\ntwo\r\nthree");
        assertEquals(List.of("two", "three"), LogTail.lastLines(log, 2));

        Path empty = tempDir.resolve("empty.log");
        Files.writeString(empty, "");
        assertEquals(List.of(), LogTail.lastLines(empty, 5));
    }

    @Test
    void lastLinesToleratesInvalidUtf8() throws Exception {
        Path log = tempDir.resolve("c.log");
        Files.write(log, new byte[] { 'o', 'k', '\n', (byte) 0xff, (byte) 0xfe, 'x', '\n' });
        List<String> lines = LogTail.lastLines(log, 1);
        assertEquals(1, lines.size());
        assertTrue(lines.get(0).endsWith("x"));
    }

    @Test
    void lastLinesOnALargeLogReadsOnlyTheTail() throws Exception {
        Path log = tempDir.resolve("big.log");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 200_000; i++) {
            sb.append("line ").append(i).append('\n');
        }
        Files.writeString(log, sb.toString());

        CountingChannel ch = new CountingChannel(Files.newByteChannel(log, StandardOpenOption.READ));
        try (ch) {
            List<String> tail = LogTail.lastLines(ch, ch.size(), 3);
            assertEquals(List.of("line 199997", "line 199998", "line 199999"), tail);
        }
        assertTrue(ch.bytesRead < 64 * 1024, "only the tail is read, not " + ch.bytesRead + " bytes");
    }

    @Test
    void followPrintsAppendedLinesAndRestartsAfterTruncation() throws Exception {
        Path log = tempDir.resolve("follow.log");
        Files.writeString(log, "old line\n");
        long start = Files.size(log);

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);
        AtomicBoolean running = new AtomicBoolean(true);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread t = new Thread(() -> {
            try {
                LogTail.follow(log, start, out, running::get, 20L);
            } catch (Throwable e) {
                failure.set(e);
            }
        });
        t.start();
        try {
            Files.writeString(log, "first\nsec", StandardOpenOption.APPEND);
            Files.writeString(log, "ond\n", StandardOpenOption.APPEND);
            waitFor(bytes, "second");

            // Truncate (e.g. log rotation with copytruncate) and write new content
            Files.writeString(log, "after truncate\n", StandardOpenOption.TRUNCATE_EXISTING);
            waitFor(bytes, "after truncate");
        } finally {
            running.set(false);
            t.join(5000);
        }

        List<String> lines = new ArrayList<>(List.of(
            bytes.toString(StandardCharsets.UTF_8).split("\\R")));
        assertEquals(List.of("first", "second", "after truncate"), lines);
        assertEquals(null, failure.get());
    }

    private static void waitFor(ByteArrayOutputStream bytes, String text) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 10_000;
        while (!bytes.toString(StandardCharsets.UTF_8).contains(text)) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("timed out waiting for '" + text + "', got: " + bytes);
            }
            Thread.sleep(10);
        }
    }

    /** Wraps a channel and counts the bytes read from it. */
    private static final class CountingChannel implements SeekableByteChannel {
        private final SeekableByteChannel delegate;
        long bytesRead;

        CountingChannel(SeekableByteChannel delegate) {
            this.delegate = delegate;
        }

        @Override
        public int read(java.nio.ByteBuffer dst) throws IOException {
            int n = delegate.read(dst);
            if (n > 0) {
                bytesRead += n;
            }
            return n;
        }

        @Override
        public int write(java.nio.ByteBuffer src) throws IOException {
            return delegate.write(src);
        }

        @Override
        public long position() throws IOException {
            return delegate.position();
        }

        @Override
        public SeekableByteChannel position(long newPosition) throws IOException {
            delegate.position(newPosition);
            return this;
        }

        @Override
        public long size() throws IOException {
            return delegate.size();
        }

        @Override
        public SeekableByteChannel truncate(long size) throws IOException {
            delegate.truncate(size);
            return this;
        }

        @Override
        public boolean isOpen() {
            return delegate.isOpen();
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }
    }
}
