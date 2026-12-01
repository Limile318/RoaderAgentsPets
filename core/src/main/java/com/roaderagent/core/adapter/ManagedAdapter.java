package com.roaderagent.core.adapter;

import com.roaderagent.core.domain.AgentKind;

/**
 * Reserved boundary for managed adapters such as Codex App Server and DeepSeek Harness.
 * v1 does not implement them; they must not be presented as supported CLI coverage.
 */
public interface ManagedAdapter
{
    /**
     * Stable adapter id.
     *
     * @return id
     */
    String adapterId();

    /**
     * Agent kind served by this adapter.
     *
     * @return agent kind
     */
    AgentKind agent();

    /**
     * Indicates whether this build ships an implementation.
     *
     * @return false in v1
     */
    boolean implemented();

    /**
     * Indicates whether the adapter can attach to an already-running native CLI session.
     *
     * @return false until verified
     */
    boolean canAttachExistingCli();

    /**
     * Indicates whether the adapter can deliver approval requests while preserving the native
     * approval path.
     *
     * @return false until verified
     */
    boolean canRequestApproval();

    /**
     * User-facing limitation.
     *
     * @return note
     */
    String limitation();
}
