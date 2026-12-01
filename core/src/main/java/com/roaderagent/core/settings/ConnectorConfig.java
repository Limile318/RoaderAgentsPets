package com.roaderagent.core.settings;

/**
 * Persisted configuration for one authorized connector instance. Tokens are local secrets and
 * are never written to the event history.
 */
public final class ConnectorConfig
{
    public String connectorId;
    public String agent;
    public boolean hookEnabled;
    public boolean statuslineEnabled;
    public String settingsPath;
    public String pipeName;
    public String token;
    public String enabledAt;
    public java.util.List<String> workspaceScopes = new java.util.ArrayList<>();
    public String lastStatus;
    public String limitation;
    public String backupPath;
    public boolean statuslinePreexisting;
    public String endpoint;
    public String credentialRef;
    public String serviceVersion;
    public String serviceCapabilities;
    public String authStatus;

    public ConnectorConfig()
    {
    }

    /**
     * Returns a safe description without the token.
     *
     * @return description for logs
     */
    public String describe()
    {
        return agent + " connector " + connectorId + " hooks=" + hookEnabled + " statusline=" + statuslineEnabled;
    }
}
