package com.roaderagent.renderer;

import com.fasterxml.jackson.databind.JsonNode;
import com.roaderagent.core.model.FrameAction;
import com.roaderagent.core.model.FrameRef;
import com.roaderagent.core.render.AnimationSpec;
import com.roaderagent.core.render.PetActions;
import com.roaderagent.core.util.Json;
import javafx.animation.AnimationTimer;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * JavaFX transparent frame player used by the release build.
 *
 * <p>The runtime receives only verified {@link AnimationSpec}s. It uses monotonic elapsed time
 * and the verified millisecond list so a late pulse jumps to the current phase instead of
 * accumulating delay. One decoded image is shared per atlas, and one {@link FrameTimeline}
 * drives the whole action.</p>
 */
final class AnimationRuntime
{
    private static final long MAX_CACHE_BYTES = 64L * 1024L * 1024L;
    private static final long MAX_BUILTIN_MANIFEST_BYTES = 2L * 1024L * 1024L;

    /**
     * Callback used by the canvas when a one-shot action completes.
     */
    interface Listener
    {
        void onOneShotFinished(String action);

        void onFrameRendered(PlayFrame frame);
    }

    private final ImageView view;
    private final Listener listener;
    private final Map<String, CachedImage> imageCache = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<String, BuiltinAction> builtinActions = new HashMap<>();
    private final java.util.Set<String> playedOneShots = new java.util.LinkedHashSet<>();
    private final AnimationTimer timer;

    private List<PlayFrame> frames = List.of();
    private FrameTimeline timeline = new FrameTimeline(List.of(), 1, 0);
    private int frameIndex;
    private long loopStartedNanos;
    private boolean paused;
    private String currentAction = PetActions.IDLE;
    private String baseAction = PetActions.IDLE;
    private String oneShotEventId;
    private int oneShotPriority;
    private boolean oneShot;
    private String signature = "";
    private String note = "";
    private String modelKey = "";
    private long generation;
    private boolean builtin;
    private long cacheBytes;

    AnimationRuntime(ImageView view, Listener listener)
    {
        this.view = view;
        this.listener = listener;
        this.timer = new AnimationTimer()
        {
            @Override
            public void handle(long now)
            {
                tick(now);
            }
        };
        this.timer.start();
    }

    /**
     * Plays a verified animation request. Repeated snapshots with the same resource and action do
     * not restart playback, so heartbeats, badges and reminder refreshes keep the current phase.
     *
     * @param spec animation request
     * @return true when a frame is available
     */
    boolean play(AnimationSpec spec)
    {
        if (spec == null || !spec.runtimeAvailable())
        {
            return false;
        }
        boolean isBuiltin = AnimationSpec.RUNTIME_BUILTIN.equals(spec.runtime());
        if (!isBuiltin && !AnimationSpec.RUNTIME_JAVAFX.equals(spec.runtime()))
        {
            return false;
        }
        if (spec.isOneShot() && playedOneShots.contains(spec.oneShotEventId()))
        {
            if (frames.isEmpty() || !PetActions.loops(currentAction))
            {
                playBaseNow();
            }
            return true;
        }
        if (!spec.modelKey().equals(modelKey) || generation != spec.generation())
        {
            clearCache();
        }
        modelKey = spec.modelKey();
        generation = spec.generation();
        builtin = isBuiltin;

        Resolution resolution = isBuiltin
                ? resolveBuiltin(spec.action())
                : resolveFrames(spec.actions(), spec.action());
        if (resolution.frames.isEmpty())
        {
            note = spec.note() == null || spec.note().isBlank()
                    ? "动作 " + spec.action() + " 没有可用帧，已回退 idle" : spec.note();
            resolution = isBuiltin ? resolveBuiltin(PetActions.IDLE)
                    : resolveFrames(spec.actions(), PetActions.IDLE);
        }
        else
        {
            note = spec.note() == null ? "" : spec.note();
        }
        if (resolution.frames.isEmpty())
        {
            frames = List.of();
            timeline = new FrameTimeline(List.of(), 1, 0);
            view.setVisible(false);
            return false;
        }

        String resolvedAction = resolution.action;
        String nextSignature = spec.runtime() + "|" + spec.modelKey() + "|"
                + spec.generation() + "|" + resolvedAction + "|"
                + (spec.oneShotEventId() == null ? "" : spec.oneShotEventId());
        boolean nextOneShot = !PetActions.loops(resolvedAction) && spec.isOneShot();
        // A lower-priority reminder must not interrupt a higher-priority one that is still
        // playing. The lower event is already in the record and badge.
        if (nextOneShot && oneShot && !frames.isEmpty() && !isAtEnd()
                && spec.oneShotPriority() < oneShotPriority)
        {
            return true;
        }
        if (nextSignature.equals(signature) && !frames.isEmpty())
        {
            currentAction = resolvedAction;
            return true;
        }

        baseAction = PetActions.loops(resolvedAction)
                ? resolvedAction : (frames.isEmpty() ? PetActions.IDLE : baseAction);
        frames = resolution.frames;
        timeline = new FrameTimeline(resolution.durations, resolution.fps, frames.size());
        frameIndex = 0;
        loopStartedNanos = System.nanoTime();
        currentAction = resolvedAction;
        oneShot = nextOneShot;
        oneShotEventId = oneShot ? spec.oneShotEventId() : null;
        oneShotPriority = spec.oneShotPriority();
        signature = nextSignature;
        renderFrame();
        return true;
    }

