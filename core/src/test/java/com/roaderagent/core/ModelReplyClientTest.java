package com.roaderagent.core;

import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.role.ModelReplyClient;
import com.roaderagent.core.role.ReplyEventFacts;
import com.roaderagent.core.role.ReplyLimits;
import com.roaderagent.core.role.RoleCard;
import com.roaderagent.core.settings.ModelReplySettings;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Chat Completions protocol, response-shape handling, bounded bodies, probe categories and
 * request minimisation. Wording validation is covered by the shared final validator.
 */
class ModelReplyClientTest
{
    private ModelReplySettings settings(int port)
    {
        ModelReplySettings settings = new ModelReplySettings();
        settings.enabled = true;
        settings.endpoint = "http://127.0.0.1:" + port + "/v1/chat/completions";
        settings.model = "test-model";
        return settings;
    }

    private HttpServer server(int status, String body, AtomicReference<String> captured)
            throws Exception
    {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange ->
        {
            String request = new String(exchange.getRequestBody().readAllBytes(),
                    StandardCharsets.UTF_8);
            captured.set(request);
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return server;
    }

    private ModelReplyClient client()
    {
        return new ModelReplyClient(java.time.Duration.ofSeconds(5), true);
    }

    @Test
    void sendsOnlyRoleFieldsEventStateAndLimits() throws Exception
    {
        AtomicReference<String> captured = new AtomicReference<>();
        HttpServer server = server(200,
                "{\"choices\":[{\"message\":{\"content\":\"这边有个请求，等你确认。\"},"
                        + "\"finish_reason\":\"stop\"}]}",
                captured);
        try
        {
            RoleCard card = RoleCard.neutral();
            card.name = "路路";
            card.tone = "冷静";
            ModelReplyClient.Result result = client().complete(
                    settings(server.getAddress().getPort()), "secret-key", card,
                    EventKind.PERMISSION_REQUEST, "PERMISSION_REQUEST", new ReplyLimits(10, 2));
            assertTrue(result.isOk(), result.detail());
            assertEquals("这边有个请求，等你确认。", result.text());
            assertTrue(captured.get().contains("PERMISSION_REQUEST"));
            assertTrue(captured.get().contains("每行填满 10 个非标点字符"));
            assertFalse(captured.get().contains("secret-key"));
            assertFalse(captured.get().contains("C:\\\\work"));
            assertFalse(captured.get().contains("ses_"));
        }
        finally
        {
            server.stop(0);
        }
    }

    @Test
    void authRateLimitAndRedirectAreReportedWithoutSecret() throws Exception
    {
        HttpServer auth = server(401, "{\"error\":\"no\"}", new AtomicReference<>());
        try
        {
            ModelReplyClient.Result result = client().complete(settings(auth.getAddress().getPort()),
                    "secret", RoleCard.neutral(), EventKind.ERROR, "ERROR");
            assertEquals(ModelReplyClient.Status.AUTH, result.status());
            assertFalse(result.detail().contains("secret"));
        }
        finally
        {
            auth.stop(0);
        }
        HttpServer rate = server(429, "{}", new AtomicReference<>());
        try
        {
            assertEquals(ModelReplyClient.Status.RATE_LIMIT,
                    client().complete(settings(rate.getAddress().getPort()), "secret",
                            RoleCard.neutral(), EventKind.ERROR, "ERROR").status());
        }
        finally
        {
            rate.stop(0);
        }
        HttpServer redirect = server(302, "", new AtomicReference<>());
        try
        {
            ModelReplyClient.Result result = client().complete(
                    settings(redirect.getAddress().getPort()), "secret", RoleCard.neutral(),
                    EventKind.ERROR, "ERROR");
            assertEquals(ModelReplyClient.Status.INVALID_CONFIG, result.status());
        }
        finally
        {
            redirect.stop(0);
        }
    }

    @Test
    void nonSuccessHttpDetailIsSafeAndFixed() throws Exception
    {
        HttpServer server = server(404,
                "{\"error\":{\"message\":\"model demo not found; key sk-secret123\"}}",
                new AtomicReference<>());
        try
        {
            ModelReplyClient.Result result = client().complete(
                    settings(server.getAddress().getPort()), "secret", RoleCard.neutral(),
                    EventKind.PROGRESS, "RUNNING");
            assertEquals(ModelReplyClient.Status.NETWORK, result.status());
            assertEquals("服务返回异常状态", result.detail());
            assertFalse(result.detail().contains("sk-secret123"));
        }
        finally
        {
            server.stop(0);
        }
    }

    @Test
    void truncatedContentFilteredAndToolCallResponsesAreRejected() throws Exception
    {
        String length = "{\"choices\":[{\"message\":{\"content\":\"半句话\"},"
                + "\"finish_reason\":\"length\"}]}";
        HttpServer lengthServer = server(200, length, new AtomicReference<>());
        try
        {
            assertEquals(ModelReplyClient.Status.FORMAT,
                    client().complete(settings(lengthServer.getAddress().getPort()), "k",
                            RoleCard.neutral(), EventKind.PROGRESS, "RUNNING").status());
        }
        finally
        {
            lengthServer.stop(0);
        }
        String tools = "{\"choices\":[{\"message\":{\"content\":null,"
                + "\"tool_calls\":[{\"id\":\"x\"}]},\"finish_reason\":\"tool_calls\"}]}";
        HttpServer toolServer = server(200, tools, new AtomicReference<>());
        try
        {
            assertEquals(ModelReplyClient.Status.FORMAT,
                    client().complete(settings(toolServer.getAddress().getPort()), "k",
                            RoleCard.neutral(), EventKind.PROGRESS, "RUNNING").status());
        }
        finally
        {
            toolServer.stop(0);
        }
        String filtered = "{\"choices\":[{\"message\":{\"content\":\"这条\"},"
                + "\"finish_reason\":\"content_filter\"}]}";
        HttpServer filterServer = server(200, filtered, new AtomicReference<>());
        try
        {
            assertEquals(ModelReplyClient.Status.FORMAT,
                    client().complete(settings(filterServer.getAddress().getPort()), "k",
                            RoleCard.neutral(), EventKind.PROGRESS, "RUNNING").status());
        }
        finally
        {
            filterServer.stop(0);
        }
    }

    @Test
    void nonStringContentAndOversizedBodyAreRejected() throws Exception
    {
        String array = "{\"choices\":[{\"message\":{\"content\":[{\"type\":\"text\","
                + "\"text\":\"hi\"}]}}]}";
        HttpServer arrayServer = server(200, array, new AtomicReference<>());
        try
        {
            assertEquals(ModelReplyClient.Status.FORMAT,
                    client().complete(settings(arrayServer.getAddress().getPort()), "k",
                            RoleCard.neutral(), EventKind.PROGRESS, "RUNNING").status());
        }
        finally
        {
            arrayServer.stop(0);
        }
        StringBuilder huge = new StringBuilder("{\"choices\":[{\"message\":{\"content\":\"");
        huge.append("x".repeat(ModelReplyClient.MAX_RESPONSE_BYTES + 1024));
        huge.append("\"}}]}");
        HttpServer hugeServer = server(200, huge.toString(), new AtomicReference<>());
        try
        {
            assertEquals(ModelReplyClient.Status.FORMAT,
                    client().complete(settings(hugeServer.getAddress().getPort()), "k",
                            RoleCard.neutral(), EventKind.PROGRESS, "RUNNING").status());
        }
        finally
        {
            hugeServer.stop(0);
        }
    }

    @Test
    void turnEndPromptStatesNormalCompletion() throws Exception
    {
        AtomicReference<String> captured = new AtomicReference<>();
        HttpServer server = server(200,
                "{\"choices\":[{\"message\":{\"content\":\"这一轮结束了。\"},"
                        + "\"finish_reason\":\"stop\"}]}",
                captured);
        try
        {
            ModelReplyClient.Result result = client().complete(
                    settings(server.getAddress().getPort()), "key", RoleCard.neutral(),
                    EventKind.TURN_STOPPED, "TURN_STOPPED");
            assertTrue(result.isOk(), result.detail());
            assertTrue(captured.get().contains("正常结束"));
            assertTrue(captured.get().contains("不是失败"));
        }
        finally
        {
            server.stop(0);
        }
    }

    @Test
    void eventFactsRequestBodyContainsOnlyWhitelistedLabels()
            throws Exception
    {
        AtomicReference<String> captured = new AtomicReference<>();
        HttpServer server = server(200,
                "{\"choices\":[{\"message\":{\"content\":\"本轮结束。\"},"
                        + "\"finish_reason\":\"stop\"}]}",
                captured);
        try
        {
            ReplyEventFacts facts = new ReplyEventFacts("Codex", "TURN_STOPPED", "ENDED",
                    null, null, "test", "ended");
            ModelReplyClient.Result result = client().complete(settings(server.getAddress()
                    .getPort()), "key", RoleCard.neutral(), EventKind.TURN_STOPPED,
                    "TURN_STOPPED", ReplyLimits.defaults(), facts);
            assertTrue(result.isOk(), result.detail());
            assertTrue(result.optionalContextSent());
            assertTrue(captured.get().contains("事件：TURN_STOPPED"));
            assertTrue(captured.get().contains("主题：测试"));
            assertTrue(captured.get().contains("正常结束"));
            assertFalse(captured.get().contains("session"));
            assertFalse(captured.get().contains("secret"));
        }
        finally
        {
            server.stop(0);
        }
    }

    @Test
    void unknownProviderCapabilityFallsBackBeforeAnyRequest()
    {
        ModelReplySettings settings = new ModelReplySettings();
        settings.enabled = true;
        settings.endpoint = "https://compatible.example/v1/chat/completions";
        settings.model = "some-model";
        ModelReplyClient.Result result = new ModelReplyClient().complete(settings, "key",
                RoleCard.neutral(), EventKind.TURN_STOPPED, "TURN_STOPPED");
        assertEquals(ModelReplyClient.Status.BUDGET_UNVERIFIED, result.status());
        assertTrue(result.detail().contains("硬上限"));
        assertFalse(result.detail().contains("key"));
    }

    @Test
    void providerReportedUsageOverTheBudgetRejectsTheCandidate() throws Exception
    {
        AtomicReference<String> captured = new AtomicReference<>();
        HttpServer server = server(200,
                "{\"choices\":[{\"message\":{\"content\":\"本轮结束。\"},"
                        + "\"finish_reason\":\"stop\"}],"
                        + "\"usage\":{\"prompt_tokens\":501,\"completion_tokens\":12}}",
                captured);
        try
        {
            ModelReplyClient client = client();
            ModelReplyClient.Result result = client.complete(settings(server.getAddress()
                    .getPort()), "key", RoleCard.neutral(), EventKind.TURN_STOPPED,
                    "TURN_STOPPED");
            assertEquals(ModelReplyClient.Status.BUDGET_UNVERIFIED, result.status());
            assertEquals(501, result.inputTokens());
            assertEquals(12, result.outputTokens());
            assertEquals("供应商报告", result.usageSource());
            String firstBody = captured.get();
            ModelReplyClient.Result second = client.complete(settings(server.getAddress()
                    .getPort()), "key", RoleCard.neutral(), EventKind.TURN_STOPPED,
                    "TURN_STOPPED");
            assertEquals(ModelReplyClient.Status.BUDGET_UNVERIFIED, second.status());
            assertTrue(second.detail().contains("已停用"));
            assertEquals(firstBody, captured.get());
        }
        finally
        {
            server.stop(0);
        }
    }

    @Test
    void overlongOrPathLikeRoleFieldsAreOmittedFromTheRequest() throws Exception
    {
        AtomicReference<String> captured = new AtomicReference<>();
        HttpServer server = server(200,
                "{\"choices\":[{\"message\":{\"content\":\"本轮结束。\"},"
                        + "\"finish_reason\":\"stop\"}]}",
                captured);
        try
        {
            RoleCard card = RoleCard.neutral();
            card.name = "测".repeat(600);
            card.tone = "C:\\secret\\role\\path";
            ModelReplyClient.Result result = client().complete(settings(server.getAddress()
                    .getPort()), "key", card, EventKind.TURN_STOPPED, "TURN_STOPPED");
            assertTrue(result.isOk(), result.detail());
            assertFalse(captured.get().contains("测测测"));
            assertFalse(captured.get().contains("secret"));
        }
        finally
        {
            server.stop(0);
        }
    }

    @Test
    void probeMapsSuccessAuthRateAndInvalidFormat()
            throws Exception
    {
        AtomicReference<String> captured = new AtomicReference<>();
        HttpServer success = server(200,
                "{\"choices\":[{\"message\":{\"content\":\"连接正常\"}}]}", captured);
        try
        {
            ModelReplyClient.ProbeResult result = client().probe(
                    settings(success.getAddress().getPort()), "key");
            assertEquals(ModelReplyClient.ProbeStatus.SUCCESS, result.status());
            assertTrue(captured.get().contains("连接测试"));
            assertFalse(captured.get().contains("角色名"));
            assertFalse(captured.get().contains("PERMISSION_REQUEST"));
        }
        finally
        {
            success.stop(0);
        }
        HttpServer auth = server(403, "{}", new AtomicReference<>());
        try
        {
            assertEquals(ModelReplyClient.ProbeStatus.AUTH,
                    client().probe(settings(auth.getAddress().getPort()), "key").status());
        }
        finally
        {
            auth.stop(0);
        }
        HttpServer rate = server(429, "{}", new AtomicReference<>());
        try
        {
            assertEquals(ModelReplyClient.ProbeStatus.RATE_LIMIT,
                    client().probe(settings(rate.getAddress().getPort()), "key").status());
        }
        finally
        {
            rate.stop(0);
        }
        HttpServer invalid = server(200, "not-json", new AtomicReference<>());
        try
        {
            assertEquals(ModelReplyClient.ProbeStatus.SERVICE,
                    client().probe(settings(invalid.getAddress().getPort()), "key").status());
        }
        finally
        {
            invalid.stop(0);
        }
    }

    @Test
    void productionClientRejectsCleartextEndpoint()
    {
        ModelReplySettings settings = settings(1);
        ModelReplyClient.Result result = new ModelReplyClient().complete(settings, "key",
                RoleCard.neutral(), EventKind.PROGRESS, "RUNNING");
        assertEquals(ModelReplyClient.Status.INVALID_CONFIG, result.status());
        assertEquals(ModelReplyClient.ProbeStatus.CONFIG,
                new ModelReplyClient().probe(settings, "key").status());
    }
}
