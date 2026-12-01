package com.roaderagent.core.util;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * Shared JSON configuration. All persisted and inter-process payloads use the same mapper
 * so that timestamps are ISO-8601 and unknown fields are ignored safely.
 */
public final class Json
{
    private static final ObjectMapper MAPPER = createMapper();

    private Json()
    {
    }

    /**
     * Returns the shared mapper. Callers must not change its configuration.
     *
     * @return configured mapper
     */
    public static ObjectMapper mapper()
    {
        return MAPPER;
    }

    private static ObjectMapper createMapper()
    {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        mapper.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        mapper.setSerializationInclusion(JsonInclude.Include.NON_NULL);
        return mapper;
    }
}
