package com.roaderagent.core;

import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.ConnectionState;
import com.roaderagent.core.domain.ContextInfo;
import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.domain.EventRecord;
import com.roaderagent.core.domain.ModelInfo;
import com.roaderagent.core.domain.PendingRecord;
import com.roaderagent.core.domain.PendingStatus;
import com.roaderagent.core.domain.SessionActivity;
import com.roaderagent.core.domain.SessionKey;
import com.roaderagent.core.domain.SessionSnapshot;
import com.roaderagent.core.domain.TaskOutcome;
import com.roaderagent.core.inbox.InboxEntry;
import com.roaderagent.core.inbox.InboxFilter;
import com.roaderagent.core.inbox.InboxModel;
import com.roaderagent.core.info.InfoItem;
import com.roaderagent.core.info.InfoSelector;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Trusted information-window selection and searchable inbox behavior.
 */
class InfoAndInboxTest
{
    private static final Instant NOW = Instant.parse("2026-11-30T08:00:00Z");

    private SessionSnapshot snapshot(String sessionId, String project, PendingRecord pending,
            List<EventRecord> events, ConnectionState connection, int activeCount)
    {
        SessionKey key = new SessionKey(AgentKind.CODEX_CLI, "conn", sessionId);
        return new SessionSnapshot(key, project,
                project == null ? null : "C:\\work\\" + project, SessionActivity.WAITING_FOR_USER,
                TaskOutcome.UNKNOWN, null, connection, NOW, null, NOW, NOW,
                new ModelInfo("gpt-5", "Codex Hook", NOW, null),
                new ContextInfo(50L, 100L, null, null, "tokens", "来源", NOW, null),
                List.of(), pending == null ? List.of() : List.of(pending),
                events, activeCount, 0, new com.roaderagent.core.domain.DiscoveryInfo());
    }

    private PendingRecord pending(String requestId, PendingStatus status, boolean read)
    {
        SessionKey key = new SessionKey(AgentKind.CODEX_CLI, "conn", requestId);
        return new PendingRecord(requestId, key, EventKind.PERMISSION_REQUEST, requestId,
                "请求访问工作区", NOW, NOW, status, read, false, null, "event-" + requestId);
    }

    private EventRecord event(String eventKey, EventKind kind, String summary)
    {
        SessionKey key = new SessionKey(AgentKind.CODEX_CLI, "conn", "session");
        String requestId = kind == EventKind.PERMISSION_REQUEST ? "req-1" : null;
        return new EventRecord(eventKey, key, kind, NOW, NOW, summary, null, null, null,
                eventKey, requestId, "delivery", false, null, null);
    }

    @Test
    void informationWindowPrefersTrustedPendingThenRecentInteraction()
    {
        PendingRecord pending = pending("req-1", PendingStatus.ACTIVE, false);
        SessionSnapshot withPending = snapshot("session-a", "alpha", pending,
                List.of(event("e1", EventKind.PERMISSION_REQUEST, "权限摘要")),
                ConnectionState.CONNECTED, 1);
        SessionSnapshot turnEnded = snapshot("session-b", "beta", null,
                List.of(event("e2", EventKind.TURN_STOPPED, "本轮结束")),
                ConnectionState.CONNECTED, 0);
        SessionSnapshot registrationOnly = snapshot("session-c", "gamma", null,
                List.of(event("e3", EventKind.SESSION_STARTED, "会话开始")),
                ConnectionState.CONNECTED, 0);
        InfoSelector.InfoSelection selection = new InfoSelector().select(
                List.of(turnEnded, withPending, registrationOnly), null, NOW);
        assertEquals(2, selection.items().size());
        assertEquals("session-a", selection.items().get(0).sessionKey().nativeSessionId());
        assertTrue(selection.items().get(0).pending());
        assertEquals("session-b", selection.items().get(1).sessionKey().nativeSessionId());
        assertFalse(selection.items().stream()
                .anyMatch(item -> item.sessionKey().nativeSessionId().equals("session-c")));
    }

