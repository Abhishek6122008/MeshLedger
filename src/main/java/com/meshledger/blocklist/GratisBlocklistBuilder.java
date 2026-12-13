package com.meshledger.blocklist;

import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.codec.ByteArrayCodec;
import io.lettuce.core.output.ArrayOutput;
import io.lettuce.core.output.IntegerOutput;
import io.lettuce.core.output.StatusOutput;
import io.lettuce.core.protocol.CommandArgs;
import io.lettuce.core.protocol.ProtocolKeyword;
import org.springframework.beans.factory.DisposableBean;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;

/**
 * Builds the blocklist in Gratis (Day 26): {@code BF.RESERVE} a fresh key, {@code BF.MADD} the accounts in batches,
 * then {@code BF.SCANDUMP} it out as bytes for the phones. The newest key stays (for a day), so the filter can be
 * inspected with {@code BF.EXISTS} or {@code BF.INFO} on the server too; the one before it is deleted once the new one
 * is built, so rebuilds every few minutes don't pile up copies.
 */
public final class GratisBlocklistBuilder implements BlocklistBuilder, DisposableBean {

    enum Bloom implements ProtocolKeyword {
        BF_RESERVE("BF.RESERVE"), BF_ADD("BF.ADD"), BF_MADD("BF.MADD"), BF_SCANDUMP("BF.SCANDUMP");

        private final byte[] name;

        Bloom(String name) {
            this.name = name.getBytes(StandardCharsets.US_ASCII);
        }

        @Override
        public byte[] getBytes() {
            return name;
        }
    }

    static final int BATCH = 500;

    private final RedisClient client;
    private final StatefulRedisConnection<byte[], byte[]> connection;
    private final RedisCommands<byte[], byte[]> gratis;
    private byte[] previous;

    public GratisBlocklistBuilder(String url) {
        client = RedisClient.create(url);
        connection = client.connect(ByteArrayCodec.INSTANCE);
        gratis = connection.sync();
    }

    @Override
    public byte[] build(String version, Collection<String> accounts, double errorRate, long capacity) {
        byte[] key = ("blocklist:" + version).getBytes(StandardCharsets.UTF_8);
        gratis.del(key);
        gratis.dispatch(Bloom.BF_RESERVE, new StatusOutput<>(ByteArrayCodec.INSTANCE),
                new CommandArgs<>(ByteArrayCodec.INSTANCE).addKey(key).add(Double.toString(errorRate)).add(capacity));
        List<String> all = List.copyOf(accounts);
        for (int from = 0; from < all.size(); from += BATCH) {
            CommandArgs<byte[], byte[]> args = new CommandArgs<>(ByteArrayCodec.INSTANCE).addKey(key);
            for (String a : all.subList(from, Math.min(all.size(), from + BATCH))) args.add(a);
            gratis.dispatch(Bloom.BF_MADD, new ArrayOutput<>(ByteArrayCodec.INSTANCE), args);
        }
        gratis.expire(key, 24 * 3600);
        byte[] filter = dump(gratis, key);
        synchronized (this) {
            if (previous != null && !java.util.Arrays.equals(previous, key)) gratis.del(previous);
            previous = key;
        }
        return filter;
    }

    /** The filter at {@code key}, all of BF.SCANDUMP's chunks joined. */
    static byte[] dump(RedisCommands<byte[], byte[]> gratis, byte[] key) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        long iterator = 0;
        while (true) {
            List<Object> reply = gratis.dispatch(Bloom.BF_SCANDUMP, new ArrayOutput<>(ByteArrayCodec.INSTANCE),
                    new CommandArgs<>(ByteArrayCodec.INSTANCE).addKey(key).add(iterator));
            long next = (Long) reply.get(0);
            if (next == 0) return out.toByteArray();
            out.writeBytes((byte[]) reply.get(1));
            iterator = next;
        }
    }

    @Override
    public void destroy() {
        connection.close();
        client.shutdown();
    }
}
