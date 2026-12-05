package com.meshledger;

import com.meshledger.crypto.DeviceKeys;
import com.meshledger.service.DeviceService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.security.KeyPair;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class DeviceRegistryTest {

    @Autowired private DeviceService devices;

    private static String newId() { return "phone-" + UUID.randomUUID().toString().substring(0, 8); }

    @Test
    void aDeviceRegistersItsKeyForAnAccount() {
        KeyPair keys = DeviceKeys.generate();
        String id = newId();
        var d = devices.register(id, "alice@demo", DeviceKeys.encode(keys.getPublic()));
        assertEquals("alice@demo", d.getAccountVpa());
        assertEquals(keys.getPublic(), DeviceKeys.decode(d.getPublicKey()));
    }

    @Test
    void aDeviceIdIsRegisteredOnce() {
        String id = newId();
        devices.register(id, "alice@demo", DeviceKeys.encode(DeviceKeys.generate().getPublic()));
        assertThrows(IllegalArgumentException.class,
                () -> devices.register(id, "bob@demo", DeviceKeys.encode(DeviceKeys.generate().getPublic())));
    }

    @Test
    void anUnknownAccountOrABadKeyIsRefused() {
        String key = DeviceKeys.encode(DeviceKeys.generate().getPublic());
        assertThrows(IllegalArgumentException.class, () -> devices.register(newId(), "nobody@demo", key));
        assertThrows(IllegalArgumentException.class, () -> devices.register(newId(), "alice@demo", "not-a-key"));
        assertThrows(IllegalArgumentException.class, () -> devices.register("", "alice@demo", key));
    }

    // Signature checks: right key and message pass; another key, another message or a bent signature don't.
    @Test
    void signaturesCheckOut() {
        KeyPair mine = DeviceKeys.generate(), other = DeviceKeys.generate();
        String sig = DeviceKeys.sign(mine.getPrivate(), "pay bob 10.00");
        assertTrue(DeviceKeys.verify(mine.getPublic(), "pay bob 10.00", sig));
        assertFalse(DeviceKeys.verify(other.getPublic(), "pay bob 10.00", sig));
        assertFalse(DeviceKeys.verify(mine.getPublic(), "pay bob 100.00", sig));
        assertFalse(DeviceKeys.verify(mine.getPublic(), "pay bob 10.00", "AAAA" + sig.substring(4)));
        assertFalse(DeviceKeys.verify(mine.getPublic(), "pay bob 10.00", "not base64!"));
    }
}
