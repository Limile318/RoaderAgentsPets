package com.roaderagent.core;

import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.AgentSnapshot;
import com.roaderagent.core.domain.AgentStatus;
import com.roaderagent.core.render.AgentCountRow;
import com.roaderagent.core.render.RendererStateResolver;
import com.roaderagent.core.render.RendererVisualState;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v0.4.0 P0: the renderer receives one row per Agent type with both positive counts and a
 * permission-only type still occupies its row.
 */
class RendererCountRowTest
{
    private final RendererStateResolver resolver = new RendererStateResolver();

    private RendererVisualState resolve(List<AgentSnapshot> agents)
    {
        return resolver.resolveAgents(agents, null, true, Instant.now(), null, 0, null, 0,
                false);
    }

    @Test
    void permissionOnlyTypeStillGetsARowWithItsOwnText()
    {
        RendererVisualState state = resolve(List.of(
                new AgentSnapshot(AgentKind.CODEX_CLI, AgentStatus.PENDING, true, 0, 1)));
        assertEquals(1, state.agentCounts().size());
        AgentCountRow row = state.agentCounts().get(0);
        assertEquals(0, row.count());
        assertEquals(1, row.permissionPendingCount());
        assertEquals("Codex 权限待审批 1", row.text());
    }

    @Test
    void bothCountsRenderInFixedOrderWithoutSessionData()
    {
        RendererVisualState state = resolve(List.of(
                new AgentSnapshot(AgentKind.CODEX_CLI, AgentStatus.EXECUTING, true, 1, 1),
                new AgentSnapshot(AgentKind.OPENCODE, AgentStatus.EXECUTING, false, 2, 0)));
        assertEquals(2, state.agentCounts().size());
        assertEquals("Codex 执行中 1 · 权限待审批 1", state.agentCounts().get(0).text());
        assertEquals("OpenCode 执行中 2", state.agentCounts().get(1).text());
        assertEquals("codex", state.agentCounts().get(0).agentWire());
    }

    @Test
    void zeroZeroTypeProducesNoRow()
    {
        RendererVisualState state = resolve(List.of(
                new AgentSnapshot(AgentKind.OPENCODE, AgentStatus.UNCONFIRMED, false, 0, 0)));
        assertTrue(state.agentCounts().isEmpty());
        assertFalse(state.pendingCount() > 0);
    }
}
