package com.roaderagent.app;

import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.role.ModelReplyClient;
import com.roaderagent.core.role.ReplyComposer;
import com.roaderagent.core.role.ReplyEventAnchor;
import com.roaderagent.core.role.ReplyEventFacts;
import com.roaderagent.core.role.ReplyFilterRules;
import com.roaderagent.core.role.ReplyLimits;
import com.roaderagent.core.role.ReplyReason;
import com.roaderagent.core.role.ReplyStatus;
import com.roaderagent.core.role.RoleCard;
import com.roaderagent.core.settings.ModelReplySettings;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Bounded generation: DPAPI read and HTTP run off the caller thread, the shared validator
 * decides acceptance, and the completion instant is recorded for deadline adjudication.
 */
class AsyncRoleLineServiceTest
{
    @TempDir
    Path temporary;

    private AsyncRoleLineService service()
    {
        CredentialStore credentials = new CredentialStore(temporary);
        return new AsyncRoleLineService(credentials,
                new ModelReplyClient(Duration.ofSeconds(5), true),
                new ModelReplyClient(Duration.ofSeconds(5), true));
    }

    private HttpServer server(int status, String content) throws Exception
    {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange ->
        {
            exchange.getRequestBody().readAllBytes();
            String body = "{\"choices\":[{\"message\":{\"content\":\"" + content
                    + "\"},\"finish_reason\":\"stop\"}]}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return server;
    }

    private String endpoint(HttpServer server)
    {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions";
    }

    private AsyncRoleLineService.RequestConfig config(String endpoint)
    {
        return new AsyncRoleLineService.RequestConfig(1, 1, true, endpoint, "model",
                "reply-key", endpoint, new ReplyLimits(10, 2), ReplyFilterRules.defaults(),
                RoleCard.neutral(), EventKind.PROGRESS.name());
    }

    private AsyncRoleLineService.Outcome await(AsyncRoleLineService service, long token,
            String eventKey, String endpoint) throws Exception
    {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<AsyncRoleLineService.Outcome> captured = new AtomicReference<>();
        service.request(token, eventKey, EventKind.PROGRESS, config(endpoint), outcome ->
        {
            captured.set(outcome);
            latch.countDown();
        });
        assertTrue(latch.await(10, TimeUnit.SECONDS));
        assertNotNull(captured.get());
        return captured.get();
    }

    @Test
    void acceptedModelTextCarriesWrappedLinesAndCompletionTime() throws Exception
    {
        HttpServer server = server(200, "这边有新的进展。");
        AsyncRoleLineService service = service();
        try
        {
            new CredentialStore(temporary).save("reply-key", "secret");
            AsyncRoleLineService.Outcome outcome = await(service, 1, "evt-accepted",
                    endpoint(server));
            assertEquals(ReplyStatus.ACCEPTED, outcome.status());
            assertEquals(ReplyComposer.Source.MODEL, outcome.selection().source());
            assertEquals("这边有新的进展。", outcome.selection().text());
            assertTrue(outcome.completedAtNanos() > 0);
        }
        finally
        {
            service.close();
            server.stop(0);
        }
    }

    @Test
    void filteredCandidateUsesTheSharedReasonAndNeverLeaksText() throws Exception
    {
        HttpServer server = server(200, "我先盯着。");
        AsyncRoleLineService service = service();
        try
        {
            new CredentialStore(temporary).save("reply-key", "secret");
            AsyncRoleLineService.Outcome outcome = await(service, 2, "evt-filtered",
                    endpoint(server));
            assertEquals(ReplyStatus.FILTERED, outcome.status());
            assertEquals(ReplyReason.RULE_HIT, outcome.reason());
            assertNull(outcome.selection());
        }
        finally
        {
            service.close();
            server.stop(0);
        }
    }

    @Test
    void authFailureFallsBackWithoutResponseText() throws Exception
    {
        HttpServer server = server(401, "denied");
        AsyncRoleLineService service = service();
        try
        {
            new CredentialStore(temporary).save("reply-key", "secret");
            AsyncRoleLineService.Outcome outcome = await(service, 3, "evt-auth", endpoint(server));
            assertEquals(ReplyStatus.FALLBACK, outcome.status());
            assertEquals(ReplyReason.AUTH, outcome.reason());
        }
        finally
        {
            service.close();
            server.stop(0);
        }
    }

    @Test
    void duplicateEventKeyIsNotRequestedTwice() throws Exception
    {
        AsyncRoleLineService service = service();
        try
        {
            new CredentialStore(temporary).save("reply-key", "secret");
            AsyncRoleLineService.RequestConfig config =
                    config("https://example.invalid/x/chat/completions");
            service.request(4, "same-event", EventKind.PROGRESS, config, outcome ->
            {
            });
            CountDownLatch second = new CountDownLatch(1);
            AtomicReference<AsyncRoleLineService.Outcome> duplicate = new AtomicReference<>();
            service.request(5, "same-event", EventKind.PROGRESS, config, outcome ->
            {
                duplicate.set(outcome);
                second.countDown();
            });
            assertTrue(second.await(2, TimeUnit.SECONDS));
            assertEquals(ReplyStatus.SKIPPED, duplicate.get().status());
            assertEquals(ReplyReason.DUPLICATE, duplicate.get().reason());
        }
        finally
        {
            service.close();
        }
    }

    @Test
    void enhancementUsesVerifiedSingleRecordAndReportsItsSource() throws Exception
    {
        HttpServer server = server(200, "这边有新的进展。");
        ReplyContextExtractor extractor = new ReplyContextExtractor(
                java.util.List.of(new ReplyContextExtractor.Provider()
                {
                    @Override
                    public boolean supports(ReplyEventAnchor anchor,
                            ReplyContextExtractor.Budget budget)
                    {
                        return true;
                    }

                    @Override
                    public java.util.Optional<ReplyEventFacts> extract(ReplyEventAnchor anchor,
                            ReplyContextExtractor.Budget budget)
                    {
                        return java.util.Optional.of(new ReplyEventFacts(null, null, null, null,
                                null, "test", null));
                    }
                }));
        AsyncRoleLineService service = new AsyncRoleLineService(new CredentialStore(temporary),
                new ModelReplyClient(Duration.ofSeconds(5), true),
                new ModelReplyClient(Duration.ofSeconds(5), true), extractor);
        try
        {
            new CredentialStore(temporary).save("reply-key", "secret");
            String endpoint = endpoint(server);
            ReplyEventFacts facts = new ReplyEventFacts("Codex", "TURN_STOPPED", "ENDED",
                    null, null, null, null);
            AsyncRoleLineService.RequestConfig config = new AsyncRoleLineService.RequestConfig(
                    1, 1, true, endpoint, "model", "reply-key", endpoint, new ReplyLimits(10, 2),
                    ReplyFilterRules.defaults(), RoleCard.neutral(), EventKind.TURN_STOPPED.name(),
                    new ReplyEventAnchor("conn", "workspace", "session", "turn-1", null,
                            "event", EventKind.TURN_STOPPED, "Codex", "gen-1"),
                    facts, true);
            CountDownLatch latch = new CountDownLatch(1);
            AtomicReference<AsyncRoleLineService.Outcome> captured = new AtomicReference<>();
            service.request(20, "enhanced-event", EventKind.TURN_STOPPED, config, outcome ->
            {
                captured.set(outcome);
                latch.countDown();
            });
            assertTrue(latch.await(10, TimeUnit.SECONDS));
            assertEquals(ReplyStatus.ACCEPTED, captured.get().status());
            assertEquals(ReplyContextExtractor.SOURCE_SINGLE_RECORD,
                    captured.get().wordingSource());
        }
        finally
        {
            service.close();
            server.stop(0);
        }
    }

    @Test
    void probeReturnsAFixedCategory() throws Exception
    {
        HttpServer server = server(200, "连接正常");
        AsyncRoleLineService service = service();
        try
        {
            new CredentialStore(temporary).save("reply-key", "secret");
            ModelReplySettings model = new ModelReplySettings();
            model.enabled = true;
            model.endpoint = endpoint(server);
            model.model = "model";
            CountDownLatch latch = new CountDownLatch(1);
            AtomicReference<AsyncRoleLineService.ProbeOutcome> captured = new AtomicReference<>();
            assertTrue(service.probe(1, model, "reply-key", outcome ->
            {
                captured.set(outcome);
                latch.countDown();
            }));
            assertTrue(latch.await(10, TimeUnit.SECONDS));
            assertEquals(ModelReplyClient.ProbeStatus.SUCCESS, captured.get().status());
        }
        finally
        {
            service.close();
            server.stop(0);
        }
    }
}
