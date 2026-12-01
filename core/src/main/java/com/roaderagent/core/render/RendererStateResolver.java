package com.roaderagent.core.render;

import com.roaderagent.core.domain.AgentSnapshot;
import com.roaderagent.core.domain.AgentStatus;
import com.roaderagent.core.domain.SessionActivity;
import com.roaderagent.core.domain.SessionSnapshot;
import com.roaderagent.core.model.ModelEntry;
import com.roaderagent.core.model.ModelPreview;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Resolves which visual the renderer should show. Broken models and missing animations degrade
 * to the built-in original character, then to the vector/icon fallback; a failed renderer
 * degrades to the tray icon.
 */
public final class RendererStateResolver
{
    /**
     * Resolves a visual state from the Agent-level projection. This is the v3.0 entry point.
     *
     * @param agents agent snapshots in fixed order
     * @param modelEntry bound model, may be null for the built-in character
     * @param rendererAvailable whether the child renderer is running
     * @param now current time
     * @param trigger committed reminder trigger, null for a normal refresh
     * @param modelGeneration current model generation
     * @param elevationEventId trusted event that authorized elevation, null when normal level
     * @param elevatedUntil elevation expiry epoch millis, 0 when normal level
     * @param petAlwaysOnTop continuous always-on-top preference
     * @return visual state
     */
    public RendererVisualState resolveAgents(
            List<AgentSnapshot> agents,
            ModelEntry modelEntry,
            boolean rendererAvailable,
            Instant now,
            RenderTrigger trigger,
            long modelGeneration,
            String elevationEventId,
            long elevatedUntil,
            boolean petAlwaysOnTop)
    {
        return resolveAgents(agents, modelEntry, rendererAvailable, now, trigger, modelGeneration,
                elevationEventId, elevatedUntil, petAlwaysOnTop, 0);
    }

