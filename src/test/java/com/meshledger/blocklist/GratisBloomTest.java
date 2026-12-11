package com.meshledger.blocklist;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GratisBloomTest {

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
}
