package com.roaderagent.core;

import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.ContextInfo;
import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.domain.InboundEvent;
import com.roaderagent.core.domain.QuotaWindow;

import java.time.Instant;
import java.util.List;

/**
 * Test fixture builder for inbound events.
 */
public final class TestFixtures
{
    private TestFixtures()
    {
    }

    public static InboundEvent event(
            AgentKind agent,
            String connectorId,
            String sessionId,
            EventKind kind,
            String requestId,
            String sourceEventId,
            String deliveryId,
            Instant occurredAt,
            Long sequence,
            String model,
            String projectName,
            String summary)
    {
        return new InboundEvent(1, agent, connectorId, sessionId, kind, sourceEventId, requestId,
                deliveryId, occurredAt, sequence, null, model, projectName,
                projectName == null ? null : "C:\\work\\" + projectName,
                summary, null, null, null, null, null, List.of());
    }

    public static InboundEvent eventWithMetrics(
            AgentKind agent,
            String connectorId,
            String sessionId,
            EventKind kind,
            String deliveryId,
            String model,
            ContextInfo context,
            List<QuotaWindow> quotas)
    {
        return new InboundEvent(1, agent, connectorId, sessionId, kind, null, null, deliveryId,
                null, null, null, model, "项目", "C:\\work\\项目", "指标更新", null, null,
                null, null, context, quotas);
    }
}
