package app.wordlens.reader;

import java.io.IOException;
import java.io.InputStream;

/** Enforce byte limits before the UTF-8 decoder or readLine can allocate a large string. */
final class BoundedEvents extends InputStream {
    private final InputStream source;
    private final IOException overflow;
    private final int lineLimit;
    private int remaining, lineBytes;

    BoundedEvents(InputStream source, int limit, int lineLimit, IOException overflow) {
        this.source = source;
        this.remaining = limit;
        this.lineLimit = lineLimit;
        this.overflow = overflow;
    }

    private void count(int value) throws IOException {
        if (--remaining < 0) throw overflow;
        if (value == '\r' || value == '\n') lineBytes = 0;
        else if (++lineBytes > lineLimit) throw overflow;
    }

    @Override public int read() throws IOException {
        int value = source.read();
        if (value != -1) count(value);
        return value;
    }

    @Override public int read(byte[] bytes, int offset, int length) throws IOException {
        int count = source.read(bytes, offset, Math.min(length, remaining + 1));
        for (int i = 0; i < count; i++) count(bytes[offset + i]);
        return count;
    }

    @Override public void close() throws IOException { source.close(); }
}
