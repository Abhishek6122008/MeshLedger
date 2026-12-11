package com.meshledger.blocklist;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class BlocklistController {

    private final BlocklistService blocklist;

    public BlocklistController(BlocklistService blocklist) {
        this.blocklist = blocklist;
    }

    /** The current blocklist: its version and size, and the filter itself as Base64 GratisBloom bytes. */
    @GetMapping("/api/blocklist")
    public Map<String, Object> current() {
        return view(blocklist.current());
    }

    static Map<String, Object> view(BlocklistService.Blocklist b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("version", b.version());
        m.put("entries", b.entries());
        m.put("errorRate", b.errorRate());
        m.put("capacity", b.capacity());
        m.put("bytes", b.filter().length);
        m.put("builtAt", b.builtAt().toString());
        m.put("filter", Base64.getEncoder().encodeToString(b.filter()));
        return m;
    }
}
