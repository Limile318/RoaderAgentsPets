package com.roaderagent.connectors;

import com.fasterxml.jackson.databind.JsonNode;
import com.roaderagent.connectors.opencode.OpenCodeMapper;
import com.roaderagent.connectors.opencode.OpenCodeSessionView;
import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.domain.SessionActivity;
import com.roaderagent.core.domain.TaskOutcome;
import com.roaderagent.core.protocol.EnvelopeValidator;
import com.roaderagent.core.domain.InboundEvent;
import com.roaderagent.core.util.Json;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verified OpenCode 2.4.2 schema mapping.
 */
class OpenCodeMapperTest
{
    private final OpenCodeMapper mapper = new OpenCodeMapper();

    private JsonNode json(String text) throws Exception
    {
        return Json.mapper().readTree(text);
    }

    @Test
    void mapsSessionWithoutTreatingHistoryAsActivity() throws Exception
    {
        JsonNode session = json("""
                {"id":"ses_1","projectID":"p","agent":"build",
                 "model":{"id":"provider/model","providerID":"provider"},
                 "cost":0.25,"tokens":{"input":100,"output":20,"reasoning":5,
                 "cache":{"read":7,"write":3}},
                 "time":{"created":1000,"updated":2000},"title":"Demo",
                 "location":{"directory":"C:\\\\work\\\\demo"}}
                """);
        OpenCodeSessionView view = mapper.session(session, false);
        assertEquals("ses_1", view.id());
        assertEquals("provider / provider/model", view.model());
        assertEquals("demo", view.projectName());
        assertEquals(SessionActivity.RUNNING, mapper.session(session, true).activity());
        assertEquals(SessionActivity.IDLE, view.activity());
        assertEquals(135L, view.context().cumulativeTokens());
        assertEquals("USD", view.quotas().get(0).unit());
    }

    @Test
    void permissionMappingNeverCopiesResourcesOrPrompt() throws Exception
    {
        JsonNode permission = json("""
                {"id":"per_1","sessionID":"ses_1","action":"shell",
                 "resources":["C:\\\\secret\\\\token.txt"],"message":"run command"}
                """);
        var pending = mapper.permissions(json("[" + permission + "]")).get(0);
        assertFalse(pending.summary().contains("secret"));
        assertFalse(pending.summary().contains("token.txt"));
        assertEquals("per_1", pending.requestId());
        EventKind kind = EventKind.PERMISSION_REQUEST;
        assertEquals(kind, pending.kind());
    }

    @Test
    void mapsPermissionRepliedAsResolutionNotNewRequest() throws Exception
    {
        JsonNode event = json("""
                {"id":"evt_9","created":3000,"type":"permission.replied",
                 "data":{"sessionID":"ses_1","requestID":"per_1","reply":"reject"}}
                """);
        var envelope = mapper.event(event, "conn", "demo", "C:\\\\work\\\\demo").orElseThrow();
        assertEquals(EventKind.REQUEST_RESOLVED.name(), envelope.eventKind());
        assertEquals("per_1", envelope.requestId());
        assertEquals("evt_9", envelope.sourceEventId());
        InboundEvent inbound = EnvelopeValidator.validate(envelope);
        assertEquals("reject", inbound.resolution());
    }

    @Test
    void mapsExecutionAndUsageEvents() throws Exception
    {
        JsonNode started = json("""
                {"id":"evt_0","created":0,"type":"session.execution.started",
                 "data":{"sessionID":"ses_1"}}
                """);
        assertEquals(EventKind.EXECUTION_STARTED.name(), mapper.event(started, "conn", "demo",
                "C:\\\\work\\\\demo").orElseThrow().eventKind());

        JsonNode failed = json("""
                {"id":"evt_f","created":1,"type":"session.execution.failed",
                 "data":{"sessionID":"ses_1"}}
                """);
        InboundEvent failedEvent = EnvelopeValidator.validate(
                mapper.event(failed, "conn", "demo", "C:\\\\work\\\\demo").orElseThrow());
        assertEquals(EventKind.EXECUTION_FAILED, failedEvent.kind());
        assertEquals("failed", failedEvent.outcome());

        JsonNode succeeded = json("""
                {"id":"evt_1","created":1,"type":"session.execution.succeeded",
                 "data":{"sessionID":"ses_1"}}
                """);
        var envelope = mapper.event(succeeded, "conn", "demo", "C:\\\\work\\\\demo").orElseThrow();
        assertEquals(EventKind.TASK_COMPLETED.name(), envelope.eventKind());
        assertEquals("COMPLETED", envelope.topicCategory());
        InboundEvent inbound = EnvelopeValidator.validate(envelope);
        assertEquals("COMPLETED", inbound.topicCategory());
        assertEquals("succeeded", inbound.outcome());
        assertEquals("ses_1", inbound.nativeSessionId());

        JsonNode usage = json("""
                {"id":"evt_2","created":2,"type":"session.usage.updated",
                 "data":{"sessionID":"ses_1","cost":0.5,
                 "tokens":{"input":10,"output":2,"reasoning":1,
                 "cache":{"read":1,"write":0}}}}
                """);
        InboundEvent usageEvent = EnvelopeValidator.validate(
                mapper.event(usage, "conn", "demo", "C:\\\\work\\\\demo").orElseThrow());
        assertEquals(EventKind.USAGE_SNAPSHOT, usageEvent.kind());
        assertEquals(14L, usageEvent.context().cumulativeTokens());
    }

    @Test
    void mapsOnlyExplicitActionAndControlCategories() throws Exception
    {
        JsonNode permission = json("""
                {"id":"evt_p","type":"permission.asked",
                 "data":{"sessionID":"ses_1","id":"per_1","action":"network",
                 "resources":["C:\\\\secret\\\\token.txt"],"message":"connect"}}
                """);
        var permissionEnvelope = mapper.event(permission, "conn", "demo", "C:\\\\work\\\\demo")
                .orElseThrow();
        assertEquals("NETWORK", permissionEnvelope.actionCategory());
        assertFalse(permissionEnvelope.summary().contains("secret"));

        JsonNode selectForm = json("""
                {"id":"evt_f","type":"form.created",
                 "data":{"sessionID":"ses_1","form":{"id":"form_1","title":"choose",
                 "controls":[{"type":"select","options":["a","b"]}]}}}
                """);
        var formEnvelope = mapper.event(selectForm, "conn", "demo", "C:\\\\work\\\\demo")
                .orElseThrow();
        assertEquals("CHOICE", formEnvelope.questionCategory());

        JsonNode unknownForm = json("""
                {"id":"evt_u","type":"form.created",
                 "data":{"sessionID":"ses_1","form":{"id":"form_2","title":"free text",
                 "controls":[{"type":"text"}]}}}
                """);
        assertNull(mapper.event(unknownForm, "conn", "demo", "C:\\\\work\\\\demo")
                .orElseThrow().questionCategory());
    }

    @Test
    void unknownEventsAreIgnored() throws Exception
    {
        JsonNode event = json("""
                {"id":"evt_x","type":"session.text.delta",
                 "data":{"sessionID":"ses_1","text":"secret prompt"}}
                """);
        assertTrue(mapper.event(event, "conn", "demo", null).isEmpty());
    }
}
