package com.roaderagent.core;

import com.roaderagent.core.alert.AlertPriority;
import com.roaderagent.core.role.ReplyComposer;
import com.roaderagent.core.role.ReplyDisplayArbiter;
import com.roaderagent.core.role.ReplyFilterRules;
import com.roaderagent.core.role.ReplyLinePolicy;
import com.roaderagent.core.role.ReplyLimits;
import com.roaderagent.core.role.ReplyMarkdown;
import com.roaderagent.core.role.RoleCard;
import com.roaderagent.core.role.RoleEventCategory;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v3.4 filter defaults, Markdown import, Unicode limits, final validation, fallback order and
 * the one-display arbiter.
 */
class ReplyOptimizationTest
{
    private ReplyLinePolicy.Result evaluate(String text, RoleEventCategory category,
            RoleLimitsPair limits)
    {
        return ReplyLinePolicy.evaluate(text, category, RoleCard.neutral(),
                ReplyFilterRules.defaults(), new ReplyLimits(limits.chars(), limits.lines()));
    }

    private record RoleLimitsPair(int chars, int lines)
    {
    }

    @Test
    void defaultsFollowTheWordingPolicyMarkers()
    {
        ReplyFilterRules rules = ReplyFilterRules.defaults();
        assertTrue(rules.commonBanned.contains("建议"));
        assertTrue(rules.eventBanned.get(RoleEventCategory.TURN_END.name()).contains("失败"));
        assertFalse(rules.eventBanned.containsKey(RoleEventCategory.PERMISSION.name()));
        assertEquals(ReplyLimits.DEFAULT_CHARS_PER_LINE,
                new ReplyLimits(ReplyLimits.DEFAULT_CHARS_PER_LINE, 2).charsPerLine());
    }

    @Test
    void markdownRoundTripAcceptsBomAndCrlf()
    {
        ReplyFilterRules rules = new ReplyFilterRules();
        rules.commonBanned.add("我会");
        rules.eventBanned.put(RoleEventCategory.TURN_END.name(), new java.util.ArrayList<>(
                List.of("失败", "FATAL")));
        rules.presets.put(RoleEventCategory.TURN_END.name(), "第一行\n  第二行");
        String document = "\uFEFF" + ReplyMarkdown.render(rules).replace("\n", "\r\n");
        ReplyMarkdown.Result parsed = ReplyMarkdown.parse(document);
        assertTrue(parsed.valid(), parsed.summary());
        assertEquals(rules.normalized(), parsed.rules());
    }

    @Test
    void markdownRejectsDuplicatesUnknownKeysOrphansAndOutsideContent()
    {
        String valid = ReplyMarkdown.render(ReplyFilterRules.defaults());
        ReplyMarkdown.Result duplicateSection = ReplyMarkdown.parse(valid
                + "\n## 通用禁用表达\n- 重复\n");
        assertFalse(duplicateSection.valid());
        assertTrue(duplicateSection.summary().contains("重复"));

        ReplyMarkdown.Result unknownKey = ReplyMarkdown.parse(
                valid.replace("### TURN_END", "### UNKNOWN_EVENT"));
        assertFalse(unknownKey.valid());
        assertTrue(unknownKey.summary().contains("UNKNOWN_EVENT"));

        ReplyMarkdown.Result orphan = ReplyMarkdown.parse(valid + "\n  孤立续行\n");
        assertFalse(orphan.valid());
        assertTrue(orphan.summary().contains("孤立续行"));

        ReplyMarkdown.Result outside = ReplyMarkdown.parse(valid + "\n普通正文\n");
        assertFalse(outside.valid());
        assertTrue(outside.summary().contains("不在结构内"));

        ReplyMarkdown.Result missingSection = ReplyMarkdown.parse("## 通用禁用表达\n- 我会\n");
        assertFalse(missingSection.valid());
        assertTrue(missingSection.summary().contains("缺少二级标题"));
    }

    @Test
    void wordsFoldCaseAndDedupe()
    {
        ReplyFilterRules rules = new ReplyFilterRules();
        rules.commonBanned = new java.util.ArrayList<>(List.of("FATAL", " fatal ", "", "Fatal"));
        ReplyFilterRules normalized = rules.normalized();
        assertEquals(1, normalized.commonBanned.size());
        assertEquals("FATAL", normalized.commonBanned.get(0));
    }

