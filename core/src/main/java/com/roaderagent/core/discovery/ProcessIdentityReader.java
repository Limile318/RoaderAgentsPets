package com.roaderagent.core.discovery;

import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Read-only process evidence. Process liveness, creation time and executable identity are used
 * only to validate registrations and candidates; they never create a session id.
 */
public final class ProcessIdentityReader
{
    private static final Set<String> SUPPORTED = Set.of(
            "codex", "codex.exe", "opencode", "opencode.exe", "claude", "claude.exe");

    /**
     * One process identity snapshot.
     *
     * @param pid process id
     * @param parentPid parent process id, may be zero
     * @param executable command line or executable path
     * @param startedAt creation time
     * @param user current user
     * @param agentName normalized supported agent name, or null
     */
    public record ProcessIdentity(
            long pid,
            long parentPid,
            String executable,
            Instant startedAt,
            String user,
            String agentName)
    {
        /**
         * Indicates whether this process still has the same creation time.
         *
         * @return true when live and unchanged
         */
        public boolean isLive()
        {
            return ProcessIdentityReader.isLive(pid, startedAt);
        }
    }

    private ProcessIdentityReader()
    {
    }

    public static Set<String> supportedNames()
    {
        return SUPPORTED;
    }

    /**
     * Finds the closest supported agent ancestor, including the current process.
     *
     * @return identity or empty when the chain cannot be identified
     */
    public static Optional<ProcessIdentity> findAgentAncestor()
    {
        ProcessHandle current = ProcessHandle.current();
        for (int depth = 0; depth < 12 && current != null; depth++)
        {
            ProcessIdentity identity = snapshot(current);
            if (identity.agentName() != null)
            {
                return Optional.of(identity);
            }
            current = current.parent().orElse(null);
        }
        return Optional.empty();
    }

    /**
     * Returns a snapshot of one process.
     *
     * @param pid process id
     * @return identity or empty
     */
    public static Optional<ProcessIdentity> byPid(long pid)
    {
        return ProcessHandle.of(pid).map(ProcessIdentityReader::snapshot);
    }

    /**
     * Indicates whether a pid still exists with the same creation time.
     *
     * @param pid process id
     * @param startedAt expected creation time, null when unknown
     * @return true when live and unchanged
     */
    public static boolean isLive(long pid, Instant startedAt)
    {
        Optional<ProcessHandle> handle = ProcessHandle.of(pid);
        if (handle.isEmpty() || !handle.get().isAlive())
        {
            return false;
        }
        if (startedAt == null)
        {
            return true;
        }
        return handle.get().info().startInstant()
                .map(startedAt::equals)
                .orElse(false);
    }

    /**
     * Indicates whether the given user is the current user. Windows user names usually carry a
     * domain prefix; only the account name is compared.
     *
     * @param user process user
     * @return true when it matches the current account
     */
    public static boolean isCurrentUser(String user)
    {
        if (user == null || user.isBlank())
        {
            return false;
        }
        String current = System.getProperty("user.name", "");
        String candidate = user;
        int slash = Math.max(candidate.lastIndexOf('\\'), candidate.lastIndexOf('/'));
        if (slash >= 0)
        {
            candidate = candidate.substring(slash + 1);
        }
        return candidate.equalsIgnoreCase(current);
    }

    /**
     * Returns a stable label for the current Windows logon session, when the environment
     * exposes one. It is used only as liveness evidence, never as a session key.
     *
     * @return logon session label or null
     */
    public static String currentLoginSession()
    {
        String value = System.getenv("SESSIONNAME");
        return value == null || value.isBlank() ? null : value;
    }

    /**
     * Compares a recorded logon session label with the current process. A missing value on
     * either side is not treated as a mismatch, because the process may not expose it.
     *
     * @param recorded recorded label
     * @return true when compatible
     */
    public static boolean isCurrentLoginSession(String recorded)
    {
        String current = currentLoginSession();
        return recorded == null || recorded.isBlank() || current == null
                || current.equalsIgnoreCase(recorded);
    }

    private static ProcessIdentity snapshot(ProcessHandle handle)
    {
        ProcessHandle.Info info = handle.info();
        String command = info.command().orElse(null);
        Instant started = info.startInstant().orElse(null);
        String user = info.user().orElse(null);
        ProcessHandle parent = handle.parent().orElse(null);
        return new ProcessIdentity(handle.pid(), parent == null ? 0 : parent.pid(),
                command == null ? info.commandLine().orElse(null) : command,
                started, user, agentName(command == null ? info.commandLine().orElse(null) : command));
    }

    private static String agentName(String command)
    {
        if (command == null || command.isBlank())
        {
            return null;
        }
        String normalized = command.toLowerCase(Locale.ROOT);
        int slash = Math.max(normalized.lastIndexOf('\\'), normalized.lastIndexOf('/'));
        String base = slash >= 0 ? normalized.substring(slash + 1) : normalized;
        if (SUPPORTED.contains(base))
        {
            return base.replace(".exe", "");
        }
        // npm launchers are often node.exe with the CLI name in the argument list. Only accept
        // an exact token, never a substring of an arbitrary command line.
        for (String token : normalized.split("\\s+"))
        {
            String candidate = token.replace("\"", "");
            int tokenSlash = Math.max(candidate.lastIndexOf('\\'), candidate.lastIndexOf('/'));
            String tokenBase = tokenSlash >= 0 ? candidate.substring(tokenSlash + 1) : candidate;
            if (SUPPORTED.contains(tokenBase))
            {
                return tokenBase.replace(".exe", "");
            }
        }
        return null;
    }
}
