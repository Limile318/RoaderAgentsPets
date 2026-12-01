package com.roaderagent.core.render;

import java.util.List;

/**
 * Visual snapshot sent to the renderer child process.
 *
 * @param state pet state
 * @param pendingCount confirmed open requests across all agents
 * @param agentCounts positive execution count rows in fixed agent order, never session data
 * @param modelImagePath static preview image, null for animated or built-in characters
 * @param modelLabel model label, null when no model is bound
 * @param fallbackNote reason for a degraded display
 * @param badgeText short badge text
 * @param animation animation request, null when only the default icon is available
 * @param modelGeneration model generation, used to discard stale load callbacks
 * @param elevationEventId safe temporary-elevation marker, never a source event key
 * @param elevatedUntilEpochMillis elevation expiry, 0 when not elevated
 * @param petAlwaysOnTop continuous always-on-top preference; a trusted reminder may add a
 *                        short elevation
 * @param petSizeDip discrete avatar window size: 40, 48, 56 or 72 DIP
 * @param avatarPixelWidth target physical pixel width reported by the renderer, 0 when unknown
 * @param avatarPixelHeight target physical pixel height reported by the renderer, 0 when unknown
 * @param elevationGeneration visual generation for the temporary elevation acknowledgement
 */
public record RendererVisualState(
        RendererPetState state,
        int pendingCount,
        List<AgentCountRow> agentCounts,
        String modelImagePath,
        String modelLabel,
        String fallbackNote,
        String badgeText,
        AnimationSpec animation,
        long modelGeneration,
        String elevationEventId,
        long elevatedUntilEpochMillis,
        boolean petAlwaysOnTop,
        int petSizeDip,
        int avatarPixelWidth,
        int avatarPixelHeight,
        long elevationGeneration)
{
    public static final int DEFAULT_SIZE_DIP = 48;

    public RendererVisualState
    {
        agentCounts = agentCounts == null ? List.of() : List.copyOf(agentCounts);
        petSizeDip = normalizeSize(petSizeDip);
    }

    /**
     * Compatibility constructor without a temporary-elevation generation.
     *
     * @param state pet state
     * @param pendingCount pending count
     * @param agentCounts count rows
     * @param modelImagePath static preview path
     * @param modelLabel model label
     * @param fallbackNote degradation note
     * @param badgeText badge text
     * @param animation animation
     * @param modelGeneration model generation
     * @param elevationEventId elevation event
     * @param elevatedUntilEpochMillis elevation expiry
     * @param petAlwaysOnTop continuous preference
     * @param petSizeDip size
     * @param avatarPixelWidth pixel width
     * @param avatarPixelHeight pixel height
     */
    public RendererVisualState(RendererPetState state, int pendingCount,
            List<AgentCountRow> agentCounts, String modelImagePath, String modelLabel,
            String fallbackNote, String badgeText, AnimationSpec animation, long modelGeneration,
            String elevationEventId, long elevatedUntilEpochMillis, boolean petAlwaysOnTop,
            int petSizeDip, int avatarPixelWidth, int avatarPixelHeight)
    {
        this(state, pendingCount, agentCounts, modelImagePath, modelLabel, fallbackNote, badgeText,
                animation, modelGeneration, elevationEventId, elevatedUntilEpochMillis,
                petAlwaysOnTop, petSizeDip, avatarPixelWidth, avatarPixelHeight, 0);
    }

    /**
     * Compatibility constructor using the default 48 DIP canvas without count rows.
     */
    public RendererVisualState(RendererPetState state, int pendingCount,
            String modelImagePath, String modelLabel, String fallbackNote, String badgeText,
            AnimationSpec animation, long modelGeneration, String elevationEventId,
            long elevatedUntilEpochMillis, boolean petAlwaysOnTop)
    {
        this(state, pendingCount, List.of(), modelImagePath, modelLabel, fallbackNote, badgeText,
                animation, modelGeneration, elevationEventId, elevatedUntilEpochMillis,
                petAlwaysOnTop, DEFAULT_SIZE_DIP, 0, 0);
    }

    /**
     * Returns a copy with a discrete avatar size.
     *
     * @param sizeDip requested size
     * @return copy
     */
    public RendererVisualState withSizeDip(int sizeDip)
    {
        return new RendererVisualState(state, pendingCount, agentCounts, modelImagePath,
                modelLabel, fallbackNote, badgeText, animation, modelGeneration, elevationEventId,
                elevatedUntilEpochMillis, petAlwaysOnTop, normalizeSize(sizeDip),
                avatarPixelWidth, avatarPixelHeight, elevationGeneration);
    }

    /**
     * Returns a copy with the renderer-reported avatar pixel size.
     *
     * @param width physical pixel width
     * @param height physical pixel height
     * @return copy
     */
    public RendererVisualState withAvatarPixels(int width, int height)
    {
        return new RendererVisualState(state, pendingCount, agentCounts, modelImagePath,
                modelLabel, fallbackNote, badgeText, animation, modelGeneration, elevationEventId,
                elevatedUntilEpochMillis, petAlwaysOnTop, petSizeDip, width, height,
                elevationGeneration);
    }

    /**
     * Returns a copy with a temporary-elevation generation and deadline.
     *
     * @param generation visual generation
     * @param eventKey trusted event key, null to end
     * @param deadlineMillis deadline, 0 to end
     * @return copy
     */
    public RendererVisualState withElevation(long generation, String eventKey,
            long deadlineMillis)
    {
        return new RendererVisualState(state, pendingCount, agentCounts, modelImagePath,
                modelLabel, fallbackNote, badgeText, animation, modelGeneration, eventKey,
                deadlineMillis, petAlwaysOnTop, petSizeDip, avatarPixelWidth, avatarPixelHeight,
                generation);
    }

    /**
     * Normalizes a requested size to the supported discrete set.
     *
     * @param size requested size
     * @return 40, 48, 56 or 72
     */
    public static int normalizeSize(int size)
    {
        return size == 40 || size == 48 || size == 56 || size == 72 ? size : DEFAULT_SIZE_DIP;
    }

    /**
     * Fallback state used when the renderer is unavailable.
     *
     * @param reason degradation reason
     * @return icon-only state
     */
    public static RendererVisualState iconOnly(String reason)
    {
        return new RendererVisualState(RendererPetState.ICON_ONLY, 0, List.of(), null, null,
                reason, "", null, 0, null, 0, false, DEFAULT_SIZE_DIP, 0, 0);
    }
}
