package com.roaderagent.core.render;

import com.roaderagent.core.model.FrameAction;
import com.roaderagent.core.model.FrameModelManifest;
import com.roaderagent.core.model.FrameRef;
import com.roaderagent.core.model.ModelEntry;

import java.util.ArrayList;
import java.util.List;

/**
 * Animation boundary sent to the renderer. It carries only verified resource references, the
 * model generation, the requested action and, for one-shot reminders, the committed event key.
 * No decoded pixels and no source credentials cross the IPC boundary.
 *
 * <p>{@code frameDurationsMs} is the verified per-frame timing list for v2.8 atlas manifests.
 * An empty list means the renderer derives milliseconds from the action frame rate.</p>
 *
 * @param runtimeAvailable true when this distribution can play the animation
 * @param runtime {@code javafx-frame} for imported frame packages, {@code builtin} for the
 *                bundled original character, null for a blocked static entry
 * @param modelKey stable model key
 * @param generation main-process model generation, used to discard stale callbacks
 * @param skinId skin id
 * @param action action to play
 * @param oneShotEventId committed reminder event key, null for looping actions
 * @param oneShotPriority reminder precedence
 * @param note degradation reason, null when fully available
 * @param actions verified actions for the current skin; empty for the built-in runtime
 * @param frameDurationsMs verified per-frame dwell times for the selected action
 * @param totalDurationMs verified loop duration, 0 when derived from frame rate
 */
public record AnimationSpec(
        boolean runtimeAvailable,
        String runtime,
        String modelKey,
        long generation,
        String skinId,
        String action,
        String oneShotEventId,
        int oneShotPriority,
        String note,
        List<FrameAction> actions,
        List<Integer> frameDurationsMs,
        long totalDurationMs)
{
    public static final String RUNTIME_JAVAFX = "javafx-frame";
    public static final String RUNTIME_BUILTIN = "builtin";

    public AnimationSpec
    {
        actions = actions == null ? List.of() : List.copyOf(actions);
        frameDurationsMs = frameDurationsMs == null ? List.of() : List.copyOf(frameDurationsMs);
    }

    /**
     * Compatibility constructor for callers that only know a frame rate.
     */
    public AnimationSpec(boolean runtimeAvailable, String runtime, String modelKey, long generation,
            String skinId, String action, String oneShotEventId, int oneShotPriority, String note,
            List<FrameAction> actions)
    {
        this(runtimeAvailable, runtime, modelKey, generation, skinId, action, oneShotEventId,
                oneShotPriority, note, actions, List.of(), 0);
    }

    /**
     * Returns the blocked boundary used when no authorized runtime is bundled.
     *
     * @param skeletonPath skeleton path for diagnostics
     * @param atlasPaths atlas paths for diagnostics
     * @param stateAnimation requested animation name
     * @return blocked spec
     */
    public static AnimationSpec blocked(String skeletonPath, List<String> atlasPaths,
            String stateAnimation)
    {
        return new AnimationSpec(false, null, null, 0, null, stateAnimation, null, 0,
                "未集成经授权的 Spine 3.8 运行库与合法样本，动画不可播放；保留静态预览与文字状态",
                List.of(), List.of(), 0);
    }

    /**
     * Creates the built-in original character animation.
     *
     * @param action requested action
     * @param eventId one-shot event key, null for a looping action
     * @param priority reminder precedence
     * @param note degradation note, null when the requested action exists
     * @return spec
     */
    public static AnimationSpec builtin(String action, String eventId, int priority, String note)
    {
        return new AnimationSpec(true, RUNTIME_BUILTIN, "builtin:original", 0, "default",
                action, eventId, priority, note, List.of(), List.of(), 0);
    }

    /**
     * Creates a frame-package animation from a verified entry.
     *
     * @param entry imported frame entry
     * @param requested requested action
     * @param eventId one-shot event key, null for a looping action
     * @param priority reminder precedence
     * @param generation model generation
     * @return spec, or a blocked spec when the entry cannot animate
     */
    public static AnimationSpec frame(ModelEntry entry, String requested, String eventId,
            int priority, long generation)
    {
        if (entry == null || entry.animation == null)
        {
            return new AnimationSpec(false, null, entry == null ? null : entry.key, generation,
                    entry == null ? null : entry.skin, requested, eventId, priority,
                    entry == null ? "没有绑定动画模型"
                            : "模型不可播放：" + safe(entry.validationNote),
                    List.of(), List.of(), 0);
        }
        FrameModelManifest manifest = entry.animation;
        var selection = manifest.select(requested);
        if (selection.isEmpty())
        {
            return new AnimationSpec(false, null, entry.key, generation, entry.skin, requested,
                    eventId, priority, "模型缺少可用的 idle 动作", List.of(), List.of(), 0);
        }
        FrameModelManifest.Selection chosen = selection.get();
        String action = chosen.action().name();
        String note = chosen.note();
        List<FrameAction> actions = new ArrayList<>();
        for (FrameAction frameAction : manifest.actions())
        {
            if (frameAction.isAvailable())
            {
                actions.add(frameAction);
            }
        }
        List<Integer> durations = chosen.action().verifiedDurations();
        long total = chosen.action().hasPerFrameDurations()
                ? chosen.action().totalDurationMs() : 0;
        return new AnimationSpec(true, RUNTIME_JAVAFX, entry.key, generation, entry.skin, action,
                PetActions.loops(action) ? null : eventId, priority, note, actions, durations,
                total);
    }

    /**
     * Creates a one-frame spec from a verified first frame. Used when timing or a later frame is
     * broken but the first frame is safe to draw, and for legacy static previews that still have
     * a usable frame region.
     *
     * @param entry imported entry with a manifest and first frame
     * @param note degradation reason
     * @param generation model generation
     * @return spec; unavailable when no first frame exists
     */
    public static AnimationSpec firstFrame(ModelEntry entry, String note, long generation)
    {
        if (entry == null || entry.animation == null)
        {
            return new AnimationSpec(false, null, entry == null ? null : entry.key, generation,
                    entry == null ? null : entry.skin, PetActions.IDLE, null, 0,
                    safe(note), List.of(), List.of(), 0);
        }
        FrameRef first = entry.previewFrame;
        if (first == null)
        {
            first = entry.animation.previewFrame().orElse(null);
        }
        if (first == null)
        {
            return new AnimationSpec(false, null, entry.key, generation, entry.skin,
                    PetActions.IDLE, null, 0, safe(note), List.of(), List.of(), 0);
        }
        FrameAction still = new FrameAction(PetActions.IDLE, 1, true, first.width() / 2,
                first.height() / 2, List.of(first), List.of(1000), null);
        return new AnimationSpec(true, RUNTIME_JAVAFX, entry.key, generation, entry.skin,
                PetActions.IDLE, null, 0, safe(note), List.of(still), List.of(1000), 1000);
    }

    /**
     * Indicates whether a one-shot action is requested.
     *
     * @return true when an event key is present
     */
    public boolean isOneShot()
    {
        return oneShotEventId != null && !oneShotEventId.isBlank();
    }

    private static String safe(String value)
    {
        return value == null || value.isBlank() ? "未知原因" : value;
    }
}
