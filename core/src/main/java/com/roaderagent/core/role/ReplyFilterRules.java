package com.roaderagent.core.role;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Editable local output rules. Word matching is literal and case-insensitive after
 * {@link java.util.Locale#ROOT} folding. Presets are stored as one possibly multi-line answer
 * per fixed event category. A null value in settings means "use built-in defaults"; an empty
 * list means the user deliberately cleared that group.
 */
public final class ReplyFilterRules
{
    /** Common banned expressions applied to every event category. */
    public List<String> commonBanned = new ArrayList<>();

    /** Event-specific banned expressions keyed by {@link RoleEventCategory#name()}. */
    public Map<String, List<String>> eventBanned = new LinkedHashMap<>();

    /** One local preset per event category keyed by {@link RoleEventCategory#name()}. */
    public Map<String, String> presets = new LinkedHashMap<>();

    /**
     * Returns the built-in rules: directive markers for every event, failure markers only for a
     * normal turn end.
     *
     * @return fresh default rules
     */
    public static ReplyFilterRules defaults()
    {
        ReplyFilterRules rules = new ReplyFilterRules();
        rules.commonBanned.addAll(ReplyWordingPolicy.directiveMarkers());
        rules.eventBanned.put(RoleEventCategory.TURN_END.name(),
                new ArrayList<>(ReplyWordingPolicy.failureMarkers()));
        return rules;
    }

    /**
     * Returns a deep copy so a background request or preview never observes later edits.
     *
     * @return independent copy
     */
    public ReplyFilterRules copy()
    {
        ReplyFilterRules copy = new ReplyFilterRules();
        if (commonBanned != null)
        {
            copy.commonBanned.addAll(commonBanned);
        }
        if (eventBanned != null)
        {
            eventBanned.forEach((key, value) -> copy.eventBanned.put(key,
                    value == null ? new ArrayList<>() : new ArrayList<>(value)));
        }
        if (presets != null)
        {
            presets.forEach((key, value) -> copy.presets.put(key, value));
        }
        return copy;
    }

    /**
     * Trims and de-duplicates words, drops unknown event keys and blank presets. The result is
     * safe to persist and to use for matching.
     *
     * @return normalized copy
     */
    public ReplyFilterRules normalized()
    {
        ReplyFilterRules normalized = new ReplyFilterRules();
        normalized.commonBanned = normalizeWords(commonBanned);
        for (RoleEventCategory category : RoleEventCategory.values())
        {
            List<String> words = eventBanned == null ? null : eventBanned.get(category.name());
            if (words != null)
            {
                normalized.eventBanned.put(category.name(), normalizeWords(words));
            }
            String preset = presets == null ? null : presets.get(category.name());
            if (preset != null && !preset.isBlank())
            {
                normalized.presets.put(category.name(), preset);
            }
        }
        return normalized;
    }

    /**
     * Returns the effective banned words for a category, common words first.
     *
     * @param category event category
     * @return immutable word list
     */
    public List<String> wordsFor(RoleEventCategory category)
    {
        List<String> words = new ArrayList<>(commonBanned == null ? List.of() : commonBanned);
        List<String> specific = eventBanned == null ? null : eventBanned.get(category.name());
        if (specific != null)
        {
            words.addAll(specific);
        }
        return List.copyOf(words);
    }

    /**
     * Returns the configured preset for a category.
     *
     * @param category event category
     * @return preset text or null
     */
    public String presetFor(RoleEventCategory category)
    {
        String preset = presets == null ? null : presets.get(category.name());
        return preset == null || preset.isBlank() ? null : preset;
    }

    private List<String> normalizeWords(List<String> words)
    {
        List<String> result = new ArrayList<>();
        if (words == null)
        {
            return result;
        }
        Set<String> seen = new LinkedHashSet<>();
        for (String word : words)
        {
            if (word == null)
            {
                continue;
            }
            String trimmed = word.strip();
            if (trimmed.isEmpty() || trimmed.contains("\n") || trimmed.contains("\r"))
            {
                continue;
            }
            if (seen.add(ReplyWordingPolicy.fold(trimmed)))
            {
                result.add(trimmed);
            }
        }
        return result;
    }

    @Override
    public boolean equals(Object other)
    {
        if (!(other instanceof ReplyFilterRules rules))
        {
            return false;
        }
        return commonBanned.equals(rules.commonBanned)
                && eventBanned.equals(rules.eventBanned)
                && presets.equals(rules.presets);
    }

    @Override
    public int hashCode()
    {
        return java.util.Objects.hash(commonBanned, eventBanned, presets);
    }
}
