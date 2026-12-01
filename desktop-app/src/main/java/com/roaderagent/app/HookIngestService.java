package com.roaderagent.app;

import com.roaderagent.core.alert.Alert;
import com.roaderagent.core.alert.AlertPriority;
import com.roaderagent.core.alert.AlertSettings;
import com.roaderagent.core.domain.InboundEvent;
import com.roaderagent.core.engine.IngestResult;
import com.roaderagent.core.engine.SessionEngine;
import com.roaderagent.core.protocol.EnvelopeCodec;
import com.roaderagent.core.protocol.EnvelopeValidator;
import com.roaderagent.core.protocol.EventEnvelope;
import com.roaderagent.core.protocol.ProtocolException;
import com.roaderagent.core.settings.AppSettings;
import com.roaderagent.core.settings.ConnectorConfig;

import java.nio.file.Path;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Main-process ingest gate: authenticated connector, protocol bounds, workspace scope, then
 * the single-writer session engine. Renderer and hook bridge never reach the engine directly.
 */
public final class HookIngestService
{
    /**
     * Ingest outcome.
     *
     * @param result engine result, null when rejected
     * @param highPriority true when a high-priority alert was produced
     * @param diagnostic safe rejection diagnostic
     */
    public record Result(IngestResult result, boolean highPriority, String diagnostic)
    {
        /**
         * Indicates whether the event was persisted.
         *
         * @return true when stored
         */
        public boolean stored()
        {
            return result != null && result.stored();
        }
    }

    private final SessionEngine engine;
    private final Supplier<AppSettings> settingsSupplier;
    private final BooleanSupplier fullscreen;

    public HookIngestService(
            SessionEngine engine,
            Supplier<AppSettings> settingsSupplier,
            BooleanSupplier fullscreen)
    {
        this.engine = engine;
        this.settingsSupplier = settingsSupplier;
        this.fullscreen = fullscreen;
    }

    /**
     * Validates and ingests one bridge payload.
     *
     * @param bytes payload
     * @return result
     */
    public Result ingest(byte[] bytes)
    {
        EventEnvelope envelope;
        InboundEvent event;
        try
        {
            envelope = EnvelopeCodec.decode(bytes);
            event = EnvelopeValidator.validate(envelope);
        }
        catch (ProtocolException exception)
        {
            return new Result(null, false, exception.getCode() + "：" + exception.getMessage());
        }
        AppSettings settings = settingsSupplier.get();
        ConnectorConfig connector = settings.findConnector(event.connectorId()).orElse(null);
        if (connector == null || !connector.hookEnabled)
        {
            return new Result(null, false, "未授权的连接实例");
        }
        if (envelope.token() == null || connector.token == null
                || !constantTimeEquals(envelope.token(), connector.token))
        {
            return new Result(null, false, "连接凭据不匹配");
        }
        if (!event.agent().wireName().equals(connector.agent))
        {
            return new Result(null, false, "Agent 与连接实例不匹配");
        }
        if (!withinScope(event.projectPath(), connector.workspaceScopes))
        {
            return new Result(null, false, "事件不在已授权工作区范围");
        }
        try
        {
            IngestResult result = engine.ingest(event, AlertSettings.from(settings), fullscreen.getAsBoolean());
            boolean high = result.alert() != null && result.alert().priority() == AlertPriority.HIGH;
            return new Result(result, high, result.diagnostic());
        }
        catch (RuntimeException exception)
        {
            return new Result(null, false, "会话核心写入失败：" + exception.getClass().getSimpleName());
        }
    }

    /**
     * Checks whether a project path is inside one of the configured scopes.
     *
     * @param projectPath event path
     * @param scopes authorized scopes
     * @return true when no scope is configured or the path is inside a scope
     */
    public static boolean withinScope(String projectPath, List<String> scopes)
    {
        return com.roaderagent.core.util.PathScope.withinScope(projectPath, scopes);
    }

    private boolean constantTimeEquals(String left, String right)
    {
        byte[] first = left.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] second = right.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (first.length != second.length)
        {
            return false;
        }
        int difference = 0;
        for (int index = 0; index < first.length; index++)
        {
            difference |= first[index] ^ second[index];
        }
        return difference == 0;
    }

    /**
     * Returns a high-priority alert if present.
     *
     * @param result ingest result
     * @return alert or null
     */
    public static Alert highPriorityAlert(IngestResult result)
    {
        return result != null && result.alert() != null
                && result.alert().priority() == AlertPriority.HIGH ? result.alert() : null;
    }
}
