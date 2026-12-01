package com.roaderagent.acceptance;

import com.roaderagent.app.HookIngestService;
import com.roaderagent.bridge.BridgeOptions;
import com.roaderagent.bridge.BridgeRunner;
import com.roaderagent.core.alert.AlertPriority;
import com.roaderagent.core.alert.LatencyRecorder;
import com.roaderagent.core.engine.EngineConfig;
import com.roaderagent.core.engine.SessionEngine;
import com.roaderagent.core.engine.IngestResult;
import com.roaderagent.core.settings.AppSettings;
import com.roaderagent.core.settings.ConnectorConfig;
import com.roaderagent.core.store.StoreSnapshot;
import com.roaderagent.storage.SqliteStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Simulated end-to-end acceptance: real hook mapping, bridge encoding, authenticated ingest,
 * SQLite commit and session snapshots. This is explicitly not a real CLI or real-machine run.
 */
class AcceptanceSimulationTest
{
    @TempDir
    Path temporary;

    private AppSettings settings()
    {
        AppSettings settings = AppSettings.defaults();
        settings.suppressInFullscreen = false;
        settings.connectors.add(connector("claude-conn", "claude", "claude-token"));
        settings.connectors.add(connector("codex-conn", "codex", "codex-token"));
        return settings;
    }

    private ConnectorConfig connector(String id, String agent, String token)
    {
        ConnectorConfig connector = new ConnectorConfig();
        connector.connectorId = id;
        connector.agent = agent;
        connector.hookEnabled = true;
        connector.token = token;
        connector.pipeName = "test-pipe";
        return connector;
    }

    private BridgeOptions options(String agent, String connectorId, String token)
    {
        return BridgeOptions.parse(new String[]{
                "--agent", agent, "--connector", connectorId,
                "--pipe", "unused", "--token", token, "--mode", "event"
        });
    }

    private HookIngestService.Result simulate(
            BridgeOptions options,
            String json,
            HookIngestService ingest)
    {
        AtomicReference<HookIngestService.Result> result = new AtomicReference<>();
        BridgeRunner runner = new BridgeRunner(options, (payload, timeout) ->
        {
            result.set(ingest.ingest(payload));
            return result.get() != null && result.get().stored();
        }, new PrintStream(new ByteArrayOutputStream()),
                new PrintStream(new ByteArrayOutputStream()));
        runner.run(json.getBytes(StandardCharsets.UTF_8));
        return result.get();
    }

