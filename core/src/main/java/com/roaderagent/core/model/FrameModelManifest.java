package com.roaderagent.core.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Immutable, verified animation description for one skin of a frame-based model package.
 *
 * <p>The manifest is produced by {@code FrameModelLibrary} after checking every referenced PNG.
 * It contains only resource references (absolute, already validated PNG paths), never decoded
 * pixels, source credentials or original prompts. A skin is animation-capable only when its
 * {@code idle} action is usable; every other action may degrade on its own.</p>
 *
 * @param schemaVersion manifest schema version, always 1
 * @param name character display name
 * @param group optional group name
 * @param skinId package-unique skin id
 * @param skinName display name of the skin
 * @param manifestPath absolute path of the source manifest
 * @param actions verified actions in manifest order, rejected actions keep their error
 * @param diagnostics non-fatal notes such as canonical loop normalization
 */
public record FrameModelManifest(
        int schemaVersion,
        String name,
        String group,
        String skinId,
        String skinName,
        String manifestPath,
        List<FrameAction> actions,
        List<String> diagnostics)
{
    /**
     * Maximum decoded image budget per skin. Width x height x 4 bytes is charged once per unique
     * image; the library uses the same figure when deciding whether a skin fits.
     */
    public static final long MAX_SKIN_IMAGE_BYTES = 64L * 1024L * 1024L;

    public FrameModelManifest
    {
        actions = actions == null ? List.of() : List.copyOf(actions);
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
    }

    /**
     * Returns the idle action when it is usable.
     *
     * @return idle action
     */
    public Optional<FrameAction> idle()
    {
        return FrameAction.find(actions, "idle").filter(FrameAction::isAvailable);
    }

    /**
     * Indicates whether this skin can be selected for animation.
     *
     * @return true when idle is usable
     */
    public boolean isAnimationCapable()
    {
        return idle().isPresent();
    }

    /**
     * Returns the action names that can be played.
     *
     * @return usable action names
     */
    public List<String> availableActionNames()
    {
        List<String> names = new ArrayList<>();
        for (FrameAction action : actions)
        {
            if (action.isAvailable())
            {
                names.add(action.name());
            }
        }
        return List.copyOf(names);
    }

    /**
     * Resolves a requested action, falling back to idle and reporting the reason.
     *
     * @param requested requested action name, may be null
     * @return selection, never empty when the skin is animation-capable
     */
    public Optional<Selection> select(String requested)
    {
        String canonical = requested == null || requested.isBlank()
                ? "idle" : requested.toLowerCase(Locale.ROOT);
        Optional<FrameAction> exact = FrameAction.find(actions, canonical)
                .filter(FrameAction::isAvailable);
        if (exact.isPresent())
        {
            return Optional.of(new Selection(exact.get(), canonical, false, null));
        }
        Optional<FrameAction> idle = idle();
        if (idle.isEmpty())
        {
            return Optional.empty();
        }
        String reason = FrameAction.find(actions, canonical)
                .map(action -> "动作 " + canonical + " 不可用：" + safe(action.error())
                        + "；已回退 idle 首帧")
                .orElse("缺少动作 " + canonical + "；已回退 idle 首帧");
        return Optional.of(new Selection(idle.get(), canonical, true, reason));
    }

    /**
     * Returns a deep copy safe for persistence and IPC.
     *
     * @return independent copy
     */
    public FrameModelManifest copy()
    {
        List<FrameAction> copied = new ArrayList<>();
        for (FrameAction action : actions)
        {
            copied.add(new FrameAction(action.name(), action.fps(), action.loop(),
                    action.anchorX(), action.anchorY(), new ArrayList<>(action.frames()),
                    new ArrayList<>(action.frameDurationsMs()), action.error()));
        }
        return new FrameModelManifest(schemaVersion, name, group, skinId, skinName, manifestPath,
                copied, new ArrayList<>(diagnostics));
    }

    /**
     * Returns a first-frame preview reference for static fallback.
     *
     * @return first idle frame
     */
    public Optional<FrameRef> previewFrame()
    {
        return idle().flatMap(action -> action.frames().stream().findFirst());
    }

    private static String safe(String value)
    {
        return value == null || value.isBlank() ? "未知原因" : value;
    }

    /**
     * Result of resolving one requested action.
     *
     * @param action selected action (requested or idle)
     * @param requested the originally requested name
     * @param fallback true when the requested action was unavailable
     * @param note degradation reason, null when the request matched
     */
    public record Selection(FrameAction action, String requested, boolean fallback, String note)
    {
    }
}
