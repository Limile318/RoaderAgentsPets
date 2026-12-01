package com.roaderagent.acceptance;

import com.roaderagent.connectors.opencode.OpenCodeMapper;
import com.roaderagent.core.alert.AlertPriority;
import com.roaderagent.core.alert.AlertSettings;
import com.roaderagent.core.alert.LatencyRecorder;
import com.roaderagent.core.domain.InboundEvent;
import com.roaderagent.core.engine.EngineConfig;
import com.roaderagent.core.engine.IngestResult;
import com.roaderagent.core.engine.SessionEngine;
import com.roaderagent.core.protocol.EnvelopeValidator;
import com.roaderagent.core.settings.AppSettings;
import com.roaderagent.core.store.InMemoryStore;
import com.roaderagent.core.util.Json;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * OpenCode 2.4.2 permission events mapped to normalized facts, with the same simulated
 * local latency bookkeeping as the hook path. This is not a live service latency measurement.
 */
class OpenCodeSimulationTest
{
    @Test
    void permissionMappingDedupAndLocalLatency() throws Exception
    {
        InMemoryStore store = new InMemoryStore();
        store.initialize();
        SessionEngine engine = new SessionEngine(store, java.time.Clock.systemUTC(),
                EngineConfig.defaults());
        AppSettings settings = AppSettings.defaults();
        settings.suppressInFullscreen = false;
        AlertSettings alerts = AlertSettings.from(settings);
        OpenCodeMapper mapper = new OpenCodeMapper();
        LatencyRecorder latency = new LatencyRecorder();
        int lost = 0;
        for (int index = 0; index < 25; index++)
        {
            String event = """
                    {"id":"evt-%d","created":%d,"type":"permission.asked",
                     "data":{"id":"per_%d","sessionID":"ses_latency","action":"shell",
                     "resources":["C:\\\\work\\\\secret.txt"]}}
                    """.formatted(index, 1_700_000_000_000L + index, index);
            long start = System.nanoTime();
            InboundEvent inbound = EnvelopeValidator.validate(mapper.event(
                    Json.mapper().readTree(event), "conn-open", "demo", "C:\\\\work\\\\demo")
                    .orElseThrow());
            IngestResult result = engine.ingest(inbound, alerts, false);
            if (result.alert() == null || result.alert().priority() != AlertPriority.HIGH)
            {
                lost++;
            }
            else
            {
                latency.record(start, System.nanoTime());
            }
        }
        assertEquals(0, lost);
        assertNotNull(engine.snapshotAll().get(0));
        assertEquals(25, engine.snapshotAll().get(0).activePendingCount());
        assertTrue(engine.snapshotAll().get(0).pendings().stream()
                .noneMatch(pending -> pending.getSummary().contains("secret.txt")));
        assertTrue(latency.report().p95Millis() <= 2000.0);
        Path output = Path.of("build", "reports", "opencode-latency.txt");
        Files.createDirectories(output.getParent());
        Files.writeString(output, "scope=simulated-opencode\n" + latency.report().summary()
                + "\nlost=" + lost + "\nsourceGenerationLatency=not_measured\n");
        System.out.println("OPENCODE_LATENCY scope=simulated " + latency.report().summary()
                + " lost=" + lost);
    }
}