    @Test
    void graphemeClustersCountAsOneVisibleCharacter()
    {
        assertEquals(1, ReplyLinePolicy.visibleLength("👍🏽"));
        assertEquals(1, ReplyLinePolicy.visibleLength("👨‍👩‍👧"));
        assertEquals(1, ReplyLinePolicy.visibleLength("e\u0301"));
        assertEquals(3, ReplyLinePolicy.visibleLength("一👍🏽e\u0301"));
        assertEquals(2, ReplyLinePolicy.wrap("👍🏽👨‍👩‍👧", 1, 2).size());
        assertEquals(0, ReplyLinePolicy.visibleLength("……。"));
        assertEquals(4, ReplyLinePolicy.visibleLength("本轮结束。"));
    }

    @Test
    void punctuationDoesNotConsumeCharacterSlots()
    {
        String tenWords = "一二三四五六七八九十。";
        assertEquals(10, ReplyLinePolicy.visibleLength(tenWords));
        ReplyLinePolicy.Result accepted = evaluate(tenWords, RoleEventCategory.PROGRESS,
                new RoleLimitsPair(10, 1));
        assertTrue(accepted.accepted());
        assertEquals(1, accepted.lines().size());
        assertEquals(tenWords, accepted.lines().get(0));
        assertTrue(ReplyLinePolicy.isPunctuation("…"));
        assertTrue(ReplyLinePolicy.isPunctuation("。"));
        assertTrue(ReplyLinePolicy.isPunctuation("（"));
        assertFalse(ReplyLinePolicy.isPunctuation("一"));
    }

    @Test
    void exactCapacityIsAcceptedAndOneMoreGraphemeIsRejected()
    {
        String twenty = "一二三四五六七八九十一二三四五六七八九十。";
        assertEquals(20, ReplyLinePolicy.visibleLength(twenty));
        ReplyLinePolicy.Result accepted = evaluate(twenty, RoleEventCategory.PROGRESS,
                new RoleLimitsPair(10, 2));
        assertTrue(accepted.accepted());
        assertEquals(2, accepted.lines().size());

        String twentyOne = "一二三四五六七八九十一二三四五六七八九十一。";
        assertEquals(21, ReplyLinePolicy.visibleLength(twentyOne));
        ReplyLinePolicy.Result rejected = evaluate(twentyOne, RoleEventCategory.PROGRESS,
                new RoleLimitsPair(10, 2));
        assertFalse(rejected.accepted());
        assertEquals(ReplyLinePolicy.Reason.LENGTH_EXCEEDED, rejected.reason());
    }

    @Test
    void explicitAndAutomaticWrappingShareTheLineLimit()
    {
        String combined = "一二三四五六七八九十\n十一。";
        assertTrue(evaluate(combined, RoleEventCategory.PROGRESS,
                new RoleLimitsPair(10, 2)).accepted());
        assertEquals(ReplyLinePolicy.Reason.LENGTH_EXCEEDED,
                evaluate(combined, RoleEventCategory.PROGRESS,
                        new RoleLimitsPair(10, 1)).reason());
    }

    @Test
    void explicitLineBreaksAreReflowedToFillEachLine()
    {
        ReplyLinePolicy.Result result = evaluate("一二三四五\n六七八九十。",
                RoleEventCategory.PROGRESS, new RoleLimitsPair(10, 2));
        assertTrue(result.accepted());
        assertEquals(1, result.lines().size());
        assertEquals("一二三四五六七八九十。", result.lines().get(0));
        assertEquals(10, ReplyLinePolicy.visibleLength(result.lines().get(0)));

        ReplyLinePolicy.Result single = evaluate("一\n二。", RoleEventCategory.PROGRESS,
                new RoleLimitsPair(10, 2));
        assertTrue(single.accepted());
        assertEquals(1, single.lines().size());
        assertEquals("一二。", single.lines().get(0));
    }

    @Test
    void incompleteOrStructuredTextIsRejected()
    {
        assertEquals(ReplyLinePolicy.Reason.INCOMPLETE,
                evaluate("这一轮还没说完", RoleEventCategory.TURN_END,
                        new RoleLimitsPair(10, 2)).reason());
        assertEquals(ReplyLinePolicy.Reason.INCOMPLETE,
                evaluate("他说“还没结束。", RoleEventCategory.TURN_END,
                        new RoleLimitsPair(10, 2)).reason());
        assertEquals(ReplyLinePolicy.Reason.INVALID_FORMAT,
                evaluate("```\n代码\n```", RoleEventCategory.PROGRESS,
                        new RoleLimitsPair(10, 2)).reason());
        assertEquals(ReplyLinePolicy.Reason.INVALID_FORMAT,
                evaluate("- 一条列表", RoleEventCategory.PROGRESS,
                        new RoleLimitsPair(10, 2)).reason());
        assertEquals(ReplyLinePolicy.Reason.INVALID_FORMAT,
                evaluate("第一行。\n\n第二行。", RoleEventCategory.PROGRESS,
                        new RoleLimitsPair(10, 2)).reason());
    }