    @Test
    void parallelSessionsDedupDndMetricsRestartAndLatency() throws Exception
    {
        Path database = temporary.resolve("acceptance.db");
        SqliteStore store = new SqliteStore(database);
        store.initialize();
        AppSettings settings = settings();
        store.saveSettings(settings);
        SessionEngine engine = new SessionEngine(store, java.time.Clock.systemUTC(),
                EngineConfig.defaults());
        HookIngestService ingest = new HookIngestService(engine, () -> settings, () -> false);

        HookIngestService.Result claudePermission = simulate(
                options("claude", "claude-conn", "claude-token"), """
                        {"hook_event_name":"PermissionRequest","session_id":"claude-s1",
                         "cwd":"C:\\\\work\\\\alpha","tool_name":"Bash","tool_use_id":"perm-1",
                         "hook_event_id":"claude-evt-1","model":"claude-sonnet"}
                        """, ingest);
        assertNotNull(claudePermission.result());
        assertTrue(claudePermission.highPriority());
        assertEquals(AlertPriority.HIGH, claudePermission.result().alert().priority());
        assertEquals(1, engine.snapshotAll().stream()
                .filter(snapshot -> snapshot.key().nativeSessionId().equals("claude-s1"))
                .findFirst().orElseThrow().activePendingCount());

        HookIngestService.Result codexStop = simulate(
                options("codex", "codex-conn", "codex-token"), """
                        {"hook_event_name":"Stop","session_id":"codex-s1",
                         "cwd":"C:\\\\work\\\\beta","hook_event_id":"codex-evt-1",
                         "model":"gpt-5-codex"}
                        """, ingest);
        assertNotNull(codexStop.result());
        assertEquals("TURN_ENDED", engine.snapshotAll().stream()
                .filter(snapshot -> snapshot.key().nativeSessionId().equals("codex-s1"))
                .findFirst().orElseThrow().outcome().name());

        simulate(options("claude", "claude-conn", "claude-token"), """
                {"hook_event_name":"Notification","session_id":"claude-s2",
                 "cwd":"C:\\\\work\\\\alpha","notification_type":"idle_prompt",
                 "hook_event_id":"claude-evt-2"}
                """, ingest);
        List<com.roaderagent.core.domain.SessionSnapshot> parallel = engine.snapshotAll();
        assertEquals(3, parallel.size());
        assertEquals(2, parallel.stream().mapToInt(
                com.roaderagent.core.domain.SessionSnapshot::activePendingCount).sum());

        HookIngestService.Result duplicate = simulate(
                options("claude", "claude-conn", "claude-token"), """
                        {"hook_event_name":"PermissionRequest","session_id":"claude-s1",
                         "cwd":"C:\\\\work\\\\alpha","tool_name":"Bash","tool_use_id":"perm-1",
                         "hook_event_id":"claude-evt-1","model":"claude-sonnet"}
                        """, ingest);
        assertEquals(IngestResult.Status.DUPLICATE, duplicate.result().status());
        assertEquals(1, engine.snapshotAll().stream()
                .filter(snapshot -> snapshot.key().nativeSessionId().equals("claude-s1"))
                .findFirst().orElseThrow().activePendingCount());

        AppSettings dndSettings = settings();
        dndSettings.dndEnabled = true;
        SessionEngine dndEngine = new SessionEngine(new com.roaderagent.core.store.InMemoryStore(),
                java.time.Clock.systemUTC(), EngineConfig.defaults());
        HookIngestService dndIngest = new HookIngestService(dndEngine, () -> dndSettings, () -> false);
        HookIngestService.Result suppressed = simulate(
                options("claude", "claude-conn", "claude-token"), """
                        {"hook_event_name":"PermissionRequest","session_id":"claude-dnd",
                         "cwd":"C:\\\\work\\\\alpha","tool_name":"Bash","hook_event_id":"dnd-evt-1"}
                        """, dndIngest);
        assertFalse(suppressed.result().alert().bubbleAllowed());
        assertEquals(1, dndEngine.snapshotAll().get(0).activePendingCount());

        // Model-only source never invents context or quota values.
        simulate(options("codex", "codex-conn", "codex-token"), """
                {"hook_event_name":"SessionStart","session_id":"codex-model-only",
                 "cwd":"C:\\\\work\\\\beta","hook_event_id":"codex-model-only-1","model":"gpt-5"}
                """, ingest);
        var modelOnly = engine.snapshotAll().stream()
                .filter(snapshot -> snapshot.key().nativeSessionId().equals("codex-model-only"))
                .findFirst().orElseThrow();
        assertEquals("gpt-5", modelOnly.model().modelId());
        assertTrue(modelOnly.context().percentage().isEmpty());
        assertTrue(modelOnly.quotas().isEmpty());

        // High-priority local latency: mapping + validation + commit. 25 simulated samples.
        LatencyRecorder latency = new LatencyRecorder();
        int lost = 0;
        for (int index = 0; index < 25; index++)
        {
            long start = System.nanoTime();
            HookIngestService.Result result = simulate(
                    options("claude", "claude-conn", "claude-token"), """
                            {"hook_event_name":"PermissionRequest","session_id":"latency-%d",
                             "cwd":"C:\\\\work\\\\latency","tool_name":"Bash",
                             "hook_event_id":"latency-evt-%d"}
                            """.formatted(index, index), ingest);
            if (result == null || result.result() == null
                    || result.result().alert() == null
                    || result.result().alert().priority() != AlertPriority.HIGH)
            {
                lost++;
            }
            else
            {
                latency.record(start, System.nanoTime());
            }
        }
        assertEquals(0, lost, "no simulated high-priority alert may be dropped");
        LatencyRecorder.LatencyReport report = latency.report();
        assertTrue(report.p95Millis() <= 2000.0, "local simulated P95 target");
        Path output = Path.of("build", "reports", "acceptance-latency.txt");
        Files.createDirectories(output.getParent());
        Files.writeString(output, "scope=simulated\n" + report.summary()
                + "\nlost=" + lost + "\nsourceGenerationLatency=not_measured\n");
        System.out.println("ACCEPTANCE_LATENCY scope=simulated " + report.summary() + " lost=" + lost);

        // Reopen: pending becomes unverified, dedup survives, no replay as a new alert.
        store.close();
        SqliteStore reopened = new SqliteStore(database);
        reopened.initialize();
        StoreSnapshot snapshot = reopened.loadSnapshot(50);
        assertTrue(snapshot.pendings().stream().anyMatch(pending ->
                pending.getStatus() == com.roaderagent.core.domain.PendingStatus.ACTIVE));
        SessionEngine restarted = new SessionEngine(reopened, java.time.Clock.systemUTC(),
                EngineConfig.defaults());
        HookIngestService restartedIngest = new HookIngestService(restarted,
                () -> snapshot.settings(), () -> false);
        assertTrue(restarted.snapshotAll().stream().flatMap(view -> view.pendings().stream())
                .anyMatch(pending -> pending.getStatus()
                        == com.roaderagent.core.domain.PendingStatus.UNVERIFIED));
        HookIngestService.Result replay = simulate(
                options("claude", "claude-conn", "claude-token"), """
                        {"hook_event_name":"PermissionRequest","session_id":"claude-s1",
                         "cwd":"C:\\\\work\\\\alpha","tool_name":"Bash","tool_use_id":"perm-1",
                         "hook_event_id":"claude-evt-1"}
                        """, restartedIngest);
        assertEquals(IngestResult.Status.DUPLICATE, replay.result().status());
        reopened.close();
    }
}
