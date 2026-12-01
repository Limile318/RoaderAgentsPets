package com.roaderagent.core.mapping;

/**
 * Raised when a hook payload cannot be mapped. The message is safe for diagnostics.
 */
public class MappingException extends Exception
{
    public MappingException(String message)
    {
        super(message);
    }
}
