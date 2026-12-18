package com.meshledger.service;

import com.meshledger.model.MeshPacket;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
class BridgeAlertIngestionTest {
    @Autowired BridgeIngestionService bridge;

    @Test void malformedBurstWarnsOnceWithoutChangingReceipts(CapturedOutput output) {
        MeshPacket packet = new MeshPacket();
        packet.setCiphertext("???");
        for (int i = 0; i < 6; i++) {
            assertThat(bridge.ingest(packet, "burst-test", 1).outcome()).isEqualTo(Outcome.INVALID);
        }
        assertThat(output.getAll()).containsOnlyOnce("Bridge burst-test recorded five INVALID");
    }
}
