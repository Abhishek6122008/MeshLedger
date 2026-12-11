package com.meshledger.blocklist;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * Gratis's Bloom filter, bit for bit, in plain Java: the same sizing, the same two hashes (FNV-1a then SplitMix64,
 * combined Kirsch-Mitzenmacher style) and the same dump format as Gratis's BF.SCANDUMP. So a filter Gratis builds can
 * be read here, or on a phone, with no Gratis at hand, and one built here answers exactly as Gratis would.
 *
 * As bytes ({@link #toBytes}, {@link #fromBytes}) it is the dump's chunks joined: the 40-byte header (magic
 * {@code GBF1}, error rate, capacity, bits, hashes, items added), then the bit array as big-endian longs.
 */
public final class GratisBloom {

    static final int MAGIC = 0x47424631;
    static final int HEADER_BYTES = 40;

    final double errorRate;
    final long capacity;
    final long bits;
    final int hashes;
    private final long[] words;
    private long added;

    public GratisBloom(double errorRate, long capacity) {
        if (!(errorRate > 0 && errorRate < 1) || capacity <= 0) throw new IllegalArgumentException("bad error rate or capacity");
        this.errorRate = errorRate;
        this.capacity = capacity;
        double ln2 = Math.log(2);
        this.bits = Math.max(64, (long) Math.ceil(-capacity * Math.log(errorRate) / (ln2 * ln2)));
        this.hashes = Math.max(1, (int) Math.round((double) bits / capacity * ln2));
        this.words = new long[(int) ((bits + 63) / 64)];
    }

    private GratisBloom(double errorRate, long capacity, long bits, int hashes, long added, long[] words) {
        this.errorRate = errorRate;
        this.capacity = capacity;
        this.bits = bits;
        this.hashes = hashes;
        this.added = added;
        this.words = words;
    }

    public boolean add(String item) {
        byte[] b = item.getBytes(StandardCharsets.UTF_8);
        long h1 = hash(b, 0x9E3779B97F4A7C15L), h2 = hash(b, 0xC2B2AE3D27D4EB4FL) | 1;
        boolean changed = false;
        for (int i = 0; i < hashes; i++) {
            long bit = Long.remainderUnsigned(h1 + i * h2, bits);
            long mask = 1L << (bit & 63);
            int word = (int) (bit >>> 6);
            if ((words[word] & mask) == 0) {
                words[word] |= mask;
                changed = true;
            }
        }
        if (changed) added++;
        return changed;
    }

    /** False: never added. True: probably added (wrong with about {@code errorRate} chance, up to capacity items). */
    public boolean mightContain(String item) {
        byte[] b = item.getBytes(StandardCharsets.UTF_8);
        long h1 = hash(b, 0x9E3779B97F4A7C15L), h2 = hash(b, 0xC2B2AE3D27D4EB4FL) | 1;
        for (int i = 0; i < hashes; i++) {
            long bit = Long.remainderUnsigned(h1 + i * h2, bits);
            if ((words[(int) (bit >>> 6)] & (1L << (bit & 63))) == 0) return false;
        }
        return true;
    }

    public double errorRate() { return errorRate; }
    public long capacity() { return capacity; }
    public long added() { return added; }
    public long bits() { return bits; }
    public int hashes() { return hashes; }

    public byte[] toBytes() {
        ByteBuffer out = ByteBuffer.allocate(HEADER_BYTES + words.length * 8);
        out.putInt(MAGIC).putDouble(errorRate).putLong(capacity).putLong(bits).putInt(hashes).putLong(added);
        for (long w : words) out.putLong(w);
        return out.array();
    }

    /** The filter in {@code bytes}: a header followed by exactly the bit array it describes. */
    public static GratisBloom fromBytes(byte[] bytes) {
        if (bytes.length < HEADER_BYTES) throw new IllegalArgumentException("too short for a filter");
        ByteBuffer in = ByteBuffer.wrap(bytes);
        if (in.getInt() != MAGIC) throw new IllegalArgumentException("not a Gratis Bloom filter");
        double rate = in.getDouble();
        long capacity = in.getLong(), bits = in.getLong();
        int hashes = in.getInt();
        long added = in.getLong();
        if (!(rate > 0 && rate < 1) || capacity <= 0 || bits < 64 || hashes < 1 || hashes > 64 || added < 0) {
            throw new IllegalArgumentException("bad filter header");
        }
        long wordCount = (bits + 63) / 64;
        if (bytes.length != HEADER_BYTES + wordCount * 8) throw new IllegalArgumentException("bit array is the wrong size");
        long[] words = new long[(int) wordCount];
        for (int i = 0; i < words.length; i++) words[i] = in.getLong();
        return new GratisBloom(rate, capacity, bits, hashes, added, words);
    }

    // Gratis's hash: FNV-1a over the bytes from a seeded start, then the SplitMix64 finalizer.
    private static long hash(byte[] a, long seed) {
        long h = seed ^ 0xCBF29CE484222325L;
        for (byte x : a) {
            h ^= x & 0xff;
            h *= 0x100000001B3L;
        }
        h ^= a.length;
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        return h ^ (h >>> 31);
    }
}
