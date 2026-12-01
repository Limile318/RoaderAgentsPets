package com.roaderagent.core.discovery;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Enumerates supported agent processes owned by the current Windows user. This is a
 * low-frequency discovery aid only; it never invents session ids or activity.
 */
public final class ProcessScanner
{
    /**
     * Scans current-user processes.
     *
     * @param limit maximum candidates
     * @return candidates sorted by agent and pid
     */
    public List<ProcessCandidate> scan(int limit)
    {
        List<ProcessCandidate> candidates = new ArrayList<>();
        ProcessHandle.allProcesses().forEach(handle ->
        {
            if (candidates.size() >= limit)
            {
                return;
            }
            Optional<ProcessIdentityReader.ProcessIdentity> identity =
                    ProcessIdentityReader.byPid(handle.pid());
            if (identity.isEmpty())
            {
                return;
            }
            ProcessIdentityReader.ProcessIdentity process = identity.get();
            if (process.agentName() == null || !process.isLive()
                    || !ProcessIdentityReader.isCurrentUser(process.user()))
            {
                return;
            }
            candidates.add(new ProcessCandidate(process.agentName(), process.pid(),
                    process.startedAt(), process.executable(), process.user()));
        });
        candidates.sort(Comparator.comparing(ProcessCandidate::agentName)
                .thenComparingLong(ProcessCandidate::pid));
        return candidates;
    }
}
