package org.lucee.lucli.cli.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

class LspFramingTest {

    private static byte[] frame(String json) {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        byte[] header = ("Content-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
        byte[] all = new byte[header.length + body.length];
        System.arraycopy(header, 0, all, 0, header.length);
        System.arraycopy(body, 0, all, header.length, body.length);
        return all;
    }

    @Test
    void readsMultiByteBodyAndNextMessageOnSameStream() throws IOException {
        String first = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"textDocument/didOpen\",\"params\":{\"uri\":\"file:///tmp/Gr\u00fc\u00dfe.cfm\",\"text\":\"// \u65e5\u672c\u8a9e \ud83d\ude00\"}}";
        String second = "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"shutdown\"}";
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        wire.writeBytes(frame(first));
        wire.writeBytes(frame(second));

        InputStream in = new ByteArrayInputStream(wire.toByteArray());
        assertEquals(first, LspFraming.readMessage(in));
        assertEquals(second, LspFraming.readMessage(in));
        assertNull(LspFraming.readMessage(in), "end of stream");
    }

    @Test
    void acceptsExtraHeadersAndCaseInsensitiveName() throws IOException {
        String json = "{\"a\":\"\u00fc\"}";
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        String headers = "content-type: application/vscode-jsonrpc; charset=utf-8\r\ncontent-length: " + body.length + "\r\n\r\n";
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        wire.writeBytes(headers.getBytes(StandardCharsets.US_ASCII));
        wire.writeBytes(body);
        assertEquals(json, LspFraming.readMessage(new ByteArrayInputStream(wire.toByteArray())));
    }

    @Test
    void writesContentLengthAsUtf8ByteCount() throws IOException {
        String json = "{\"result\":\"\u00fc\u00f6\u00e4 \u65e5\u672c \ud83d\ude00\"}";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        LspFraming.writeMessage(out, json);

        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        byte[] written = out.toByteArray();
        String expectedHeader = "Content-Length: " + body.length + "\r\n\r\n";
        assertEquals(expectedHeader, new String(written, 0, expectedHeader.length(), StandardCharsets.US_ASCII));
        assertEquals(written.length, expectedHeader.length() + body.length);

        // round trip through the reader
        assertEquals(json, LspFraming.readMessage(new ByteArrayInputStream(written)));
    }

    @Test
    void truncatedBodyIsReportedNotReturned() {
        byte[] full = frame("{\"x\":\"\u00fc\u00fc\u00fc\"}");
        byte[] cut = java.util.Arrays.copyOf(full, full.length - 2);
        assertThrows(IOException.class, () -> LspFraming.readMessage(new ByteArrayInputStream(cut)));
    }

    @Test
    void invalidContentLengthIsRejected() {
        byte[] wire = "Content-Length: abc\r\n\r\n{}".getBytes(StandardCharsets.US_ASCII);
        assertThrows(IOException.class, () -> LspFraming.readMessage(new ByteArrayInputStream(wire)));
    }

    @Test
    void missingContentLengthEndsSession() throws IOException {
        byte[] wire = "X-Other: 1\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
        assertNull(LspFraming.readMessage(new ByteArrayInputStream(wire)));
    }
}
