package com.roaderagent.app;

import com.roaderagent.core.model.BuiltinModelIndex;
import com.roaderagent.core.model.BuiltinModelProvisioner;
import com.roaderagent.core.model.FrameAction;
import com.roaderagent.core.model.FrameModelLibrary;
import com.roaderagent.core.model.FrameModelManifest;
import com.roaderagent.core.model.ModelEntry;
import com.roaderagent.core.model.ModelLibraryDeduplicator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Acceptance coverage for the four bundled dynamic avatars: they load from the renderer-side
 * classpath without a source checkout, validate through the existing atlas importer, and merge
 * by normalized played frames rather than by file name.
 */
class BuiltinDynamicAvatarTest
{
    @TempDir
    Path temporary;

    private List<ModelEntry> provision()
    {
        return BuiltinModelProvisioner.prepare(getClass().getClassLoader(),
                temporary.resolve("models"), new FrameModelLibrary());
    }

    @Test
    void fourBundledAvatarsValidateAndExposePlayableIdle()
    {
        List<ModelEntry> entries = provision();
        assertEquals(4, entries.size());
        for (int index = 0; index < BuiltinModelIndex.entries().size(); index++)
        {
            ModelEntry entry = entries.get(index);
            BuiltinModelIndex.Builtin builtin = BuiltinModelIndex.entries().get(index);
            assertEquals(BuiltinModelIndex.keyOf(builtin), entry.key);
            assertEquals(builtin.displayName(), entry.displayName);
            assertTrue(entry.loadable, entry.validationNote);
            assertTrue(entry.isAnimationCapable(), entry.validationNote);
            assertNotNull(entry.frameFingerprint);
            assertEquals(64, entry.frameFingerprint.length());
            assertNotNull(entry.previewImage);
        }
    }

    @Test
    void differentFileNamesWithSameFramesAndTimingMergeIntoTheBuiltinKey()
    {
        List<ModelEntry> entries = provision();
        ModelEntry builtin = entries.get(0);
        ModelEntry duplicate = builtin.copy();
        duplicate.key = "user/renamed-copy#idle";
        duplicate.directory = temporary.resolve("elsewhere").toString();
        duplicate.displayName = "同名不同文件";
        List<ModelEntry> merged = new ArrayList<>(List.of(builtin, duplicate));

        ModelLibraryDeduplicator.Result result = ModelLibraryDeduplicator.dedupe(merged);
        assertEquals(1, result.entries().size());
        assertEquals(1, result.removed());
        assertEquals(builtin.key, result.aliases().get(duplicate.key));
        assertEquals(builtin.key, result.canonicalKey(duplicate.key));
    }

    @Test
    void sameFramesWithDifferentTimingRemainSeparate()
    {
        List<ModelEntry> entries = provision();
        ModelEntry builtin = entries.get(0);
        ModelEntry retimed = builtin.copy();
        retimed.key = "user/retimed#idle";
        retimed.displayName = builtin.displayName;
        FrameAction idle = retimed.animation.idle().orElseThrow();
        List<Integer> durations = new ArrayList<>(idle.frameDurationsMs());
        durations.set(0, durations.get(0) + 17);
        FrameAction changed = new FrameAction(idle.name(), idle.fps(), idle.loop(),
                idle.anchorX(), idle.anchorY(), idle.frames(), durations, null);
        retimed.animation = new FrameModelManifest(retimed.animation.schemaVersion(),
                retimed.animation.name(), retimed.animation.group(), retimed.animation.skinId(),
                retimed.animation.skinName(), retimed.animation.manifestPath(),
                List.of(changed), retimed.animation.diagnostics());
        retimed.frameFingerprint = null;
        com.roaderagent.core.model.FrameFingerprint.stamp(retimed);

        ModelLibraryDeduplicator.Result result = ModelLibraryDeduplicator.dedupe(
                List.of(builtin, retimed));
        assertEquals(2, result.entries().size());
        assertEquals(0, result.removed());
    }

    @Test
    void duplicateImportOfTheSameBundledResourceDoesNotGrowTheList()
    {
        List<ModelEntry> first = provision();
        List<ModelEntry> second = provision();
        List<ModelEntry> combined = new ArrayList<>(first);
        combined.addAll(second);
        ModelLibraryDeduplicator.Result result = ModelLibraryDeduplicator.dedupe(combined);
        assertEquals(4, result.entries().size());
        assertEquals(4, result.removed());
        for (ModelEntry entry : result.entries())
        {
            assertTrue(entry.key.startsWith("builtin/"), entry.key);
        }
    }
}
