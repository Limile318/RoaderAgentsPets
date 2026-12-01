package com.roaderagent.ipc;

/**
 * Raised when the named pipe cannot be created or read.
 */
public class PipeException extends Exception
{
    public PipeException(String message)
    {
        super(message);
    }
}