    /**
     * Updates the normal looping action used after a one-shot finishes.
     *
     * @param action idle or work
     */
    void setBaseAction(String action)
    {
        if (PetActions.loops(action))
        {
            baseAction = action;
        }
    }

    /**
     * Pauses playback without releasing decoded frames.
     *
     * @param value true to pause
     */
    void setPaused(boolean value)
    {
        if (paused == value)
        {
            return;
        }
        paused = value;
        if (!paused)
        {
            frameIndex = 0;
            loopStartedNanos = System.nanoTime();
            renderFrame();
        }
    }

    /**
     * Restarts the current looping action from frame zero.
     */
    void restartFromFirstFrame()
    {
        if (frames.isEmpty())
        {
            return;
        }
        oneShot = false;
        oneShotEventId = null;
        oneShotPriority = 0;
        frameIndex = 0;
        loopStartedNanos = System.nanoTime();
        renderFrame();
    }

    private boolean isAtEnd()
    {
        return oneShot && timeline.frameAt(elapsedMs()) >= timeline.frameCount() - 1;
    }

    private long elapsedMs()
    {
        return loopStartedNanos == 0 ? 0 : Math.max(0,
                (System.nanoTime() - loopStartedNanos) / 1_000_000L);
    }

    private void tick(long now)
    {
        if (paused || frames.isEmpty() || timeline.frameCount() == 0)
        {
            return;
        }
        if (loopStartedNanos == 0)
        {
            loopStartedNanos = now;
            return;
        }
        long elapsedMillis = Math.max(0, (now - loopStartedNanos) / 1_000_000L);
        if (oneShot)
        {
            if (elapsedMillis >= timeline.totalMs())
            {
                frameIndex = timeline.frameCount() - 1;
                renderFrame();
                String finished = currentAction;
                rememberOneShot(oneShotEventId);
                oneShot = false;
                oneShotEventId = null;
                oneShotPriority = 0;
                if (listener != null)
                {
                    listener.onOneShotFinished(finished);
                }
                playBaseNow();
                return;
            }
            int target = timeline.frameAt(elapsedMillis);
            if (target != frameIndex)
            {
                frameIndex = target;
                renderFrame();
            }
            return;
        }
        int target = timeline.frameAt(elapsedMillis);
        if (target != frameIndex)
        {
            frameIndex = target;
            renderFrame();
        }
    }