    /**
     * Resolves a visual state with a temporary-elevation visual generation.
     *
     * @param agents agent snapshots in fixed order
     * @param modelEntry bound model
     * @param rendererAvailable renderer availability
     * @param now current time
     * @param trigger reminder trigger
     * @param modelGeneration model generation
     * @param elevationEventId elevation event
     * @param elevatedUntil elevation expiry
     * @param petAlwaysOnTop continuous preference
     * @param elevationGeneration temporary elevation generation
     * @return visual state
     */
    public RendererVisualState resolveAgents(
            List<AgentSnapshot> agents,
            ModelEntry modelEntry,
            boolean rendererAvailable,
            Instant now,
            RenderTrigger trigger,
            long modelGeneration,
            String elevationEventId,
            long elevatedUntil,
            boolean petAlwaysOnTop,
            long elevationGeneration)
    {
        if (!rendererAvailable)
        {
            return RendererVisualState.iconOnly("渲染进程不可用，托盘与面板仍可使用");
        }
        List<AgentSnapshot> safeAgents = agents == null ? List.of() : agents;
        List<AgentCountRow> counts = new ArrayList<>();
        int pendingAgents = 0;
        boolean working = false;
        for (AgentSnapshot agent : safeAgents)
        {
            if (agent.hasPending())
            {
                pendingAgents++;
            }
            if (agent.runningCount() > 0)
            {
                working = true;
            }
            if (agent.runningCount() > 0 || agent.permissionPendingCount() > 0)
            {
                counts.add(new AgentCountRow(agent.agent().wireName(), agent.displayName(),
                        agent.runningCount(), agent.permissionPendingCount()));
            }
        }
        RendererPetState state = working ? RendererPetState.WORKING
                : pendingAgents > 0 ? RendererPetState.PENDING : RendererPetState.IDLE;
        String baseAction = PetActions.baseAction(working);
        String requested = trigger == null || trigger.action() == null
                ? baseAction : trigger.action();
        String oneShotEventId = PetActions.loops(requested)
                ? null : (trigger == null ? null : trigger.eventKey());
        int oneShotPriority = PetActions.priority(requested);

        String modelPath = null;
        String modelLabel = null;
        String fallback = null;
        AnimationSpec animation;

        if (modelEntry == null)
        {
            modelLabel = "内置像素头像";
            animation = AnimationSpec.builtin(requested, oneShotEventId, oneShotPriority, null);
        }
        else
        {
            modelLabel = modelEntry.displayLabel();
            if (modelEntry.isAnimationCapable())
            {
                animation = AnimationSpec.frame(modelEntry, requested, oneShotEventId,
                        oneShotPriority, modelGeneration);
                if (!animation.runtimeAvailable())
                {
                    fallback = "模型动画不可用：" + animation.note();
                }
            }
            else if (ModelEntry.FORMAT_ATLAS_PNG.equals(modelEntry.effectiveFormat())
                    || (ModelEntry.FORMAT_FRAME_PNG.equals(modelEntry.effectiveFormat())
                    && modelEntry.animation != null))
            {
                String reason = modelEntry.validationNote == null
                        ? "图集时序不可用，仅显示首帧"
                        : modelEntry.validationNote;
                animation = AnimationSpec.firstFrame(modelEntry, reason, modelGeneration);
                if (animation.runtimeAvailable())
                {
                    fallback = join(fallback, "仅首帧：" + reason);
                }
                else
                {
                    fallback = join(fallback, "图集首帧不可用，使用内置像素头像");
                    animation = AnimationSpec.builtin(requested, oneShotEventId,
                            oneShotPriority, fallback);
                }
            }
            else if (modelEntry.loadable && modelEntry.previewImage != null)
            {
                if (ModelEntry.FORMAT_FRAME_PNG.equals(modelEntry.effectiveFormat()))
                {
                    fallback = "模型动画不可用，使用内置像素头像："
                            + (modelEntry.validationNote == null ? "未知原因"
                            : modelEntry.validationNote);
                    animation = AnimationSpec.builtin(requested, oneShotEventId,
                            oneShotPriority, fallback);
                }
                else
                {
                    Path image = Path.of(modelEntry.previewImage);
                    if (Files.isRegularFile(image))
                    {
                        modelPath = image.toString();
                        fallback = join(fallback, staticPreviewNote(modelEntry));
                        animation = staticBoundary(modelEntry, requested, oneShotEventId,
                                oneShotPriority);
                    }
                    else
                    {
                        fallback = "模型贴图缺失，使用内置像素头像";
                        animation = AnimationSpec.builtin(requested, oneShotEventId,
                                oneShotPriority, fallback);
                    }
                }
            }
            else
            {
                fallback = modelEntry.validationNote == null
                        ? "模型不可加载，使用内置像素头像"
                        : "模型不可加载：" + modelEntry.validationNote;
                animation = AnimationSpec.builtin(requested, oneShotEventId,
                        oneShotPriority, fallback);
            }
        }
        if (animation != null && animation.note() != null && !PetActions.loops(animation.action()))
        {
            fallback = join(fallback, animation.note());
        }
        String badge = pendingAgents > 0 ? Integer.toString(Math.min(pendingAgents, 99)) : "";
        return new RendererVisualState(state, pendingAgents, counts, modelPath, modelLabel,
                fallback, badge, animation, modelGeneration, elevationEventId,
                Math.max(0, elevatedUntil), petAlwaysOnTop,
                RendererVisualState.DEFAULT_SIZE_DIP, 0, 0, elevationGeneration);
    }

