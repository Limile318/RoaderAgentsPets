package com.roaderagent.core.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * One imported or bundled model skin. A character can have several skins; each skin is a
 * separate entry so one broken skin does not hide the others.
 */
public final class ModelEntry
{
    public static final String FORMAT_ARKPETS = "arkpets";
    public static final String FORMAT_FRAME_PNG = "frame-png";
    public static final String FORMAT_ATLAS_PNG = "atlas-png";
    public static final String FORMAT_BUILTIN = "builtin";

    public static final String CAPABILITY_ANIMATION = "animation";
    public static final String CAPABILITY_STATIC_PREVIEW = "static-preview";
    public static final String CAPABILITY_NONE = "none";

    public String key;
    public String displayName;
    public String group;
    public String skin;
    public String directory;
    public List<String> atlasFiles = new ArrayList<>();
    public String skeletonFile;
    public List<String> textureFiles = new ArrayList<>();
    public List<String> frameFiles = new ArrayList<>();
    public boolean loadable;
    public String validationNote;
    public String animationNote;
    public String source;
    public String licenseNote;
    public String previewImage;
    /** First verified frame region used for static previews and degraded playback. */
    public FrameRef previewFrame;
    public boolean implicit;
    public Instant importedAt;
    /** Package format. Legacy entries without the field are read as ArkPets static entries. */
    public String format;
    /** Playback capability: animation, static-preview or none. */
    public String capability;
    /** Verified frame actions for animation-capable entries, null for static entries. */
    public FrameModelManifest animation;
    /** SHA-256 over the normalized played frames and timing, null when not computed. */
    public String frameFingerprint;

    public ModelEntry()
    {
    }

    /**
     * Returns a copy for safe passing between modules.
     *
     * @return independent copy
     */
    public ModelEntry copy()
    {
        ModelEntry copy = new ModelEntry();
        copy.key = key;
        copy.displayName = displayName;
        copy.group = group;
        copy.skin = skin;
        copy.directory = directory;
        copy.atlasFiles = new ArrayList<>(atlasFiles);
        copy.skeletonFile = skeletonFile;
        copy.textureFiles = new ArrayList<>(textureFiles);
        copy.frameFiles = new ArrayList<>(frameFiles);
        copy.loadable = loadable;
        copy.validationNote = validationNote;
        copy.animationNote = animationNote;
        copy.source = source;
        copy.licenseNote = licenseNote;
        copy.previewImage = previewImage;
        copy.previewFrame = previewFrame;
        copy.implicit = implicit;
        copy.importedAt = importedAt;
        copy.format = format;
        copy.capability = capability;
        copy.animation = animation == null ? null : animation.copy();
        copy.frameFingerprint = frameFingerprint;
        return copy;
    }

    /**
     * Returns the effective format label, treating legacy entries as ArkPets static entries.
     *
     * @return format
     */
    public String effectiveFormat()
    {
        return format == null || format.isBlank() ? FORMAT_ARKPETS : format;
    }

    /**
     * Returns the effective capability, deriving it for legacy entries that never stored one.
     *
     * @return animation, static-preview or none
     */
    public String effectiveCapability()
    {
        if (capability != null && !capability.isBlank())
        {
            return capability;
        }
        if (animation != null && animation.isAnimationCapable())
        {
            return CAPABILITY_ANIMATION;
        }
        return loadable ? CAPABILITY_STATIC_PREVIEW : CAPABILITY_NONE;
    }

    /**
     * Indicates whether the renderer can play this entry as a frame animation.
     *
     * @return true when a verified idle action exists and the entry claims animation
     */
    public boolean isAnimationCapable()
    {
        return CAPABILITY_ANIMATION.equals(effectiveCapability())
                && animation != null && animation.isAnimationCapable();
    }

    /**
     * Indicates whether only a static atlas/frame preview is available.
     *
     * @return true for loadable static entries
     */
    public boolean isStaticPreview()
    {
        return CAPABILITY_STATIC_PREVIEW.equals(effectiveCapability()) && loadable;
    }

    /**
     * Returns the label shown in the model list.
     *
     * @return group / name / skin
     */
    public String displayLabel()
    {
        StringBuilder builder = new StringBuilder();
        if (group != null && !group.isBlank())
        {
            builder.append(group).append(" / ");
        }
        builder.append(displayName == null ? "未命名模型" : displayName);
        if (skin != null && !skin.isBlank())
        {
            builder.append(" · ").append(skin);
        }
        return builder.toString();
    }
}
