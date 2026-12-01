package com.roaderagent.core;

import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.domain.InboundEvent;
import com.roaderagent.core.engine.EngineConfig;
import com.roaderagent.core.engine.SessionEngine;
import com.roaderagent.core.role.ReplyWordingPolicy;
import com.roaderagent.core.role.RoleCard;
import com.roaderagent.core.role.RoleCardParseResult;
import com.roaderagent.core.role.RoleCardParser;
import com.roaderagent.core.role.RoleEventCategory;
import com.roaderagent.core.role.RoleLineService;
import com.roaderagent.core.alert.AlertSettings;
import com.roaderagent.core.settings.AppSettings;
import com.roaderagent.core.store.InMemoryStore;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Role cards may change wording only. Facts and actions are outside the card.
 */
class RoleCardTest
{
    private static final String CALM = """
            {
              "name": "冷静助手",
              "address": "你",
              "commonPhrases": ["来源更新了，先核对事实。"],
              "examples": {
                "申请权限": ["有个请求等你确认，先看看它要访问哪里。"],
                "本轮结束": ["这一轮结束了，结果以来源为准。"],
                "关键进度": ["来源报告了一步新进展。"],
                "失败": ["来源报告了一个错误。"]
              }
            }
            """;

    private static final String LIVELY = """
            {
              "name": "活泼助手",
              "address": "你",
              "commonPhrases": ["有新消息啦！"],
              "examples": {
                "申请权限": ["这边有个权限请求，等你来点个头！"],
                "本轮结束": ["这一轮结束啦，快去看看结果！"],
                "关键进度": ["有新进度，冲呀！"],
                "失败": ["哎呀，来源报错了。"]
              }
            }
            """;

    @Test
    void twoCardsProduceDifferentLinesForSameEvent()
    {
        RoleCard calm = RoleCardParser.parse(CALM, "json", "calm").card();
        RoleCard lively = RoleCardParser.parse(LIVELY, "json", "lively").card();
        RoleLineService service = new RoleLineService();
        String calmLine = service.lineFor(calm, EventKind.PERMISSION_REQUEST, "evt-1", "Claude Code", "demo");
        String livelyLine = service.lineFor(lively, EventKind.PERMISSION_REQUEST, "evt-1", "Claude Code", "demo");
        assertNotNull(calmLine);
        assertNotNull(livelyLine);
        assertNotEquals(calmLine, livelyLine);
        assertFalse(ReplyWordingPolicy.containsDirective(calmLine));
        assertFalse(ReplyWordingPolicy.containsDirective(livelyLine));
    }

    @Test
    void invalidJsonKeepsCallerCardAndReportsFieldError()
    {
        RoleCard existing = RoleCardParser.parse(CALM, "json", "calm").card();
        RoleCardParseResult result = RoleCardParser.parse("{\"name\": 3, \"examples\": []}",
                "json", "bad");
        assertFalse(result.valid());
        assertFalse(result.errors().isEmpty());
        assertNotNull(existing, "caller can keep the previous card");
        assertEquals("冷静助手", existing.name);
        assertTrue(result.errorSummary().contains("name") || result.errorSummary().contains("examples"));
    }

    @Test
    void markdownImportWorksOfflineWithoutNetwork()
    {
        String markdown = """
                # 离线角色

                称呼：你
                语气：简短

                ## 申请权限
                - 有个请求，先看来源。

                ## 本轮结束
                - 这一轮结束了。
                """;
        RoleCardParseResult result = RoleCardParser.parse(markdown, "markdown", "md-1");
        assertTrue(result.valid(), result.errorSummary());
        assertEquals("离线角色", result.card().name);
        assertTrue(result.card().examplesFor(RoleEventCategory.PERMISSION).size() >= 1);
        RoleLineService service = new RoleLineService();
        String line = service.lineFor(result.card(), EventKind.PERMISSION_REQUEST, "x", "Codex CLI", "demo");
        assertTrue(line.contains("请求"));
    }

    @Test
    void bannedPhraseFallsBackToNeutralTemplate()
    {
        RoleCard card = RoleCard.neutral();
        card.id = "banned";
        card.examples.put("申请权限", List.of("保证成功，点确认。"));
        card.bannedPhrases = List.of("保证成功");
        String line = new RoleLineService().lineFor(card, EventKind.PERMISSION_REQUEST,
                "x", "Codex CLI", "demo");
        assertFalse(line.contains("保证成功"));
        assertTrue(line.length() > 0);
    }

    @Test
    void cardNeverChangesEventFactsInAlert()
    {
        AppSettings app = AppSettings.defaults();
        InboundEvent event = TestFixtures.event(AgentKind.CLAUDE_CODE, "conn", "session",
                EventKind.PERMISSION_REQUEST, "req-1", "e1", "d1", Instant.now(), 1L,
                "model", "project", "工具权限请求：Bash");
        SessionEngine engine = new SessionEngine(new InMemoryStore(), Clock.fixed(Instant.now(), ZoneOffset.UTC),
                EngineConfig.defaults());
        engine.setActiveRoleCard(RoleCardParser.parse(LIVELY, "json", "lively").card());
        var result = engine.ingest(event, AlertSettings.from(app), false);
        assertNotNull(result.alert());
        assertTrue(result.alert().factLine().contains("权限请求"));
        assertFalse(result.alert().factLine().contains("Bash"),
                "Agent-level facts never include tool or command detail");
        assertFalse(result.alert().factLine().contains("project"));
        assertFalse(result.alert().factLine().contains("session"));
        assertFalse(result.alert().factLine().contains("点个头"));
        assertFalse(ReplyWordingPolicy.containsDirective(result.alert().roleLine()));
    }
}
