package org.lucee.lucli;

import java.io.PrintStream;

/**
 * Passes everything straight through to another stream and counts the bytes, so a caller
 * can tell whether anything was written.
 */
class CountingPrintStream extends PrintStream {

    private volatile long count;

    CountingPrintStream(PrintStream target) {
        super(target, true, target.charset());
    }

    long getCount() {
        return count;
    }

    @Override
    public void write(int b) {
        add(1);
        super.write(b);
    }

    @Override
    public void write(byte[] bytes, int offset, int length) {
        add(length);
        super.write(bytes, offset, length);
    }

    private synchronized void add(int length) {
        count += length;
    }
}
