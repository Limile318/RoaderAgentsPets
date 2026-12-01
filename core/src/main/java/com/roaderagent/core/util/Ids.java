package com.roaderagent.core.util;

import java.security.SecureRandom;
import java.util.HexFormat;

/**
 * Identifier helpers for connector instances, deliveries and pipe names.
 */
public final class Ids
{
    private static final SecureRandom RANDOM = new SecureRandom();

    private Ids()
    {
    }

    /**
     * Creates a random lower-case identifier with the given prefix.
     *
     * @param prefix short stable prefix
     * @return unguessable identifier
     */
    public static String random(String prefix)
    {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return prefix + "-" + HexFormat.of().formatHex(bytes);
    }

    /**
     * Creates a random token suitable for the local hook bridge.
     *
     * @return 32-byte hex token
     */
    public static String token()
    {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
