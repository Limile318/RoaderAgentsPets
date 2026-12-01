package com.roaderagent.core;

import com.roaderagent.core.role.ReplyFilterRules;
import com.roaderagent.core.role.ReplyLimits;
import com.roaderagent.core.role.RoleEventCategory;
import com.roaderagent.core.settings.AppSettings;
import com.roaderagent.core.util.Json;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Old settings without v3.4 fields load with the documented defaults, and saved filter/limit/
 * test-mode fields survive a JSON round trip.
 */
class ReplySettingsPersistenceTest
{
    @Test
    void missingReplyFieldsUseV34Defaults() throws Exception
    {
        AppSettings settings = Json.mapper().readValue("{}", AppSettings.class);
        assertEquals(10, settings.replyLimits().charsPerLine());
        assertEquals(2, settings.replyLimits().maxLines());
        assertFalse(settings.testMode);
        assertNull(settings.filterRules);
        assertEquals(ReplyFilterRules.defaults().normalized(),
                settings.effectiveFilterRules());
    }

    @Test
    void invalidStoredLimitsFallBackToTenByTwo() throws Exception
    {
        AppSettings settings = Json.mapper().readValue(
                "{\"maxCharsPerLine\":0,\"maxLines\":99}", AppSettings.class);
        ReplyLimits limits = settings.replyLimits();
        assertEquals(10, limits.charsPerLine());
        assertEquals(2, limits.maxLines());
    }

    @Test
    void filterLimitsAndTestModeRoundTrip() throws Exception
    {
        AppSettings settings = AppSettings.defaults();
        ReplyFilterRules rules = new ReplyFilterRules();
        rules.commonBanned = new ArrayList<>(List.of("我会", "建议"));
        rules.eventBanned.put(RoleEventCategory.TURN_END.name(),
                new ArrayList<>(List.of("失败")));
        rules.presets.put(RoleEventCategory.PERMISSION.name(), "有请求等待。");
        settings.filterRules = rules;
        settings.maxCharsPerLine = 20;
        settings.maxLines = 10;
        settings.testMode = true;

        AppSettings restored = Json.mapper().readValue(
                Json.mapper().writeValueAsString(settings), AppSettings.class);
        assertEquals(rules.normalized(), restored.effectiveFilterRules());
        assertEquals(20, restored.replyLimits().charsPerLine());
        assertEquals(10, restored.replyLimits().maxLines());
        assertTrue(restored.testMode);
    }

    @Test
    void enhancementConsentAndEndpointBindingRoundTrip() throws Exception
    {
        AppSettings settings = AppSettings.defaults();
        settings.modelReply.enabled = true;
        settings.modelReply.endpoint = "https://api.example.com/v1/chat/completions";
        settings.modelReply.model = "model";
        settings.modelReply.enhancementEnabled = true;
        settings.modelReply.enhancementEndpoint = settings.modelReply.endpoint;
        settings.modelReply.enhancementAgreedAt = java.time.Instant.parse(
                "2026-12-01T00:00:00Z");

        AppSettings restored = Json.mapper().readValue(
                Json.mapper().writeValueAsString(settings), AppSettings.class);
        assertTrue(restored.modelReply.enhancementEnabled);
        assertEquals(settings.modelReply.endpoint, restored.modelReply.enhancementEndpoint);
        assertEquals(settings.modelReply.enhancementAgreedAt,
                restored.modelReply.enhancementAgreedAt);

        AppSettings legacy = Json.mapper().readValue("{}", AppSettings.class);
        assertFalse(legacy.modelReply.enhancementEnabled);
        assertNull(legacy.modelReply.enhancementEndpoint);
    }
}