    private void playBaseNow()
    {
        String target = baseAction;
        Resolution resolved = builtin ? resolveBuiltin(target)
                : resolveFramesFromCurrent(target);
        if (resolved.frames.isEmpty())
        {
            return;
        }
        frames = resolved.frames;
        timeline = new FrameTimeline(resolved.durations, resolved.fps, frames.size());
        frameIndex = 0;
        loopStartedNanos = System.nanoTime();
        currentAction = target;
        oneShot = false;
        oneShotEventId = null;
        oneShotPriority = 0;
        signature = (builtin ? AnimationSpec.RUNTIME_BUILTIN : AnimationSpec.RUNTIME_JAVAFX)
                + "|" + modelKey + "|" + generation + "|" + target + "|";
        renderFrame();
    }

    private Resolution resolveFramesFromCurrent(String action)
    {
        List<FrameAction> actions = new ArrayList<>();
        for (PlayFrame frame : frames)
        {
            // Keep the already verified action list in the same order as the last spec.
            if (frame.action != null)
            {
                actions.add(frame.action);
            }
        }
        return resolveFrames(actions, action);
    }

    private Resolution resolveFrames(List<FrameAction> actions, String action)
    {
        Optional<FrameAction> selected = FrameAction.find(actions, action);
        if (selected.isEmpty() || !selected.get().isAvailable())
        {
            selected = FrameAction.find(actions, PetActions.IDLE)
                    .filter(FrameAction::isAvailable);
        }
        if (selected.isEmpty())
        {
            return new Resolution(List.of(), List.of(), 1, action);
        }
        FrameAction chosen = selected.get();
        List<PlayFrame> result = new ArrayList<>();
        for (FrameRef ref : chosen.frames())
        {
            Image image = imageForFile(ref.file());
            if (image == null)
            {
                return new Resolution(List.of(), List.of(), chosen.fps(), chosen.name());
            }
            result.add(new PlayFrame(image, ref.x(), ref.y(), ref.width(), ref.height(),
                    chosen.anchorX(), chosen.anchorY(), chosen.fps(), chosen));
        }
        return new Resolution(result, chosen.verifiedDurations(), chosen.fps(), chosen.name());
    }

    private Resolution resolveBuiltin(String action)
    {
        loadBuiltin();
        BuiltinAction chosen = builtinActions.get(action == null ? "" : action);
        if (chosen == null)
        {
            chosen = builtinActions.get(PetActions.IDLE);
        }
        if (chosen == null)
        {
            return new Resolution(List.of(), List.of(), 1, action);
        }
        List<PlayFrame> result = new ArrayList<>();
        for (FrameRef ref : chosen.frames)
        {
            Image image = imageForBuiltin(ref.file());
            if (image == null)
            {
                return new Resolution(List.of(), List.of(), chosen.fps, chosen.name);
            }
            result.add(new PlayFrame(image, ref.x(), ref.y(), ref.width(), ref.height(),
                    chosen.anchorX, chosen.anchorY, chosen.fps, null));
        }
        return new Resolution(result, chosen.durations, chosen.fps, chosen.name);
    }

    private void loadBuiltin()
    {
        if (!builtinActions.isEmpty())
        {
            return;
        }
        if (loadBuiltinAtlas())
        {
            return;
        }
        loadLegacyBuiltin();
    }

    private boolean loadBuiltinAtlas()
    {
        try (InputStream input = AnimationRuntime.class.getResourceAsStream(
                "/builtin/avatar.json"))
        {
            if (input == null)
            {
                return false;
            }
            byte[] bytes = input.readNBytes((int) MAX_BUILTIN_MANIFEST_BYTES + 1);
            if (bytes.length > MAX_BUILTIN_MANIFEST_BYTES)
            {
                note = "内置头像清单超过大小限制";
                return false;
            }
            JsonNode root = Json.mapper().readTree(new String(bytes, StandardCharsets.UTF_8));
            String atlasName = root.path("atlas").asText("");
            int frameWidth = root.path("frameWidth").asInt(0);
            int frameHeight = root.path("frameHeight").asInt(0);
            int columns = root.path("columns").asInt(0);
            int frameCount = root.path("frameCount").asInt(0);
            if (atlasName.isBlank() || frameWidth <= 0 || frameHeight <= 0 || columns <= 0
                    || frameCount <= 0)
            {
                note = "内置头像清单字段不完整";
                return false;
            }
            List<FrameRef> frames = new ArrayList<>();
            for (int index = 0; index < frameCount; index++)
            {
                frames.add(new FrameRef(atlasName, (index % columns) * frameWidth,
                        (index / columns) * frameHeight, frameWidth, frameHeight));
            }
            List<Integer> durations = new ArrayList<>();
            for (JsonNode duration : root.path("frameDurationsMs"))
            {
                durations.add(duration.asInt(0));
            }
            int fps = root.path("fps").asInt(8);
            builtinActions.put(PetActions.IDLE, new BuiltinAction(PetActions.IDLE, fps,
                    frameWidth / 2, frameHeight / 2, frames, durations));
            return true;
        }
        catch (Exception exception)
        {
            note = "内置头像清单解析失败：" + exception.getClass().getSimpleName();
            return false;
        }
    }

