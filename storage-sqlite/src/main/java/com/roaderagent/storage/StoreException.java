package com.roaderagent.storage;

/**
 * Raised when SQLite cannot be opened or written. The app falls back to a bounded memory store.
 */
public class StoreException extends RuntimeException
{
    public StoreException(String message, Throwable cause)
    {
        super(message, cause);
    }

    public StoreException(String message)
    {
        super(message);
    }
}
