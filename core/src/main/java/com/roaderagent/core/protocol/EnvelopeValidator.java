package com.roaderagent.core.protocol;

import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.domain.InboundEvent;
import com.roaderagent.core.domain.QuotaWindow;
import com.roaderagent.core.role.ReplyEventFacts;
import com.roaderagent.core.util.TextSanitizer;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/**
 * Validates protocol versions, identifiers and bounds before any fact reaches the engine.
 */
public final class EnvelopeValidator
{
    private static final int MAX_QUOTAS = 16;

    private EnvelopeValidator()
    {
    }

    /**
     * Converts and validates an envelope.
     *
     * @param envelope raw envelope
     * @return parsed event
     * @throws ProtocolException when a required field is missing or the version is unsupported
     */
    public static InboundEvent validate(EventEnvelope envelope) throws ProtocolException
    {
        int version = envelope.schemaVersion() == null ? 0 : envelope.schemaVersion();
        if (version <= 0)
        {
            throw new ProtocolException("MISSING_VERSION", "schemaVersion is required");
        }
        if (version > EnvelopeCodec.CURRENT_SCHEMA_VERSION)
        {
            throw new ProtocolException("UNSUPPORTED_VERSION", "unsupported protocol major version " + version);
        }
        AgentKind agent = AgentKind.fromWire(envelope.agent())
                .orElseThrow(() -> new ProtocolException("UNKNOWN_AGENT", "unknown agent"));
        if (!agent.isP0Supported())
        {
            throw new ProtocolException("CAPABILITY_UNAVAILABLE",
                    "agent adapter is reserved and not enabled: " + agent.wireName());
        }
        EventKind kind = EventKind.fromWire(envelope.eventKind())
                .orElseThrow(() -> new ProtocolException("UNKNOWN_EVENT_KIND", "unknown event kind"));
        String connectorId = required(envelope.connectorId(), "connectorId", 120);
        String nativeSessionId = required(envelope.nativeSessionId(), "nativeSessionId", 200);
        String deliveryId = required(envelope.deliveryId(), "deliveryId", 120);

        Instant occurredAt = parseTime(envelope.occurredAt());
        String summary = TextSanitizer.singleLine(envelope.summary(), TextSanitizer.SUMMARY_LIMIT);
        String detail = TextSanitizer.singleLine(envelope.detail(), TextSanitizer.DETAIL_LIMIT);
        String projectName = TextSanitizer.singleLine(envelope.projectName(), 120);
        String projectPath = TextSanitizer.path(envelope.projectPath());

        List<QuotaWindow> quotas = new ArrayList<>();
        if (envelope.quotas() != null)
        {
            for (QuotaWindow quota : envelope.quotas())
            {
                if (quota != null && quotas.size() < MAX_QUOTAS)
                {
                    quotas.add(quota);
                }
            }
        }

        return new InboundEvent(
                version,
                agent,
                connectorId,
                nativeSessionId,
                kind,
                optional(envelope.sourceEventId(), 200),
                optional(envelope.requestId(), 200),
                deliveryId,
                occurredAt,
                envelope.sequence(),
                optional(envelope.turnId(), 200),
                optional(envelope.model(), 120),
                projectName,
                projectPath,
                summary,
                detail,
                optional(envelope.toolName(), 80),
                optional(envelope.outcome(), 80),
                optional(envelope.resolution(), 80),
                envelope.context(),
                List.copyOf(quotas),
                category(envelope.actionCategory(), ReplyEventFacts.Action::parse),
                category(envelope.questionCategory(), ReplyEventFacts.Question::parse),
                topicOrStage(envelope.topicCategory()));
    }

    private static String topicOrStage(String value)
    {
        if (value == null || value.isBlank())
        {
            return null;
        }
        java.util.Optional<ReplyEventFacts.Topic> topic = ReplyEventFacts.Topic.parse(value);
        if (topic.isPresent())
        {
            return topic.get().name();
        }
        return ReplyEventFacts.Stage.parse(value).map(Enum::name).orElse(null);
    }

    private static String category(String value,
            java.util.function.Function<String, java.util.Optional<?>> parser)
    {
        if (value == null || value.isBlank())
        {
            return null;
        }
        return parser.apply(value).map(Object::toString).orElse(null);
    }

    private static String required(String value, String field, int limit) throws ProtocolException
    {
        if (value == null || value.isBlank())
        {
            throw new ProtocolException("MISSING_FIELD", field + " is required");
        }
        return TextSanitizer.singleLine(value, limit);
    }

    private static String optional(String value, int limit)
    {
        if (value == null || value.isBlank())
        {
            return null;
        }
        return TextSanitizer.singleLine(value, limit);
    }

    private static Instant parseTime(String value)
    {
        if (value == null || value.isBlank())
        {
            return null;
        }
        try
        {
            return Instant.parse(value);
        }
        catch (DateTimeParseException exception)
        {
            return null;
        }
    }
}