    private void loadLegacyBuiltin()
    {
        try (InputStream input = AnimationRuntime.class.getResourceAsStream(
                "/builtin/roader-model.json"))
        {
            if (input == null)
            {
                note = "内置角色清单缺失";
                return;
            }
            byte[] bytes = input.readNBytes((int) MAX_BUILTIN_MANIFEST_BYTES + 1);
            if (bytes.length > MAX_BUILTIN_MANIFEST_BYTES)
            {
                note = "内置角色清单超过大小限制";
                return;
            }
            JsonNode root = Json.mapper().readTree(new String(bytes, StandardCharsets.UTF_8));
            JsonNode skins = root.get("skins");
            if (skins == null || !skins.isArray() || skins.isEmpty())
            {
                note = "内置角色清单没有皮肤";
                return;
            }
            JsonNode actions = skins.get(0).get("actions");
            if (actions == null || !actions.isObject())
            {
                note = "内置角色清单没有动作";
                return;
            }
            var iterator = actions.fields();
            while (iterator.hasNext())
            {
                var entry = iterator.next();
                JsonNode node = entry.getValue();
                int fps = Math.max(1, Math.min(30, node.path("fps").asInt(6)));
                int anchorX = node.path("anchor").path("x").asInt(128);
                int anchorY = node.path("anchor").path("y").asInt(300);
                List<FrameRef> frames = new ArrayList<>();
                for (JsonNode frame : node.path("frames"))
                {
                    String file = frame.path("file").asText("");
                    if (file.isBlank())
                    {
                        continue;
                    }
                    frames.add(new FrameRef(file, 0, 0, 256, 320));
                }
                if (!frames.isEmpty())
                {
                    builtinActions.put(entry.getKey(), new BuiltinAction(entry.getKey(), fps,
                            anchorX, anchorY, frames, List.of()));
                }
            }
        }
        catch (Exception exception)
        {
            note = "内置角色清单解析失败：" + exception.getClass().getSimpleName();
        }
    }

    private Image imageForFile(String file)
    {
        String key = "file:" + file;
        CachedImage cached = imageCache.get(key);
        if (cached != null)
        {
            return cached.image;
        }
        try
        {
            Path path = Path.of(file);
            if (!Files.isRegularFile(path))
            {
                return null;
            }
            Image image = new Image(path.toUri().toString(), false);
            if (image.isError())
            {
                return null;
            }
            cache(key, image);
            return image;
        }
        catch (Exception exception)
        {
            return null;
        }
    }

    private Image imageForBuiltin(String file)
    {
        String key = "builtin:" + file;
        CachedImage cached = imageCache.get(key);
        if (cached != null)
        {
            return cached.image;
        }
        try (InputStream input = AnimationRuntime.class.getResourceAsStream("/builtin/" + file))
        {
            if (input == null)
            {
                return null;
            }
            Image image = new Image(input);
            if (image.isError())
            {
                return null;
            }
            cache(key, image);
            return image;
        }
        catch (Exception exception)
        {
            return null;
        }
    }

