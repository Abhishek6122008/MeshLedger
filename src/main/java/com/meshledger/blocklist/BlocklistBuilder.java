package com.meshledger.blocklist;

import java.util.Collection;

/** Makes the blocklist's Bloom filter, as GratisBloom's bytes. */
public interface BlocklistBuilder {

    byte[] build(String version, Collection<String> accounts, double errorRate, long capacity);

    /** In this server's memory, with the same filter Gratis would build. */
    BlocklistBuilder IN_MEMORY = (version, accounts, errorRate, capacity) -> {
        GratisBloom f = new GratisBloom(errorRate, capacity);
        for (String a : accounts) f.add(a);
        return f.toBytes();
    };
}
