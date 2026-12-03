package com.meshledger.service;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class MeshSimulatorServiceTest {

    private static Set<String> ids(MeshSimulatorService mesh, boolean bridges) {
        return mesh.getDevices().stream().filter(d -> d.hasInternet() == bridges)
                .map(VirtualDevice::getDeviceId).collect(Collectors.toSet());
    }

    @Test
    void theDefaultIsTheDemosMesh() {
        MeshSimulatorService mesh = new MeshSimulatorService();
        assertEquals(Set.of("phone-alice", "phone-stranger1", "phone-stranger2", "phone-stranger3"), ids(mesh, false));
        assertEquals(Set.of("phone-bridge"), ids(mesh, true));
    }

    @Test
    void aReconnectStormHasHundredsOfBridges() {
        MeshSimulatorService mesh = new MeshSimulatorService(1000, 300);
        assertEquals(1000, mesh.getDevices().size());
        assertEquals(300, ids(mesh, true).size());
        assertTrue(ids(mesh, true).contains("phone-bridge300"));
        assertTrue(ids(mesh, false).contains("phone-alice"));
    }

    @Test
    void impossibleCountsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new MeshSimulatorService(5, 5));
        assertThrows(IllegalArgumentException.class, () -> new MeshSimulatorService(5, 0));
        assertThrows(IllegalArgumentException.class, () -> new MeshSimulatorService(1, 1));
    }
}
