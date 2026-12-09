package org.lucee.lucli.cli.commands;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Language Server Protocol base framing ({@code Content-Length} header, blank
 * line, body). {@code Content-Length} is the number of bytes of the UTF-8
 * encoded body, so headers are parsed as ASCII from the raw stream and the body
 * is read as bytes and only then decoded.
 */
final class LspFraming {

    private static final String CONTENT_LENGTH = "content-length:";

    private LspFraming() {
    }

    /**
     * Reads one message.
     *
     * @return the decoded body, or {@code null} when the stream ends before a
     *         message or no positive {@code Content-Length} was sent
     * @throws IOException on an invalid {@code Content-Length} or a body cut short
     */
    static String readMessage(InputStream in) throws IOException {
        int contentLength = -1;
        boolean sawHeader = false;
        String line;
        while ((line = readHeaderLine(in)) != null && !line.isEmpty()) {
            sawHeader = true;
            String header = line.trim();
            if (header.toLowerCase(Locale.ROOT).startsWith(CONTENT_LENGTH)) {
                String value = header.substring(CONTENT_LENGTH.length()).trim();
                try {
                    contentLength = Integer.parseInt(value);
                } catch (NumberFormatException nfe) {
                    throw new IOException("Invalid Content-Length header: " + header);
                }
            }
        }
        if (!sawHeader || contentLength <= 0) {
            return null;
        }
        byte[] body = in.readNBytes(contentLength);
        if (body.length < contentLength) {
            throw new EOFException("Connection closed after " + body.length + " of " + contentLength + " bytes");
        }
        return new String(body, StandardCharsets.UTF_8);
    }

    /** Writes one message with {@code Content-Length} set to the UTF-8 byte length of the body. */
    static void writeMessage(OutputStream out, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        out.write(("Content-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    /** Reads an ASCII header line ending in CRLF (or LF); {@code null} at end of stream. */
    private static String readHeaderLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(64);
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') {
                break;
            }
            buf.write(b);
        }
        if (b == -1 && buf.size() == 0) {
            return null;
        }
        String line = buf.toString(StandardCharsets.US_ASCII);
        return line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
    }
}
