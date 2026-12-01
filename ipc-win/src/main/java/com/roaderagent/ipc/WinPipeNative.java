package com.roaderagent.ipc;

import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

/**
 * Minimal Windows named-pipe API bindings. Only the calls needed for a message-mode local
 * pipe are exposed.
 */
interface WinPipeNative
{
    int PIPE_ACCESS_INBOUND = 0x00000001;
    int PIPE_TYPE_MESSAGE = 0x00000004;
    int PIPE_READMODE_MESSAGE = 0x00000002;
    int PIPE_WAIT = 0x00000000;
    int PIPE_REJECT_REMOTE_CLIENTS = 0x00000008;

    int GENERIC_WRITE = 0x40000000;
    int OPEN_EXISTING = 3;
    int INVALID_HANDLE_VALUE = -1;

    int ERROR_PIPE_CONNECTED = 535;
    int ERROR_MORE_DATA = 234;
    int ERROR_FILE_NOT_FOUND = 2;
    int ERROR_PIPE_BUSY = 231;

    /**
     * Kernel32 subset.
     */
    interface Kernel32 extends Library
    {
        Kernel32 INSTANCE = Native.load("kernel32", Kernel32.class);

        Pointer CreateNamedPipeW(
                WString name,
                int openMode,
                int pipeMode,
                int maxInstances,
                int outBufferSize,
                int inBufferSize,
                int defaultTimeout,
                Pointer securityAttributes);

        boolean ConnectNamedPipe(Pointer handle, Pointer overlapped);

        boolean DisconnectNamedPipe(Pointer handle);

        boolean ReadFile(
                Pointer handle,
                Pointer buffer,
                int bytesToRead,
                IntByReference bytesRead,
                Pointer overlapped);

        boolean WriteFile(
                Pointer handle,
                Pointer buffer,
                int bytesToWrite,
                IntByReference bytesWritten,
                Pointer overlapped);

        boolean FlushFileBuffers(Pointer handle);

        Pointer CreateFileW(
                WString name,
                int desiredAccess,
                int shareMode,
                Pointer securityAttributes,
                int creationDisposition,
                int flagsAndAttributes,
                Pointer templateFile);

        boolean WaitNamedPipeW(WString name, int timeoutMilliseconds);

        boolean CloseHandle(Pointer handle);

        boolean LocalFree(Pointer memory);

        int GetLastError();
    }

    /**
     * Advapi32 subset for the pipe DACL.
     */
    interface Advapi32 extends Library
    {
        Advapi32 INSTANCE = Native.load("advapi32", Advapi32.class);

        boolean ConvertStringSecurityDescriptorToSecurityDescriptorW(
                WString stringSecurityDescriptor,
                int stringSecurityDescriptorRevision,
                PointerByReference securityDescriptor,
                IntByReference securityDescriptorSize);
    }
}
