package com.meshledger.blocklist;

import com.meshledger.GratisContainers;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.codec.ByteArrayCodec;
import io.lettuce.core.protocol.CommandArgs;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The Java filter answers bit for bit as Gratis's: a dump of a filter Gratis built reads the same here. */
@Testcontainers(disabledWithoutDocker = true)
class GratisBloomTest {

    @Container
    static final GenericContainer<?> GRATIS = GratisContainers.gratis();

    @Test
    void aFilterGratisBuiltReadsTheSameHere() {
        RedisClient client = RedisClient.create(GratisContainers.url(GRATIS));
        try (StatefulRedisConnection<byte[], byte[]> c = client.connect(ByteArrayCodec.INSTANCE)) {
            RedisCommands<byte[], byte[]> gratis = c.sync();
            gratis.dispatch(GratisBlocklistBuilder.Bloom.BF_RESERVE, new io.lettuce.core.output.StatusOutput<>(ByteArrayCodec.INSTANCE),
                    new CommandArgs<>(ByteArrayCodec.INSTANCE).add("blocked").add("0.01").add(1000));
            GratisBloom local = new GratisBloom(0.01, 1000);
            for (int i = 0; i < 600; i++) {
                String item = "acct" + i + "@demo";
                gratis.dispatch(GratisBlocklistBuilder.Bloom.BF_ADD, new io.lettuce.core.output.IntegerOutput<>(ByteArrayCodec.INSTANCE),
                        new CommandArgs<>(ByteArrayCodec.INSTANCE).add("blocked").add(item));
                local.add(item);
            }
            byte[] dump = GratisBlocklistBuilder.dump(gratis, "blocked".getBytes(StandardCharsets.UTF_8));
            assertArrayEquals(local.toBytes(), dump, "the same bits as a filter built in Java");
            GratisBloom read = GratisBloom.fromBytes(dump);
            for (int i = 0; i < 600; i++) assertTrue(read.mightContain("acct" + i + "@demo"));
        } finally {
            client.shutdown();
        }
    }

    @Test
    void aFilterSurvivesItsBytesAndRefusesBadOnes() {
        GratisBloom f = new GratisBloom(0.01, 100);
        f.add("eve@demo");
        GratisBloom back = GratisBloom.fromBytes(f.toBytes());
        assertTrue(back.mightContain("eve@demo"));
        assertEquals(1, back.added());
        assertThrows(IllegalArgumentException.class, () -> GratisBloom.fromBytes(new byte[10]));
        byte[] cut = java.util.Arrays.copyOf(f.toBytes(), f.toBytes().length - 8);
        assertThrows(IllegalArgumentException.class, () -> GratisBloom.fromBytes(cut));
    }

    // Rebuilt every few minutes, the blocklist keeps one filter in Gratis, not one per build.
    @Test
    void rebuildingKeepsOnlyTheNewestFilter() {
        GratisBlocklistBuilder builder = new GratisBlocklistBuilder(GratisContainers.url(GRATIS));
        RedisClient client = RedisClient.create(GratisContainers.url(GRATIS));
        try (StatefulRedisConnection<String, String> c = client.connect()) {
            for (int i = 0; i < 3; i++) builder.build("v" + i, List.of("eve@demo", "mallory@demo"), 0.01, 1000);
            assertEquals(List.of("blocklist:v2"), c.sync().keys("blocklist:*"));
        } finally {
            builder.destroy();
            client.shutdown();
        }
    }
}
