package com.roaderagent.core.discovery;

import java.time.Instant;

/**
 * Minimal discovery record written by the bridge while the desktop pet is closed. It is not a
 * business event history and never contains prompts, commands, output or credentials.
 */
public final class RegistrationRecord
{
    public int schemaVersion = RegistrationStore.SCHEMA_VERSION;
    public String agent;
    public String connectorId;
    public String nativeSessionId;
    public String projectName;
    public String projectPath;
    public Long pid;
    public String processStartedAt;
    public String executable;
    public String userName;
    public String loginSession;
    public String registeredAt;
    public boolean processVerified;
    public String note;

    public RegistrationRecord()
    {
    }

    /**
     * Returns the registration time.
     *
     * @return time or null
     */
    public Instant registeredAt()
    {
        try
        {
            return registeredAt == null ? null : Instant.parse(registeredAt);
        }
        catch (Exception exception)
        {
            return null;
        }
    }

    /**
     * Returns the process creation time.
     *
     * @return time or null
     */
    public Instant processStartedAt()
    {
        try
        {
            return processStartedAt == null ? null : Instant.parse(processStartedAt);
        }
        catch (Exception exception)
        {
            return null;
        }
    }
}
