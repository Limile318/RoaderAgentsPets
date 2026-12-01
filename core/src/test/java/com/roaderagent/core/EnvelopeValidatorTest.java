package com.roaderagent.core;

import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.protocol.EnvelopeValidator;
import com.roaderagent.core.protocol.EventEnvelope;
import com.roaderagent.core.protocol.ProtocolException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Protocol bounds: unknown major versions and reserved adapters are rejected with diagnostics.
 */
class EnvelopeValidatorTest
{
    private EventEnvelope envelope(int version, String agent, String kind)
    {
        return new EventEnvelope(version, agent, "conn", "session", kind, null, null, "delivery",
                null, null, null, null, "project", "C:\\project", "summary", null, null, null,
                null, null, null, "token");
    }

    @Test
    void unsupportedMajorVersionIsRejected()
    {
        ProtocolException exception = assertThrows(ProtocolException.class,
                () -> EnvelopeValidator.validate(envelope(2, "claude", EventKind.TURN_STOPPED.name())));
        assertEquals("UNSUPPORTED_VERSION", exception.getCode());
    }

    @Test
    void reservedAdaptersAreNotPresentedAsSupported()
    {
        ProtocolException exception = assertThrows(ProtocolException.class,
                () -> EnvelopeValidator.validate(envelope(1, "codex-app-server",
                        EventKind.PERMISSION_REQUEST.name())));
        assertEquals("CAPABILITY_UNAVAILABLE", exception.getCode());
    }

    @Test
    void unknownKindIsRejected()
    {
        ProtocolException exception = assertThrows(ProtocolException.class,
                () -> EnvelopeValidator.validate(envelope(1, "claude", "SomethingNew")));
        assertEquals("UNKNOWN_EVENT_KIND", exception.getCode());
    }
}
