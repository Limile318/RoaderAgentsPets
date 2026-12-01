package com.roaderagent.core.model;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Content identity for frame animations. The digest is computed over the played frames in
 * playback order: frame count, each frame size, decoded RGBA pixels with the RGB of fully
 * transparent pixels normalized to zero, per-frame duration (or fps-derived timing), loop mode
 * and the action definition. File names, PNG metadata, atlas grid and unused grid cells never
 * participate, so a re-encoded or differently packed but visually identical animation compares
 * equal.
 */
public final class FrameFingerprint
{
    private FrameFingerprint()
    {
    }

    /**
     * Computes the normalized fingerprint of an animation-capable entry.
     *
     * @param entry model entry
     * @return lowercase hex SHA-256 or empty when the entry has no playable idle action
     */
    public static Optional<String> compute(ModelEntry entry)
    {
        if (entry == null || entry.animation == null)
        {
            return Optional.empty();
        }
        Optional<FrameAction> idle = entry.animation.idle();
        if (idle.isEmpty() || !idle.get().isAvailable())
        {
            return Optional.empty();
        }
        FrameAction action = idle.get();
        List<FrameRef> frames = action.frames();
        List<Integer> durations = action.frameDurationsMs();
        try
        {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            updateInt(digest, frames.size());
            updateString(digest, action.name());
            updateInt(digest, action.fps());
            updateInt(digest, action.loop() ? 1 : 0);
            updateInt(digest, action.anchorX());
            updateInt(digest, action.anchorY());
            Map<String, BufferedImage> cache = new HashMap<>();
            for (int index = 0; index < frames.size(); index++)
            {
                FrameRef frame = frames.get(index);
                BufferedImage image = cache.computeIfAbsent(frame.file(), FrameFingerprint::decode);
                if (image == null)
                {
                    return Optional.empty();
                }
                updateInt(digest, frame.width());
                updateInt(digest, frame.height());
                updatePixels(digest, image, frame);
                int duration = 0;
                if (durations.size() == frames.size())
                {
                    duration = durations.get(index);
                }
                else if (action.fps() > 0)
                {
                    duration = Math.max(1, Math.round(1000f / action.fps()));
                }
                updateInt(digest, duration);
            }
            byte[] hash = digest.digest();
            StringBuilder builder = new StringBuilder(hash.length * 2);
            for (byte value : hash)
            {
                builder.append(String.format(Locale.ROOT, "%02x", value));
            }
            return Optional.of(builder.toString());
        }
        catch (Exception exception)
        {
            return Optional.empty();
        }
    }

    /**
     * Computes and stores the fingerprint on a copied entry.
     *
     * @param entry entry to stamp
     * @return same entry after the field was set when computable
     */
    public static ModelEntry stamp(ModelEntry entry)
    {
        compute(entry).ifPresent(value -> entry.frameFingerprint = value);
        return entry;
    }

    private static BufferedImage decode(String file)
    {
        try
        {
            return ImageIO.read(new File(file));
        }
        catch (Exception exception)
        {
            return null;
        }
    }

    private static void updatePixels(MessageDigest digest, BufferedImage image, FrameRef frame)
    {
        for (int row = 0; row < frame.height(); row++)
        {
            for (int column = 0; column < frame.width(); column++)
            {
                int argb = image.getRGB(frame.x() + column, frame.y() + row);
                if ((argb >>> 24) == 0)
                {
                    argb = 0;
                }
                updateInt(digest, argb);
            }
        }
    }

    private static void updateInt(MessageDigest digest, int value)
    {
        digest.update(ByteBuffer.allocate(4).putInt(value).array());
    }

    private static void updateString(MessageDigest digest, String value)
    {
        byte[] bytes = value == null ? new byte[0] : value.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        updateInt(digest, bytes.length);
        digest.update(bytes);
    }
}
