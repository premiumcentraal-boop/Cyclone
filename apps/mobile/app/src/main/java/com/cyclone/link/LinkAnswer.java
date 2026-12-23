package com.cyclone.link;

/** One answer line, with raw bytes behind it when a PC asked for a piece of something large. */
public final class LinkAnswer {
    public final String line;
    public final byte[] raw;

    public LinkAnswer(String line) {
        this(line, null);
    }

    public LinkAnswer(String line, byte[] raw) {
        this.line = line;
        this.raw = raw;
    }
}
