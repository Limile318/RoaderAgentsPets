package com.roaderagent.core.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Merges bundled, stored and imported animation entries by their normalized played-frame
 * fingerprint. The first entry for a fingerprint wins, so callers place bundled entries first
 * in their fixed manifest order. Every duplicate old key is recorded as an alias so a saved
 * active-model selection can be migrated without guessing. Entries without a computable
 * fingerprint stay independent.
 */
public final class ModelLibraryDeduplicator
{
    /**
     * Merge result.
     *
     * @param entries kept entries
     * @param aliases duplicate key to kept key
     * @param removed number of duplicate entries removed
     */
    public record Result(List<ModelEntry> entries, Map<String, String> aliases, int removed)
    {
        public Result
        {
            entries = entries == null ? List.of() : List.copyOf(entries);
            aliases = aliases == null ? Map.of() : Map.copyOf(aliases);
        }

        /**
         * Returns the canonical key for a saved key.
         *
         * @param key saved key
         * @return kept key, or the same key when it was not merged
         */
        public String canonicalKey(String key)
        {
            return key == null ? null : aliases.getOrDefault(key, key);
        }
    }

    private ModelLibraryDeduplicator()
    {
    }

    /**
     * De-duplicates animation entries by played frames and timing.
     *
     * @param entries ordered entries, bundled entries first
     * @return merge result
     */
    public static Result dedupe(List<ModelEntry> entries)
    {
        List<ModelEntry> kept = new ArrayList<>();
        Map<String, String> aliases = new LinkedHashMap<>();
        Map<String, String> fingerprintToKey = new LinkedHashMap<>();
        Map<String, String> keyToKept = new LinkedHashMap<>();
        int removed = 0;
        if (entries != null)
        {
            for (ModelEntry entry : entries)
            {
                if (entry == null || entry.key == null)
                {
                    continue;
                }
                String existingKey = keyToKept.get(entry.key);
                if (existingKey != null)
                {
                    aliases.put(entry.key, existingKey);
                    removed++;
                    continue;
                }
                keyToKept.put(entry.key, entry.key);
                String fingerprint = entry.frameFingerprint;
                if ((fingerprint == null || fingerprint.isBlank())
                        && entry.isAnimationCapable())
                {
                    fingerprint = FrameFingerprint.compute(entry).orElse(null);
                    entry.frameFingerprint = fingerprint;
                }
                if (fingerprint == null || fingerprint.isBlank())
                {
                    kept.add(entry);
                    continue;
                }
                String keptKey = fingerprintToKey.get(fingerprint);
                if (keptKey == null)
                {
                    fingerprintToKey.put(fingerprint, entry.key);
                    kept.add(entry);
                }
                else
                {
                    aliases.put(entry.key, keptKey);
                    removed++;
                }
            }
        }
        return new Result(kept, aliases, removed);
    }
}
