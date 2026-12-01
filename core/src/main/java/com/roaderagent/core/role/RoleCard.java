package com.roaderagent.core.role;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A local role card. It only supplies wording; event facts are supplied separately and are
 * never derived from this object.
 */
public final class RoleCard
{
    public String id;
    public String name;
    public String address;
    public String tone;
    public List<String> commonPhrases = new ArrayList<>();
    public List<String> bannedPhrases = new ArrayList<>();
    public Map<String, List<String>> examples = new LinkedHashMap<>();
    public String sourceFormat;
    public Instant importedAt;

    public RoleCard()
    {
    }

    /**
     * Returns the neutral fallback card used when no valid card is available.
     *
     * @return neutral card
     */
    public static RoleCard neutral()
    {
        RoleCard card = new RoleCard();
        card.id = "neutral";
        card.name = "路路";
        card.address = "你";
        card.tone = "平静、简短、只陈述来源可见的事实";
        card.commonPhrases.add("有个状态更新，先看看来源怎么说。");
        card.sourceFormat = "builtin";
        card.importedAt = Instant.EPOCH;
        return card;
    }

    /**
     * Returns a deep copy for persistence and preview.
     *
     * @return independent copy
     */
    public RoleCard copy()
    {
        RoleCard copy = new RoleCard();
        copy.id = id;
        copy.name = name;
        copy.address = address;
        copy.tone = tone;
        copy.commonPhrases = new ArrayList<>(commonPhrases);
        copy.bannedPhrases = new ArrayList<>(bannedPhrases);
        copy.examples = new LinkedHashMap<>();
        examples.forEach((key, value) -> copy.examples.put(key, new ArrayList<>(value)));
        copy.sourceFormat = sourceFormat;
        copy.importedAt = importedAt;
        return copy;
    }

    /**
     * Returns examples for a category.
     *
     * @param category category
     * @return copy of the example list
     */
    public List<String> examplesFor(RoleEventCategory category)
    {
        List<String> direct = examples.get(category.displayName());
        if (direct == null)
        {
            direct = examples.get(category.name());
        }
        return direct == null ? List.of() : List.copyOf(direct);
    }
}
