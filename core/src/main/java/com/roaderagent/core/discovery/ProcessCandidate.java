package com.roaderagent.core.discovery;

import java.time.Instant;

/**
 * Process-only discovery result. It is displayed separately and never becomes a session,
 * because a process alone cannot prove a native session id or pending request.
 *
 * @param agentName normalized agent name
 * @param pid process id
 * @param startedAt creation time
 * @param executable executable or command line
 * @param user process account
 */
public record ProcessCandidate(
        String agentName,
        long pid,
        Instant startedAt,
        String executable,
        String user)
{
    /**
     * Returns a short label for the panel.
     *
     * @return label
     */
    public String displayText()
    {
        return agentName + " · PID " + pid + " · 进程候选，缺少可信会话 ID";
    }
}