    /**
     * Resolves a visual state from legacy session snapshots. Kept only for API compatibility;
     * ordinary session activity is not trusted execution evidence, so it produces no count row.
     *
     * @param sessions session snapshots
     * @param modelEntry bound model
     * @param rendererAvailable renderer availability
     * @param now current time
     * @param trigger reminder trigger
     * @param modelGeneration model generation
     * @param elevationEventId elevation event
     * @param elevatedUntil elevation expiry
     * @param privacyHideProjectNames ignored; no project label is sent
     * @param petAlwaysOnTop continuous always-on-top preference
     * @return visual state
     */
    @Deprecated
    public RendererVisualState resolve(
            List<SessionSnapshot> sessions,
            ModelEntry modelEntry,
            boolean rendererAvailable,
            Instant now,
            RenderTrigger trigger,
            long modelGeneration,
            String elevationEventId,
            long elevatedUntil,
            boolean privacyHideProjectNames,
            boolean petAlwaysOnTop)
    {
        List<AgentSnapshot> agents = new ArrayList<>();
        if (sessions != null)
        {
            for (com.roaderagent.core.domain.AgentKind kind
                    : com.roaderagent.core.domain.AgentKind.values())
            {
                boolean present = sessions.stream()
                        .anyMatch(snapshot -> snapshot.key().agent() == kind);
                if (!present)
                {
                    continue;
                }
                boolean pending = sessions.stream()
                        .filter(snapshot -> snapshot.key().agent() == kind)
                        .anyMatch(SessionSnapshot::hasActivePending);
                boolean running = sessions.stream()
                        .filter(snapshot -> snapshot.key().agent() == kind)
                        .anyMatch(snapshot -> snapshot.activity() == SessionActivity.RUNNING
                                && !snapshot.hasActivePending());
                agents.add(new AgentSnapshot(kind, running ? AgentStatus.EXECUTING
                        : pending ? AgentStatus.PENDING : AgentStatus.UNCONFIRMED,
                        pending, running ? 1 : 0));
            }
        }
        return resolveAgents(agents, modelEntry, rendererAvailable, now, trigger,
                modelGeneration, elevationEventId, elevatedUntil, petAlwaysOnTop);
    }

    /**
     * Resolves a visual state without a reminder trigger.
     *
     * @param sessions session snapshots
     * @param modelEntry bound model
     * @param rendererAvailable renderer availability
     * @param now current time
     * @return visual state
     */
    @Deprecated
    public RendererVisualState resolve(
            List<SessionSnapshot> sessions,
            ModelEntry modelEntry,
            boolean rendererAvailable,
            Instant now)
    {
        return resolve(sessions, modelEntry, rendererAvailable, now, null, 0, null, 0,
                false, false);
    }

    /**
     * Resolves a visual state without the privacy mask.
     *
     * @param sessions session snapshots
     * @param modelEntry bound model
     * @param rendererAvailable renderer availability
     * @param now current time
     * @param trigger reminder trigger
     * @param modelGeneration model generation
     * @param elevationEventId elevation event
     * @param elevatedUntil elevation expiry
     * @return visual state
     */
    @Deprecated
    public RendererVisualState resolve(
            List<SessionSnapshot> sessions,
            ModelEntry modelEntry,
            boolean rendererAvailable,
            Instant now,
            RenderTrigger trigger,
            long modelGeneration,
            String elevationEventId,
            long elevatedUntil)
    {
        return resolve(sessions, modelEntry, rendererAvailable, now, trigger, modelGeneration,
                elevationEventId, elevatedUntil, false, false);
    }

    private AnimationSpec staticBoundary(ModelEntry entry, String requested, String eventId,
            int priority)
    {
        String note = entry.animationNote == null
                ? "仅静态预览；动画不可用" : entry.animationNote;
        if (!note.contains("Spine 3.8"))
        {
            note = note + "；未集成经授权的 Spine 3.8 运行库，静态贴图预览不可播放为动画";
        }
        return new AnimationSpec(false, null, entry.key, 0, entry.skin, requested, eventId,
                priority, note, List.of());
    }

    private String staticPreviewNote(ModelEntry entry)
    {
        if (ModelEntry.FORMAT_ARKPETS.equals(entry.effectiveFormat()))
        {
            return "静态贴图预览（" + Math.max(1, entry.textureFiles.size()) + " 页）";
        }
        return "静态预览；" + (entry.animationNote == null ? "动画不可用" : entry.animationNote);
    }

    private String join(String first, String second)
    {
        if (first == null || first.isBlank())
        {
            return second;
        }
        if (second == null || second.isBlank())
        {
            return first;
        }
        return first + "；" + second;
    }

    /**
     * Returns a static preview descriptor for the panel. Kept for API compatibility with the
     * v1.3 preview path.
     *
     * @param entry model entry
     * @return preview or null
     */
    public ModelPreview previewOf(ModelEntry entry)
    {
        if (entry == null || entry.previewImage == null)
        {
            return null;
        }
        return new ModelPreview(entry.previewImage, Math.max(1, entry.textureFiles.size()),
                entry.isAnimationCapable(),
                entry.isAnimationCapable() ? entry.animationNote : "静态贴图预览");
    }
}
