package com.roaderagent.connectors.opencode;

/**
 * Typed OpenCode client failure. Messages never include the password, request bodies or
 * response bodies.
 */
public final class OpenCodeException extends Exception
{
    public enum Category
    {
        AUTH,
        UNAVAILABLE,
        PROTOCOL,
        SCOPE,
        CANCELLED
    }

    private final Category category;

    public OpenCodeException(Category category, String message)
    {
        super(message);
        this.category = category;
    }

    public OpenCodeException(Category category, String message, Throwable cause)
    {
        super(message, cause);
        this.category = category;
    }

    public Category category()
    {
        return category;
    }
}
