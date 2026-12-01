package com.roaderagent.bridge;

import com.roaderagent.core.domain.AgentKind;

import java.time.Duration;

/**
 * Bridge command line options. All required values are supplied by the authorized connector
 * entry; no ambient configuration is read.
 *
 * @param agent agent kind
 * @param connectorId connector instance
 * @param pipeName short pipe name
 * @param token authorization token
 * @param statusLine whether to print a status line and send a usage snapshot
 * @param debug whether diagnostics may be written to stderr
 * @param sendTimeout total send timeout
 * @param registrationRoot per-user discovery registration directory, may be null
 */
public record BridgeOptions(
        AgentKind agent,
        String connectorId,
        String pipeName,
        String token,
        boolean statusLine,
        boolean debug,
        Duration sendTimeout,
        String registrationRoot)
{
    /**
     * Parses command line arguments.
     *
     * @param args arguments
     * @return options
     * @throws IllegalArgumentException when a required option is missing
     */
    public static BridgeOptions parse(String[] args)
    {
        String agentValue = null;
        String connectorId = null;
        String pipeName = null;
        String token = null;
        String registrationRoot = null;
        boolean statusLine = false;
        boolean debug = false;
        for (int index = 0; index < args.length; index++)
        {
            String arg = args[index];
            switch (arg)
            {
                case "--agent" -> agentValue = next(args, ++index, arg);
                case "--connector" -> connectorId = next(args, ++index, arg);
                case "--pipe" -> pipeName = next(args, ++index, arg);
                case "--token" -> token = next(args, ++index, arg);
                case "--mode" ->
                {
                    String mode = next(args, ++index, arg);
                    statusLine = "statusline".equalsIgnoreCase(mode);
                }
                case "--registration-root" -> registrationRoot = next(args, ++index, arg);
                case "--debug" -> debug = true;
                case "--marker" -> next(args, ++index, arg);
                default ->
                {
                    // Unknown options are ignored so a newer launcher stays compatible.
                }
            }
        }
        if (agentValue == null || connectorId == null || pipeName == null || token == null)
        {
            throw new IllegalArgumentException("missing required bridge options");
        }
        AgentKind agent = AgentKind.fromWire(agentValue)
                .orElseThrow(() -> new IllegalArgumentException("unknown agent"));
        return new BridgeOptions(agent, connectorId, pipeName, token, statusLine, debug,
                Duration.ofMillis(statusLine ? 120 : 250), registrationRoot);
    }

    private static String next(String[] args, int index, String option)
    {
        if (index >= args.length)
        {
            throw new IllegalArgumentException("missing value for " + option);
        }
        return args[index];
    }
}
