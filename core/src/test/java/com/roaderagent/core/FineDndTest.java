package com.roaderagent.core;

import com.roaderagent.core.alert.AlertSettings;
import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.domain.InboundEvent;
import com.roaderagent.core.engine.EngineConfig;
import com.roaderagent.core.engine.IngestResult;
import com.roaderagent.core.engine.SessionEngine;
import com.roaderagent.core.settings.AppSettings;
import com.roaderagent.core.store.InMemoryStore;
import com.roaderagent.core.util.ProjectKey;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Fine do-not-disturb rules: explicit event classes, trusted project muting and full-screen
 * precedence. Suppression never changes pending state or the badge.
 */
class FineDndTest
{
    private static final Instant BASE = Instant.parse("2026-11-30T08:00:00Z");

    private AlertSettings settings(boolean fullscreen)
    {
        AppSettings app = AppSettings.defaults();
        app.dndEnabled = true;
        app.suppressInFullscreen = true;
        app.dndAllowedEventClasses.add(EventKind.PERMISSION_REQUEST.name());
        app.dndMutedProjectKeys.add(ProjectKey.of("C:\\work\\muted", "muted"));
        return AlertSettings.from(app);
    }

    private SessionEngine engine()
    {
        return new SessionEngine(new InMemoryStore(), Clock.fixed(BASE, ZoneOffset.UTC),
                EngineConfig.defaults());
    }

    private InboundEvent event(String session, EventKind kind, String project, String requestId,
            String eventId)
    {
        return TestFixtures.event(AgentKind.CODEX_CLI, "conn", session, kind, requestId,
                eventId, "delivery-" + eventId, BASE, 1L, "gpt-5", project, "摘要");
    }

    @Test
    void explicitPermissionClassSurvivesDndButOtherClassesDoNot()
    {
        SessionEngine engine = engine();
        IngestResult permission = engine.ingest(event("s1", EventKind.PERMISSION_REQUEST,
                "allowed", "req-1", "e1"), settings(false), false);
        assertTrue(permission.alert().bubbleAllowed());

        IngestResult progress = engine.ingest(event("s2", EventKind.PROGRESS,
                "allowed", null, "e2"), settings(false), false);
        assertFalse(progress.alert().bubbleAllowed());
        assertTrue(progress.alert().suppressionReason().contains("免打扰"));
    }

    @Test
    void mutedProjectSupressesEvenAnAllowedClass()
    {
        SessionEngine engine = engine();
        IngestResult result = engine.ingest(event("s1", EventKind.PERMISSION_REQUEST,
                "muted", "req-1", "e1"), settings(false), false);
        assertFalse(result.alert().bubbleAllowed());
        assertTrue(result.alert().suppressionReason().contains("项目"));
        assertTrue(result.snapshot().activePendingCount() == 1,
                "the pending request and badge stay active");
    }

    @Test
    void borderlessFullscreenNoLongerSuppressesQualifiedBubbles()
    {
        SessionEngine engine = engine();
        IngestResult result = engine.ingest(event("s1", EventKind.PERMISSION_REQUEST,
                "allowed", "req-1", "e1"), settings(true), true);
        assertTrue(result.alert().bubbleAllowed());
        assertTrue(result.alert().sourceActionRequired());
    }
}
