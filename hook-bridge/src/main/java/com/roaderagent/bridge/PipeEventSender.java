package com.roaderagent.bridge;

import com.roaderagent.ipc.NamedPipeClient;

import java.time.Duration;

/**
 * Named pipe implementation of the bridge sender.
 */
public final class PipeEventSender implements EventSender
{
    private final String pipeName;

    public PipeEventSender(String pipeName)
    {
        this.pipeName = pipeName;
    }

    @Override
    public boolean send(byte[] payload, Duration timeout)
    {
        return NamedPipeClient.send(pipeName, payload, timeout);
    }
}
