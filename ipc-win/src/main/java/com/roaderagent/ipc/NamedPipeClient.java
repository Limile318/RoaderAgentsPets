package com.roaderagent.ipc;

import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.ptr.IntByReference;

import java.time.Duration;

import static com.roaderagent.ipc.WinPipeNative.Kernel32;

/**
 * Short-lived pipe client used by the hook bridge. All waits are bounded so a missing or busy
 * desktop process never blocks the agent.
 */
public final class NamedPipeClient
{
    private NamedPipeClient()
    {
    }

    /**
     * Sends one message, waiting at most the supplied duration.
     *
     * @param pipeName short pipe name
     * @param payload message bytes
     * @param timeout total timeout
     * @return true when the message was written
     */
    public static boolean send(String pipeName, byte[] payload, Duration timeout)
    {
        if (payload == null || payload.length == 0 || payload.length > NamedPipeServer.MAX_PAYLOAD_BYTES)
        {
            return false;
        }
        long deadline = System.nanoTime() + Math.max(1, timeout.toNanos());
        String fullName = "\\\\.\\pipe\\" + pipeName;
        while (System.nanoTime() < deadline)
        {
            long remainingMillis = Math.max(1, Duration.ofNanos(deadline - System.nanoTime()).toMillis());
            int wait = (int) Math.min(Integer.MAX_VALUE, remainingMillis);
            boolean available = Kernel32.INSTANCE.WaitNamedPipeW(new WString(fullName), wait);
            if (!available)
            {
                int error = Kernel32.INSTANCE.GetLastError();
                if (error != WinPipeNative.ERROR_PIPE_BUSY && error != WinPipeNative.ERROR_FILE_NOT_FOUND)
                {
                    return false;
                }
                sleepQuietly(10);
                continue;
            }
            Pointer handle = Kernel32.INSTANCE.CreateFileW(new WString(fullName),
                    WinPipeNative.GENERIC_WRITE, 0, null, WinPipeNative.OPEN_EXISTING, 0, null);
            if (handle == null || Pointer.nativeValue(handle) == -1L)
            {
                int error = Kernel32.INSTANCE.GetLastError();
                if (error != WinPipeNative.ERROR_PIPE_BUSY && error != WinPipeNative.ERROR_FILE_NOT_FOUND)
                {
                    return false;
                }
                sleepQuietly(10);
                continue;
            }
            try
            {
                Memory memory = new Memory(payload.length);
                memory.write(0, payload, 0, payload.length);
                IntByReference written = new IntByReference();
                boolean ok = Kernel32.INSTANCE.WriteFile(handle, memory, payload.length, written, null);
                if (ok)
                {
                    Kernel32.INSTANCE.FlushFileBuffers(handle);
                    return written.getValue() == payload.length;
                }
                return false;
            }
            finally
            {
                Kernel32.INSTANCE.CloseHandle(handle);
            }
        }
        return false;
    }

    static boolean sendQuiet(String pipeName, byte[] payload, int timeoutMillis)
    {
        return send(pipeName, payload, Duration.ofMillis(timeoutMillis));
    }

    private static void sleepQuietly(long millis)
    {
        try
        {
            Thread.sleep(millis);
        }
        catch (InterruptedException exception)
        {
            Thread.currentThread().interrupt();
        }
    }
}
