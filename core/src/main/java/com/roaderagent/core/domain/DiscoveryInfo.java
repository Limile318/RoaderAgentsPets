package com.roaderagent.core.domain;

import java.time.Instant;

/**
 * Independent source facts for one session. Registration only proves that a session is
 * discoverable; process liveness, access state, event freshness and activity are separate.
 */
public final class DiscoveryInfo
{
    public ProcessState processState = ProcessState.NOT_OBSERVED;
    public AccessState accessState = AccessState.AWAITING_VERIFICATION;
    public Freshness freshness = Freshness.UNKNOWN;
    public Instant lastTrustedAt;
    public Long pid;
    public Instant processStartedAt;
    public String executable;
    public String registrationId;
    public String note;

    /**
     * Returns a copy.
     *
     * @return copy
     */
    public DiscoveryInfo copy()
    {
        DiscoveryInfo copy = new DiscoveryInfo();
        copy.processState = processState;
        copy.accessState = accessState;
        copy.freshness = freshness;
        copy.lastTrustedAt = lastTrustedAt;
        copy.pid = pid;
        copy.processStartedAt = processStartedAt;
        copy.executable = executable;
        copy.registrationId = registrationId;
        copy.note = note;
        return copy;
    }

    /**
     * Returns a compact display line for the panel.
     *
     * @return display line
     */
    public String displayText()
    {
        StringBuilder builder = new StringBuilder();
        builder.append(accessState.displayName());
        if (processState != ProcessState.NOT_OBSERVED)
        {
            builder.append(" · 进程").append(processLabel());
        }
        builder.append(" · 新鲜度 ").append(freshness.displayName());
        if (lastTrustedAt != null)
        {
            builder.append(" · 最后可信 ").append(lastTrustedAt);
        }
        if (note != null && !note.isBlank())
        {
            builder.append(" · ").append(note);
        }
        return builder.toString();
    }

    private String processLabel()
    {
        return switch (processState)
        {
            case CANDIDATE -> "候选";
            case VERIFIED -> "已验证";
            case EXITED -> "已退出";
            case NOT_OBSERVED -> "未观察";
        };
    }
}
