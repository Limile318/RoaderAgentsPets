package com.roaderagent.ipc;

import com.sun.jna.Pointer;
import com.sun.jna.Structure;

import java.util.List;

/**
 * SECURITY_ATTRIBUTES for CreateNamedPipeW.
 */
public class SecurityAttributes extends Structure
{
    public int nLength;
    public Pointer lpSecurityDescriptor;
    public boolean bInheritHandle;

    public SecurityAttributes(Pointer descriptor)
    {
        this.nLength = size();
        this.lpSecurityDescriptor = descriptor;
        this.bInheritHandle = false;
        write();
    }

    @Override
    protected List<String> getFieldOrder()
    {
        return List.of("nLength", "lpSecurityDescriptor", "bInheritHandle");
    }
}