    @Test
    void rulesMatchAcrossExplicitNewlinesAndCardBannedPhrases()
    {
        assertEquals(ReplyLinePolicy.Reason.RULE_HIT,
                evaluate("失\n败。", RoleEventCategory.TURN_END,
                        new RoleLimitsPair(10, 2)).reason());
        RoleCard card = RoleCard.neutral();
        card.bannedPhrases = List.of("保证成功");
        ReplyLinePolicy.Result result = ReplyLinePolicy.evaluate("保证成功。",
                RoleEventCategory.PROGRESS, card, ReplyFilterRules.defaults(),
                new ReplyLimits(10, 2));
        assertEquals(ReplyLinePolicy.Reason.RULE_HIT, result.reason());
    }

    @Test
    void directivesAndSensitiveDetailsAreRejected()
    {
        assertEquals(ReplyLinePolicy.Reason.RULE_HIT,
                evaluate("你可以看看。", RoleEventCategory.PERMISSION,
                        new RoleLimitsPair(10, 2)).reason());
        assertEquals(ReplyLinePolicy.Reason.INVALID_FORMAT,
                evaluate("C:\\work\\demo 结束了。", RoleEventCategory.PROGRESS,
                        new RoleLimitsPair(10, 2)).reason());
        assertEquals(ReplyLinePolicy.Reason.INVALID_FORMAT,
                evaluate("{project} 更新了。", RoleEventCategory.PROGRESS,
                        new RoleLimitsPair(10, 2)).reason());
    }

    @Test
    void normalTurnEndCannotBecomeFailureOrWholeSuccessButFailureEventCan()
    {
        assertEquals(ReplyLinePolicy.Reason.RULE_HIT,
                evaluate("这一轮失败了。", RoleEventCategory.TURN_END,
                        new RoleLimitsPair(10, 2)).reason());
        assertEquals(ReplyLinePolicy.Reason.FACT_MISMATCH,
                evaluate("任务成功了。", RoleEventCategory.TURN_END,
                        new RoleLimitsPair(10, 2)).reason());
        assertTrue(evaluate("来源报告失败。", RoleEventCategory.FAILURE,
                new RoleLimitsPair(10, 2)).accepted());
        assertTrue(evaluate("这一轮结束了。", RoleEventCategory.TURN_END,
                new RoleLimitsPair(10, 2)).accepted());
    }

    @Test
    void fallbackOrderIsPresetThenRoleCardThenBuiltinThenEllipsis()
    {
        RoleCard card = RoleCard.neutral();
        ReplyFilterRules rules = ReplyFilterRules.defaults();
        rules.presets.put(RoleEventCategory.TURN_END.name(), "预设结束。");
        ReplyComposer.Selection preset = ReplyComposer.fallback(RoleEventCategory.TURN_END,
                card, rules, new ReplyLimits(10, 2), "seed", "Codex");
        assertEquals(ReplyComposer.Source.PRESET, preset.source());
        assertEquals(List.of("预设结束。"), preset.lines());

        rules.presets.put(RoleEventCategory.TURN_END.name(), "没有标点");
        ReplyComposer.Selection role = ReplyComposer.fallback(RoleEventCategory.TURN_END,
                card, rules, new ReplyLimits(10, 2), "seed", "Codex");
        assertEquals(ReplyComposer.Source.ROLE_CARD, role.source());

        ReplyComposer.Selection builtin = ReplyComposer.fallback(RoleEventCategory.TURN_END,
                card, rules, new ReplyLimits(5, 1), "seed", "Codex");
        assertEquals(ReplyComposer.Source.BUILTIN, builtin.source());
        assertEquals(List.of("本轮结束。"), builtin.lines());

        ReplyComposer.Selection ellipsis = ReplyComposer.fallback(RoleEventCategory.TURN_END,
                card, rules, new ReplyLimits(1, 1), "seed", "Codex");
        assertEquals(ReplyComposer.Source.ELLIPSIS, ellipsis.source());
        assertEquals(List.of("…"), ellipsis.lines());
    }

