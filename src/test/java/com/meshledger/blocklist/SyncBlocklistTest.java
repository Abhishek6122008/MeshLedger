package com.meshledger.blocklist;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.meshledger.crypto.Allowance;
import com.meshledger.crypto.DeviceKeys;
import com.meshledger.model.Hold;
import com.meshledger.model.HoldRepository;
import com.meshledger.service.DeviceService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.security.KeyPair;
import java.time.Clock;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A phone's sync brings back the blocklist, and doesn't send it again once the phone has that version. */
@SpringBootTest
@AutoConfigureMockMvc
class SyncBlocklistTest {

    @Autowired private MockMvc mvc;
    @Autowired private DeviceService devices;
    @Autowired private HoldRepository holds;
    @Autowired private Clock clock;
    @Autowired private BlocklistService blocklist;
    @Autowired private com.meshledger.risk.RiskCaseRepository cases;
    private final ObjectMapper json = new ObjectMapper();
    private final KeyPair keys = DeviceKeys.generate();
    private final String device = "dave-" + UUID.randomUUID().toString().substring(0, 8);

    @AfterEach
    void tidy() {
        for (Hold h : holds.findByDeviceIdAndStatus(device, Hold.Status.ACTIVE)) {
            h.release();
            holds.save(h);
        }
    }

    private JsonNode sync(String haveVersion) throws Exception {
        long now = clock.millis();
        BigDecimal amount = new BigDecimal("10.00");
        Map<String, Object> body = new HashMap<>(Map.of("deviceId", device, "allowance", amount, "requestedAt", now,
                "signature", DeviceKeys.sign(keys.getPrivate(), Allowance.syncRequest(device, amount, now))));
        if (haveVersion != null) body.put("blocklistVersion", haveVersion);
        String reply = mvc.perform(post("/api/device/sync").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(reply);
    }

    @Test
    void theBlocklistComesBackWithTheAllowance() throws Exception {
        devices.register(device, "dave@demo", DeviceKeys.encode(keys.getPublic()));
        String version = blocklist.rebuild().version();

        JsonNode first = sync(null);
        assertNotNull(first.get("snapshot"));
        assertNotNull(first.get("signature"));
        assertEquals(version, first.get("blocklist").get("version").asText());
        GratisBloom filter = GratisBloom.fromBytes(Base64.getDecoder().decode(first.get("blocklist").get("filter").asText()));
        for (String sender : cases.senders(com.meshledger.risk.RiskCase.Status.OPEN)) {
            assertTrue(filter.mightContain(sender), sender); // a Bloom filter never misses one that went in
        }

        JsonNode again = sync(version);
        assertEquals(version, again.get("blocklist").get("version").asText());
        assertNull(again.get("blocklist").get("filter"), "the phone has this one already");
    }
}
