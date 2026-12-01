package com.roaderagent.core.protocol;

/**
 * Raised when an inbound envelope cannot be accepted. Messages are safe for diagnostics and
 * never contain raw prompt or command content.
 */
public class ProtocolException extends Exception
{
    private final String code;

    public ProtocolException(String code, String message)
    {
        super(message);
        this.code = code;
    }

    /**
     * Returns a stable diagnostic code.
     *
     * @return code such as UNSUPPORTED_VERSION
     */
    public String getCode()
    {
        return code;
    }
}