    @Test
    void modelCandidateUsesTheSameValidator()
    {
        ReplyComposer.Attempt accepted = ReplyComposer.tryModel("这边有一个请求正在等待。",
                RoleEventCategory.PERMISSION, RoleCard.neutral(),
                ReplyFilterRules.defaults(), new ReplyLimits(10, 2));
        assertTrue(accepted.accepted());
        assertEquals(ReplyComposer.Source.MODEL, accepted.selection().source());

        ReplyComposer.Attempt filtered = ReplyComposer.tryModel("我先盯着。",
                RoleEventCategory.PERMISSION, RoleCard.neutral(),
                ReplyFilterRules.defaults(), new ReplyLimits(10, 2));
        assertFalse(filtered.accepted());
        assertEquals(ReplyLinePolicy.Reason.RULE_HIT, filtered.reason());
    }

    @Test
    void arbiterDedupesAndReplacesByPriority()
    {
        ReplyDisplayArbiter arbiter = new ReplyDisplayArbiter();
        ReplyDisplayArbiter.Decision high = arbiter.begin("evt-high", AlertPriority.HIGH,
                true, true, 1000);
        assertEquals(ReplyDisplayArbiter.Begin.WAIT, high.action());
        long highToken = high.slot().token();

        ReplyDisplayArbiter.Decision duplicate = arbiter.begin("evt-high",
                AlertPriority.HIGH, true, true, 2000);
        assertEquals(ReplyDisplayArbiter.Begin.IGNORE_DUPLICATE, duplicate.action());

        ReplyDisplayArbiter.Decision lower = arbiter.begin("evt-normal",
                AlertPriority.NORMAL, true, true, 3000);
        assertEquals(ReplyDisplayArbiter.Begin.IGNORE_LOWER, lower.action());

        ReplyDisplayArbiter.Decision replacement = arbiter.begin("evt-high-2",
                AlertPriority.HIGH, true, false, 4000);
        assertEquals(ReplyDisplayArbiter.Begin.SHOW_NOW, replacement.action());
        assertEquals(highToken, replacement.replacedToken());

        ReplyDisplayArbiter.Decision noDisplay = arbiter.begin("evt-suppressed",
                AlertPriority.HIGH, false, true, 5000);
        assertEquals(ReplyDisplayArbiter.Begin.IGNORE_NO_DISPLAY, noDisplay.action());
        assertTrue(arbiter.wasHandled("evt-suppressed"));
    }

    @Test
    void arbiterUsesCompletionTimeAndExactSixtySecondBoundary()
    {
        ReplyDisplayArbiter arbiter = new ReplyDisplayArbiter();
        long start = 1_000_000_000_000L;
        ReplyDisplayArbiter.Decision decision = arbiter.begin("evt", AlertPriority.HIGH,
                true, true, start);
        long token = decision.slot().token();
        assertTrue(arbiter.complete(token,
                start + ReplyDisplayArbiter.MODEL_BUDGET_NANOS - 1));
        assertFalse(arbiter.complete(token, start + 1));

        ReplyDisplayArbiter second = new ReplyDisplayArbiter();
        ReplyDisplayArbiter.Decision pending = second.begin("evt", AlertPriority.HIGH,
                true, true, start);
        assertFalse(second.complete(pending.slot().token(),
                start + ReplyDisplayArbiter.MODEL_BUDGET_NANOS));
        assertTrue(second.timeout(pending.slot().token(),
                start + ReplyDisplayArbiter.MODEL_BUDGET_NANOS));
        assertFalse(second.complete(pending.slot().token(), start + 1));
        assertEquals(ReplyDisplayArbiter.Begin.IGNORE_DUPLICATE,
                second.begin("evt", AlertPriority.HIGH, true, true, start + 1).action());
    }

    @Test
    void arbiterInvalidationRejectsLateResults()
    {
        ReplyDisplayArbiter arbiter = new ReplyDisplayArbiter();
        ReplyDisplayArbiter.Decision decision = arbiter.begin("evt", AlertPriority.HIGH,
                true, true, 0);
        long token = decision.slot().token();
        assertEquals(token, arbiter.invalidate());
        assertFalse(arbiter.complete(token, 1));
        assertFalse(arbiter.timeout(token, ReplyDisplayArbiter.MODEL_BUDGET_NANOS + 1));
    }
}
