package com.roaderagent.core.domain;

import java.util.Locale;
import java.util.Optional;

/**
 * Normalized event kinds. Kind names are connector-independent; a kind never implies more
 * than the source actually reported (for example TURN_STOPPED is not task success).
 */
public enum EventKind
{
    PERMISSION_REQUEST,
    USER_QUESTION,
    TURN_STOPPED,
    TASK_COMPLETED,
    /** Trusted current-generation execution evidence, for example a model sampling start. */
    EXECUTION_STARTED,
    /** Explicit source-reported terminal failure for the current execution. */
    EXECUTION_FAILED,
    PROGRESS,
    ERROR,
    CONNECTION_LOST,
    SESSION_STARTED,
    REQUEST_RESOLVED,
    USAGE_SNAPSHOT;

    /**
     * Indicates whether the kind creates a pending item that must be handled in the source.
     *
     * @return true for permission and question kinds
     */
    public boolean isPendingKind()
    {
        return this == PERMISSION_REQUEST || this == USER_QUESTION;
    }

    /**
     * Indicates whether the kind carries a source-reported terminal state for one task.
     *
     * @return true for TASK_COMPLETED
     */
    public boolean isTerminalKind()
    {
        return this == TASK_COMPLETED;
    }

    /**
     * Indicates whether this kind is a trusted interaction reminder that may appear in the
     * information window. Registration, usage snapshots and resolution bookkeeping are excluded.
     *
     * @return true for permission, question, turn end, task completion, error and progress
     */
    public boolean isInteractionKind()
    {
        return switch (this)
        {
            case PERMISSION_REQUEST, USER_QUESTION, TURN_STOPPED, TASK_COMPLETED, ERROR, PROGRESS,
                    EXECUTION_FAILED -> true;
            case EXECUTION_STARTED, CONNECTION_LOST, SESSION_STARTED, REQUEST_RESOLVED,
                    USAGE_SNAPSHOT -> false;
        };
    }

    /**
     * Indicates whether this kind is trusted current-generation execution evidence.
     *
     * @return true only for EXECUTION_STARTED
     */
    public boolean isExecutionEvidence()
    {
        return this == EXECUTION_STARTED;
    }

    /**
     * Returns the user-facing Chinese label.
     *
     * @return label
     */
    public String displayName()
    {
        return switch (this)
        {
            case PERMISSION_REQUEST -> "权限请求";
            case USER_QUESTION -> "等待回答";
            case TURN_STOPPED -> "本轮结束";
            case TASK_COMPLETED -> "任务完成";
            case EXECUTION_STARTED -> "开始执行";
            case EXECUTION_FAILED -> "执行失败";
            case PROGRESS -> "关键进度";
            case ERROR -> "来源错误";
            case CONNECTION_LOST -> "来源断开";
            case SESSION_STARTED -> "会话开始";
            case REQUEST_RESOLVED -> "请求已结束";
            case USAGE_SNAPSHOT -> "用量快照";
        };
    }

    /**
     * Parses a wire value such as {@code PermissionRequest} or {@code permission_request}.
     *
     * @param value incoming value
     * @return matching kind, or empty when unknown
     */
    public static Optional<EventKind> fromWire(String value)
    {
        if (value == null)
        {
            return Optional.empty();
        }
        String normalized = value.strip().toUpperCase(Locale.ROOT).replace('-', '_');
        for (EventKind kind : values())
        {
            if (kind.name().equals(normalized))
            {
                return Optional.of(kind);
            }
        }
        return Optional.empty();
    }
}