    private void cache(String key, Image image)
    {
        long bytes = (long) Math.max(1.0, image.getWidth()) * (long) Math.max(1.0, image.getHeight()) * 4L;
        imageCache.put(key, new CachedImage(image, bytes));
        cacheBytes += bytes;
        while (cacheBytes > MAX_CACHE_BYTES && imageCache.size() > 1)
        {
            var iterator = imageCache.entrySet().iterator();
            if (!iterator.hasNext())
            {
                break;
            }
            var eldest = iterator.next();
            cacheBytes -= eldest.getValue().bytes;
            iterator.remove();
        }
    }

    private void clearCache()
    {
        imageCache.clear();
        cacheBytes = 0;
    }

    private void renderFrame()
    {
        if (frames.isEmpty())
        {
            return;
        }
        PlayFrame frame = frames.get(Math.min(frameIndex, frames.size() - 1));
        view.setImage(frame.image);
        view.setViewport(new javafx.geometry.Rectangle2D(
                frame.x, frame.y, frame.width, frame.height));
        view.setVisible(true);
        if (listener != null)
        {
            listener.onFrameRendered(frame);
        }
    }

    /**
     * Indicates whether a one-shot action is still playing.
     *
     * @return true when the current action is one-shot and not finished
     */
    boolean isOneShotPlaying()
    {
        return oneShot && !frames.isEmpty();
    }

    /**
     * Returns the priority of the currently playing one-shot.
     *
     * @return priority, 0 for a looping action
     */
    int currentOneShotPriority()
    {
        return oneShot ? oneShotPriority : 0;
    }

    /**
     * Returns the currently drawn frame, used for alpha hit testing.
     *
     * @return frame or null when nothing is drawn
     */
    PlayFrame currentFrame()
    {
        return frames.isEmpty() ? null
                : frames.get(Math.min(frameIndex, frames.size() - 1));
    }

    /**
     * Returns the last degradation note.
     *
     * @return note, never null
     */
    String note()
    {
        return note == null ? "" : note;
    }

    /**
     * Returns the current zero-based frame index.
     *
     * @return frame index
     */
    int frameIndex()
    {
        return frameIndex;
    }

    /**
     * Returns the number of frames in the current action.
     *
     * @return frame count
     */
    int frameCount()
    {
        return frames.size();
    }

    /**
     * Returns the total current loop duration.
     *
     * @return milliseconds
     */
    long totalDurationMs()
    {
        return timeline.totalMs();
    }

    /**
     * Plays a local click feedback once, then returns to the current normal action.
     */
    void playClick()
    {
        if (frames.isEmpty())
        {
            return;
        }
        String target = PetActions.CLICK;
        Resolution resolved = builtin ? resolveBuiltin(target)
                : resolveFramesFromCurrent(target);
        if (resolved.frames.isEmpty())
        {
            return;
        }
        frames = resolved.frames;
        timeline = new FrameTimeline(resolved.durations, resolved.fps, frames.size());
        frameIndex = 0;
        loopStartedNanos = System.nanoTime();
        currentAction = target;
        oneShot = true;
        oneShotEventId = "local-click-" + System.nanoTime();
        oneShotPriority = PetActions.priority(PetActions.CLICK);
        renderFrame();
    }

    private void rememberOneShot(String eventId)
    {
        if (eventId == null || eventId.isBlank())
        {
            return;
        }
        playedOneShots.add(eventId);
        while (playedOneShots.size() > 200)
        {
            var iterator = playedOneShots.iterator();
            if (iterator.hasNext())
            {
                iterator.next();
                iterator.remove();
            }
        }
    }

    /**
     * Releases images and the timer.
     */
    void dispose()
    {
        timer.stop();
        clearCache();
        frames = List.of();
        timeline = new FrameTimeline(List.of(), 1, 0);
        view.setImage(null);
    }

    record PlayFrame(Image image, int x, int y, int width, int height,
            int anchorX, int anchorY, int fps, FrameAction action)
    {
    }

    private record Resolution(List<PlayFrame> frames, List<Integer> durations, int fps,
            String action)
    {
    }

    private record CachedImage(Image image, long bytes)
    {
    }

    private record BuiltinAction(String name, int fps, int anchorX, int anchorY,
            List<FrameRef> frames, List<Integer> durations)
    {
    }
}
