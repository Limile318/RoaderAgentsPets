package com.roaderagent.core.protocol;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.roaderagent.core.util.Json;

/**
 * JSON encoding for the hook bridge. The encoder never adds commands or decisions to the
 * payload; it only carries observation data.
 */
public final class EnvelopeCodec
{
    public static final int CURRENT_SCHEMA_VERSION = 1;
    public static final int MAX_MESSAGE_BYTES = 65536;

    private EnvelopeCodec()
    {
    }

    /**
     * Serializes an envelope.
     *
     * @param envelope envelope to encode
     * @return UTF-8 JSON bytes
     * @throws ProtocolException when the payload exceeds the message size limit
     */
    public static byte[] encode(EventEnvelope envelope) throws ProtocolException
    {
        try
        {
            byte[] bytes = Json.mapper().writeValueAsBytes(envelope);
            if (bytes.length > MAX_MESSAGE_BYTES)
            {
                throw new ProtocolException("MESSAGE_TOO_LARGE", "envelope exceeds " + MAX_MESSAGE_BYTES + " bytes");
            }
            return bytes;
        }
        catch (JsonProcessingException exception)
        {
            throw new ProtocolException("ENCODE_FAILED", "cannot encode envelope");
        }
    }

    /**
     * Decodes an envelope.
     *
     * @param bytes UTF-8 JSON bytes
     * @return envelope
     * @throws ProtocolException when the message is malformed or too large
     */
    public static EventEnvelope decode(byte[] bytes) throws ProtocolException
    {
        if (bytes == null || bytes.length == 0)
        {
            throw new ProtocolException("EMPTY_MESSAGE", "empty envelope");
        }
        if (bytes.length > MAX_MESSAGE_BYTES)
        {
            throw new ProtocolException("MESSAGE_TOO_LARGE", "envelope exceeds " + MAX_MESSAGE_BYTES + " bytes");
        }
        try
        {
            EventEnvelope envelope = Json.mapper().readValue(bytes, EventEnvelope.class);
            if (envelope == null)
            {
                throw new ProtocolException("MALFORMED_MESSAGE", "envelope is null");
            }
            return envelope;
        }
        catch (ProtocolException exception)
        {
            throw exception;
        }
        catch (Exception exception)
        {
            throw new ProtocolException("MALFORMED_MESSAGE", "envelope is not valid JSON");
        }
    }
}