    @Test
    void informationWindowShowsFixedEmptyStateWithoutTrustedInteraction()
    {
        SessionSnapshot registrationOnly = snapshot("session-c", null, null,
                List.of(event("e3", EventKind.SESSION_STARTED, "会话开始")),
                ConnectionState.DISCONNECTED, 0);
        InfoSelector.InfoSelection selection = new InfoSelector().select(
                List.of(registrationOnly), null, NOW);
        assertTrue(selection.isEmpty());
        assertEquals("暂无需要处理的会话", selection.emptyText());
    }

    @Test
    void preferredSessionRemainsSelectedWhileItsTargetIsValid()
    {
        SessionSnapshot alpha = snapshot("session-a", "alpha", null,
                List.of(event("e1", EventKind.TURN_STOPPED, "alpha 结束")),
                ConnectionState.CONNECTED, 0);
        SessionSnapshot beta = snapshot("session-b", "beta", null,
                List.of(event("e2", EventKind.TURN_STOPPED, "beta 结束")),
                ConnectionState.CONNECTED, 0);
        InfoSelector.InfoSelection selection = new InfoSelector().select(
                List.of(alpha, beta), alpha.key().storageKey(), NOW);
        assertEquals("session-a", selection.items().get(0).sessionKey().nativeSessionId());
    }

    @Test
    void inboxDeduplicatesPendingAndFiltersByProjectKindStatusAndText()
    {
        PendingRecord pending = pending("req-1", PendingStatus.ACTIVE, false);
        SessionSnapshot alpha = snapshot("session-a", "alpha", pending,
                List.of(event("e1", EventKind.PERMISSION_REQUEST, "权限摘要")),
                ConnectionState.CONNECTED, 1);
        SessionSnapshot beta = snapshot("session-b", "beta", null,
                List.of(event("e2", EventKind.TURN_STOPPED, "beta 本轮结束")),
                ConnectionState.CONNECTED, 0);
        List<InboxEntry> entries = new InboxModel().build(List.of(alpha, beta));
        assertEquals(2, entries.size(), "the same pending request must appear once");
        assertTrue(entries.stream().anyMatch(entry -> entry.pending()
                && "req-1".equals(entry.pendingKey())));

        InboxFilter byProject = new InboxFilter("", null, null, null,
                com.roaderagent.core.util.ProjectKey.of("C:\\work\\beta", "beta"),
                false, false, false);
        assertEquals(1, byProject.apply(entries).size());
        assertEquals("session-b", byProject.apply(entries).get(0).sessionKey().nativeSessionId());

        InboxFilter byKind = new InboxFilter("", null, EventKind.PERMISSION_REQUEST.name(),
                null, null, false, false, false);
        assertEquals(1, byKind.apply(entries).size());
        assertTrue(byKind.apply(entries).get(0).pending());

        InboxFilter byStatus = new InboxFilter("", null, null, PendingStatus.ACTIVE.name(),
                null, false, false, false);
        assertEquals(1, byStatus.apply(entries).size());

        InboxFilter byText = new InboxFilter("beta", null, null, null, null,
                false, false, false);
        assertEquals(1, byText.apply(entries).size());
    }

    @Test
    void unknownProjectIsLabelledAndFilterableAsUnknown()
    {
        SessionSnapshot unknown = snapshot("session-u", null, null,
                List.of(event("e1", EventKind.TURN_STOPPED, "未知项目结束")),
                ConnectionState.CONNECTED, 0);
        List<InboxEntry> entries = new InboxModel().build(List.of(unknown));
        assertEquals("项目未知", entries.get(0).projectLabel());
        assertEquals("", entries.get(0).projectKey());

        InboxFilter readOnly = new InboxFilter("", null, null, null, null,
                false, false, true);
        assertTrue(readOnly.apply(entries).isEmpty());
    }
}
