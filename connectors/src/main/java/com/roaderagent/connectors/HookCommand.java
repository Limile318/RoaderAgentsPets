package com.roaderagent.connectors;

import java.util.ArrayList;
import java.util.List;

/**
 * Immutable hook command description shared by both connector integrations. The marker is
 * explicit so uninstall can identify only RoaderAgent entries.
 */
public record HookCommand(
        String javaExecutable,
        String consoleJavaExecutable,
        String bridgeJar,
        String connectorId,
        String pipeName,
        String token,
        String agentWire,
        String registrationRoot)
{
    public static final String MARKER = "roaderagent-hook-bridge";

    /**
     * Returns the event-mode argument vector (without the executable).
     *
     * @return arguments
     */
    public List<String> hookArgs()
    {
        List<String> args = new ArrayList<>();
        // Codex treats non-empty hook stdout as a protocol response. A mismatched shared
        // archive can print CDS warnings on stdout before main(), so disable it explicitly.
        args.add("-Xshare:off");
        args.add("-jar");
        args.add(bridgeJar);
        args.add("--agent");
        args.add(agentWire);
        args.add("--connector");
        args.add(connectorId);
        args.add("--pipe");
        args.add(pipeName);
        args.add("--token");
        args.add(token);
        if (registrationRoot != null && !registrationRoot.isBlank())
        {
            args.add("--registration-root");
            args.add(registrationRoot);
        }
        args.add("--marker");
        args.add(MARKER);
        return args;
    }

    /**
     * Returns the status line argument vector (without the executable).
     *
     * @return arguments
     */
    public List<String> statusLineArgs()
    {
        List<String> args = new ArrayList<>(hookArgs());
        args.add("--mode");
        args.add("statusline");
        return args;
    }

    /**
     * Returns the event-mode executable. javaw keeps hook invocations windowless.
     *
     * @return executable path
     */
    public String eventExecutable()
    {
        return javaExecutable;
    }

    /**
     * Returns the status line executable. The console launcher reliably forwards stdout.
     *
     * @return executable path
     */
    public String statusLineExecutable()
    {
        return consoleJavaExecutable;
    }

    /**
     * Returns a quoted command string for statusLine, which accepts a shell command.
     *
     * @return quoted command
     */
    public String statusLineCommand()
    {
        StringBuilder builder = new StringBuilder(quote(statusLineExecutable()));
        for (String arg : statusLineArgs())
        {
            builder.append(' ').append(quote(arg));
        }
        return builder.toString();
    }

    /**
     * Returns a quoted single-string command for Codex hooks, whose command handlers do not
     * accept an argument vector.
     *
     * @return quoted command
     */
    public String eventCommand()
    {
        StringBuilder builder = new StringBuilder(quote(eventExecutable()));
        for (String arg : hookArgs())
        {
            builder.append(' ').append(quote(arg));
        }
        return builder.toString();
    }

    /**
     * Returns a PowerShell command for Codex's Windows hook shell. Codex 0.172.0 uses a
     * PowerShell shell here; a bare quoted executable path is only a string expression in
     * PowerShell, so the call operator is required.
     *
     * @return PowerShell command
     */
    public String eventCommandPowerShell()
    {
        StringBuilder builder = new StringBuilder("& ");
        builder.append(powerShellQuote(eventExecutable()));
        for (String arg : hookArgs())
        {
            builder.append(' ').append(powerShellQuote(arg));
        }
        return builder.toString();
    }

    /**
     * Indicates whether a command string belongs to this connector.
     *
     * @param command command text
     * @return true when marker and connector id are present
     */
    public boolean matchesCommand(String command)
    {
        if (command == null)
        {
            return false;
        }
        String lower = command.toLowerCase(java.util.Locale.ROOT);
        return lower.contains(MARKER) && command.contains(connectorId)
                && lower.contains("--agent");
    }

    private String quote(String value)
    {
        if (value == null)
        {
            return "\"\"";
        }
        // Always quote command-string arguments so paths containing &, (, spaces or other
        // shell metacharacters cannot change the command.
        return "\"" + value.replace("\"", "\\\"") + "\"";
    }

    private String powerShellQuote(String value)
    {
        if (value == null)
        {
            return "''";
        }
        // Single quotes keep $, ;, & and spaces literal. A literal single quote is doubled.
        return "'" + value.replace("'", "''") + "'";
    }
}
