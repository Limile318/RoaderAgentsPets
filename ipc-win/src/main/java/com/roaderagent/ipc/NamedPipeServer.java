package com.roaderagent.ipc;

import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.Consumer;

import static com.roaderagent.ipc.WinPipeNative.Kernel32;
import static com.roaderagent.ipc.WinPipeNative.Advapi32;

/**
 * Inbound-only named pipe server. The DACL grants access to the current user (OWNER RIGHTS)
 * and SYSTEM, and remote clients are rejected. Each connection carries exactly one message.
 */
public final class NamedPipeServer implements AutoCloseable
{
    public static final int MAX_PAYLOAD_BYTES = 65536;
    private static final String SDDL = "D:P(A;;GA;;;OW)(A;;GA;;;SY)";

    private final String pipeName;
    private final String fullName;
    private final int maxPayloadBytes;
    private final Consumer<byte[]> consumer;
    private final Consumer<String> diagnostics;
    private volatile boolean running;
    private volatile Pointer currentHandle;
    private Pointer securityDescriptor;
    private Thread thread;

    /**
     * Creates a server.
     *
     * @param pipeName short pipe name
     * @param consumer message handler
     * @param diagnostics safe diagnostic sink
     * @throws PipeException when the name or security descriptor is invalid
     */
    public NamedPipeServer(String pipeName, Consumer<byte[]> consumer, Consumer<String> diagnostics)
            throws PipeException
    {
        this.pipeName = validateName(pipeName);
        this.fullName = "\\\\.\\pipe\\" + this.pipeName;
        this.maxPayloadBytes = MAX_PAYLOAD_BYTES;
        this.consumer = consumer;
        this.diagnostics = diagnostics;
        PointerByReference descriptor = new PointerByReference();
        boolean converted = Advapi32.INSTANCE.ConvertStringSecurityDescriptorToSecurityDescriptorW(
                new WString(SDDL), 1, descriptor, null);
        if (!converted)
        {
            throw new PipeException("无法创建管道安全描述符，错误码 " + Kernel32.INSTANCE.GetLastError());
        }
        this.securityDescriptor = descriptor.getValue();
    }

    /**
     * Starts the accept loop.
     */
    public synchronized void start()
    {
        if (running)
        {
            return;
        }
        running = true;
        thread = new Thread(this::loop, "roaderagent-pipe");
        thread.setDaemon(true);
        thread.start();
    }

    private void loop()
    {
        while (running)
        {
            Pointer handle = null;
            try
            {
                SecurityAttributes attributes = new SecurityAttributes(securityDescriptor);
                handle = Kernel32.INSTANCE.CreateNamedPipeW(
                        new WString(fullName),
                        WinPipeNative.PIPE_ACCESS_INBOUND,
                        WinPipeNative.PIPE_TYPE_MESSAGE | WinPipeNative.PIPE_READMODE_MESSAGE
                                | WinPipeNative.PIPE_WAIT | WinPipeNative.PIPE_REJECT_REMOTE_CLIENTS,
                        4,
                        maxPayloadBytes,
                        maxPayloadBytes,
                        0,
                        attributes.getPointer());
                if (handle == null || Pointer.nativeValue(handle) == -1L)
                {
                    int error = Kernel32.INSTANCE.GetLastError();
                    diagnostics.accept("创建命名管道失败，错误码 " + error);
                    sleepQuietly(200);
                    continue;
                }
                currentHandle = handle;
                boolean connected = Kernel32.INSTANCE.ConnectNamedPipe(handle, null);
                if (!connected)
                {
                    int error = Kernel32.INSTANCE.GetLastError();
                    if (error != WinPipeNative.ERROR_PIPE_CONNECTED)
                    {
                        if (running)
                        {
                            diagnostics.accept("等待管道连接失败，错误码 " + error);
                        }
                        closeHandle(handle);
                        handle = null;
                        continue;
                    }
                }
                if (!running)
                {
                    closeHandle(handle);
                    handle = null;
                    break;
                }
                Memory buffer = new Memory(maxPayloadBytes + 1L);
                IntByReference read = new IntByReference();
                boolean success = Kernel32.INSTANCE.ReadFile(handle, buffer, maxPayloadBytes + 1, read, null);
                if (!success)
                {
                    int error = Kernel32.INSTANCE.GetLastError();
                    if (error == WinPipeNative.ERROR_MORE_DATA)
                    {
                        diagnostics.accept("拒绝超长管道消息");
                    }
                    else if (error != 109)
                    {
                        diagnostics.accept("读取管道消息失败，错误码 " + error);
                    }
                }
                else
                {
                    int length = read.getValue();
                    if (length > maxPayloadBytes)
                    {
                        diagnostics.accept("拒绝超长管道消息");
                    }
                    else if (length > 0)
                    {
                        byte[] payload = buffer.getByteArray(0, length);
                        try
                        {
                            consumer.accept(payload);
                        }
                        catch (RuntimeException exception)
                        {
                            diagnostics.accept("处理管道消息异常：" + exception.getClass().getSimpleName());
                        }
                    }
                }
                Kernel32.INSTANCE.DisconnectNamedPipe(handle);
                closeHandle(handle);
                handle = null;
            }
            catch (Throwable throwable)
            {
                diagnostics.accept("命名管道循环异常：" + throwable.getClass().getSimpleName());
                if (handle != null)
                {
                    closeHandle(handle);
                }
                sleepQuietly(200);
            }
            finally
            {
                currentHandle = null;
            }
        }
    }

    private void closeHandle(Pointer handle)
    {
        try
        {
            Kernel32.INSTANCE.CloseHandle(handle);
        }
        catch (Exception ignored)
        {
            // Closing an already-invalid handle is harmless.
        }
    }

    private void sleepQuietly(long millis)
    {
        try
        {
            Thread.sleep(millis);
        }
        catch (InterruptedException exception)
        {
            Thread.currentThread().interrupt();
            running = false;
        }
    }

    /**
     * Returns the full pipe path.
     *
     * @return path
     */
    public String fullName()
    {
        return fullName;
    }

    /**
     * Returns the short name.
     *
     * @return name
     */
    public String name()
    {
        return pipeName;
    }

    @Override
    public synchronized void close()
    {
        running = false;
        // Unblock ConnectNamedPipe before closing its handle: closing a handle with a
        // pending synchronous connect can itself block.
        try
        {
            NamedPipeClient.send(pipeName, new byte[]{0}, Duration.ofMillis(250));
        }
        catch (Exception ignored)
        {
            // The unblock attempt is best effort.
        }
        if (thread != null)
        {
            try
            {
                thread.join(2000);
            }
            catch (InterruptedException exception)
            {
                Thread.currentThread().interrupt();
            }
        }
        Pointer handle = currentHandle;
        if (handle != null)
        {
            closeHandle(handle);
            currentHandle = null;
        }
        if (securityDescriptor != null)
        {
            Kernel32.INSTANCE.LocalFree(securityDescriptor);
            securityDescriptor = null;
        }
    }

    /**
     * Validates a pipe name.
     *
     * @param name short name
     * @return validated name
     * @throws PipeException when the name is empty or contains invalid characters
     */
    public static String validateName(String name) throws PipeException
    {
        if (name == null || name.isBlank() || name.length() > 120
                || !name.matches("[A-Za-z0-9._-]+"))
        {
            throw new PipeException("管道名称无效");
        }
        return name;
    }

    /**
     * Encodes a UTF-8 string payload.
     *
     * @param text message
     * @return bytes
     */
    public static byte[] utf8(String text)
    {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
