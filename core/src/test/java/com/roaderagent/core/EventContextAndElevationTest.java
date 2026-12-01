package com.roaderagent.core;

import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.model.ModelEntry;
import com.roaderagent.core.render.RendererVisualState;
import com.roaderagent.core.render.TemporaryElevationWindow;
import com.roaderagent.core.role.ModelProviderCapability;
import com.roaderagent.core.role.ReplyEventFacts;
import com.roaderagent.core.role.ReplyTokenBudget;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Event-context whitelist, single-call budget primitives and the shared eight-second temporary
 * elevation window.
 */
class EventContextAndElevationTest
{
    @Test
    void factsAcceptOnlyFixedLabelsAndTrustedBaseFields()
    {
        ReplyEventFacts facts = new ReplyEventFacts("OpenCode", "PERMISSION_REQUEST", "WAITING",
                "network", "choice", "test", "waiting");
        assertEquals(AgentKind.OPENCODE.displayName(), facts.agent());
        assertEquals(EventKind.PERMISSION_REQUEST.name(), facts.event());
        assertEquals(ReplyEventFacts.Stage.WAITING.label(), facts.state());
        assertEquals(ReplyEventFacts.Action.NETWORK.label(), facts.action());
        assertEquals(ReplyEventFacts.Question.CHOICE.label(), facts.question());
        assertEquals(ReplyEventFacts.Topic.TEST.label(), facts.topic());
        assertEquals(ReplyEventFacts.Stage.WAITING.label(), facts.stage());

        ReplyEventFacts rejected = new ReplyEventFacts("unknown-agent", "rm -rf", "whatever",
                "sudo rm", "password", "free text", "done");
        assertNull(rejected.agent());
        assertNull(rejected.event());
        assertNull(rejected.state());
        assertNull(rejected.action());
        assertNull(rejected.question());
        assertNull(rejected.topic());
        assertNull(rejected.stage());
        assertFalse(rejected.isBaseComplete());
    }

    @Test
    void optionalExtractionNeverReplacesTrustedBaseFacts()
    {
        ReplyEventFacts base = ReplyEventFacts.base(AgentKind.CODEX_CLI,
                EventKind.TURN_STOPPED);
        ReplyEventFacts extracted = new ReplyEventFacts(null, null, null, null, null, "test",
                "ended");
        ReplyEventFacts merged = base.withOptional(extracted);
        assertEquals(base.agent(), merged.agent());
        assertEquals(base.event(), merged.event());
        assertEquals(base.state(), merged.state());
        assertEquals(ReplyEventFacts.Topic.TEST.label(), merged.topic());
        assertTrue(merged.optionalContext().contains("主题：测试"));
    }

    @Test
    void conservativeTokenEstimatorSeparatesBaseAndOptionalBudgets()
    {
        assertEquals(0, ReplyTokenBudget.estimate(""));
        assertTrue(ReplyTokenBudget.estimate("a".repeat(300))
                <= ReplyTokenBudget.MAX_INPUT_TOKENS);
        StringBuilder wide = new StringBuilder();
        for (int index = 0; index < 600; index++)
        {
            wide.append('测');
        }
        assertTrue(ReplyTokenBudget.estimate(wide.toString())
                > ReplyTokenBudget.MAX_INPUT_TOKENS);
        assertTrue(ReplyTokenBudget.estimateMessages("固定指令", "事件事实")
                < ReplyTokenBudget.MAX_PROBE_INPUT_TOKENS);
    }

    @Test
    void providerCapabilityIsVerifiedOnlyForKnownCombinations()
    {
        assertTrue(ModelProviderCapability.resolve(
                "https://api.openai.com/v1/chat/completions", "gpt-4.1-mini", false)
                .verified());
        assertEquals(ModelProviderCapability.OutputCapField.MAX_COMPLETION_TOKENS,
                ModelProviderCapability.resolve(
                        "https://api.openai.com/v1/chat/completions", "gpt-4.1-mini", false)
                        .outputCapField());
        assertFalse(ModelProviderCapability.resolve(
                "https://api.openai.com/v1/chat/completions", "unknown-alias", false)
                .verified());
        assertFalse(ModelProviderCapability.resolve(
                "https://compatible.example/v1/chat/completions", "some-model", false)
                .verified());
        ModelProviderCapability.Capability deepSeek = ModelProviderCapability.resolve(
                "https://api.deepseek.com/chat/completions", "deepseek-flash", false);
        assertTrue(deepSeek.verified());
        assertTrue(deepSeek.disableThinking());
        assertEquals(ModelProviderCapability.OutputCapField.MAX_TOKENS,
                deepSeek.outputCapField());
        assertTrue(ModelProviderCapability.resolve(
                "http://127.0.0.1:1234/v1/chat/completions", "model", true).verified());
        assertFalse(ModelProviderCapability.resolve(
                "http://127.0.0.1:1234/v1/chat/completions", "model", false).verified());
    }

    @Test
    void temporaryElevationSharesOneEightSecondDeadlineAndRestoresPreference()
    {
        TemporaryElevationWindow window = new TemporaryElevationWindow();
        long first = window.begin("event-a", 1_000);
        assertEquals(9_000, window.deadlineMillis());
        long second = window.begin("event-b", 8_999);
        assertTrue(second > first);
        assertEquals(9_000, window.deadlineMillis());
        assertEquals("event-a", window.eventKey());
        assertTrue(window.active(8_999));
        assertFalse(window.active(9_000));
        assertTrue(window.effectiveTopmost(true, true, 9_000));
        assertFalse(window.effectiveTopmost(true, false, 9_000));
        assertFalse(window.effectiveTopmost(false, true, 1_000));

        window.begin("event-c", 9_000);
        assertEquals(17_000, window.deadlineMillis());
        window.end();
        assertFalse(window.active(9_001));
        assertFalse(window.effectiveTopmost(true, false, 9_001));
    }

    @Test
    void visualStateCarriesOneElevationGenerationWithoutLosingCompatibility()
    {
        ModelEntry entry = new ModelEntry();
        entry.key = "builtin/demo#idle";
        RendererVisualState state = RendererVisualState.iconOnly("测试")
                .withElevation(7, "event", 9_000);
        assertEquals(7, state.elevationGeneration());
        assertEquals("event", state.elevationEventId());
        assertEquals(9_000, state.elevatedUntilEpochMillis());
        assertNotEquals(0, state.petSizeDip());
    }
}
