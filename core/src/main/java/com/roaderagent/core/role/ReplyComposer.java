package com.roaderagent.core.role;

import java.util.List;
import java.util.Map;

/**
 * Selects the one final display wording. Model output, user presets and local role lines pass
 * through exactly the same {@link ReplyLinePolicy} entry. The selection only supplies wording;
 * facts, badges and counts always come from the committed event.
 */
public final class ReplyComposer
{
    /**
     * Where the displayed wording came from.
     */
    public enum Source
    {
        MODEL,
        PRESET,
        ROLE_CARD,
        BUILTIN,
        ELLIPSIS
    }

    /**
     * Accepted wording with already wrapped logical lines.
     *
     * @param source wording source
     * @param lines wrapped logical lines
     */
    public record Selection(Source source, List<String> lines)
    {
        public Selection
        {
            lines = lines == null ? List.of() : List.copyOf(lines);
        }

        /**
         * Returns the display text joined with explicit line breaks. Bubble labels consume the
         * individual lines directly so JavaFX never re-wraps them.
         *
         * @return text with logical line breaks
         */
        public String text()
        {
            return String.join("\n", lines);
        }
    }

    /**
     * Result of trying a model candidate: either a selection or a fixed rejection reason.
     *
     * @param selection accepted selection, null when rejected
     * @param reason rejection reason
     */
    public record Attempt(Selection selection, ReplyLinePolicy.Reason reason)
    {
        public boolean accepted()
        {
            return selection != null;
        }
    }

    private static final Map<RoleEventCategory, String> BUILTIN = Map.of(
            RoleEventCategory.PERMISSION, "有请求等待。",
            RoleEventCategory.TURN_END, "本轮结束。",
            RoleEventCategory.PROGRESS, "有新进展。",
            RoleEventCategory.FAILURE, "出现错误。");

    private static final Selection ELLIPSIS = new Selection(Source.ELLIPSIS, List.of("…"));

    private ReplyComposer()
    {
    }

    /**
     * Validates one complete model candidate.
     *
     * @param text full model text
     * @param category event category
     * @param card active role card
     * @param rules editable rules
     * @param limits output limits
     * @return attempt
     */
    public static Attempt tryModel(String text, RoleEventCategory category, RoleCard card,
            ReplyFilterRules rules, ReplyLimits limits)
    {
        ReplyLinePolicy.Result result = ReplyLinePolicy.evaluate(text, category, card, rules, limits);
        if (result.accepted())
        {
            return new Attempt(new Selection(Source.MODEL, result.lines()), ReplyLinePolicy.Reason.NONE);
        }
        return new Attempt(null, result.reason());
    }

    /**
     * Selects local wording in the specified order: user preset, validated role-card line,
     * built-in short sentence and finally the standalone ellipsis.
     *
     * @param category event category
     * @param card active role card
     * @param rules editable rules
     * @param limits output limits
     * @param seed stable event key
     * @param agentLabel agent display label
     * @return accepted selection, never null
     */
    public static Selection fallback(RoleEventCategory category, RoleCard card,
            ReplyFilterRules rules, ReplyLimits limits, String seed, String agentLabel)
    {
        ReplyFilterRules effectiveRules = rules == null ? ReplyFilterRules.defaults() : rules;
        RoleLineService roleLineService = new RoleLineService();
        String preset = effectiveRules.presetFor(category);
        if (preset != null)
        {
            String rendered = roleLineService.renderTemplate(preset, card, agentLabel);
            ReplyLinePolicy.Result result = ReplyLinePolicy.evaluate(rendered, category, card,
                    effectiveRules, limits);
            if (result.accepted())
            {
                return new Selection(Source.PRESET, result.lines());
            }
        }
        for (String candidate : roleLineService.candidatesFor(card, category, seed, agentLabel))
        {
            ReplyLinePolicy.Result result = ReplyLinePolicy.evaluate(candidate, category, card,
                    effectiveRules, limits);
            if (result.accepted())
            {
                return new Selection(Source.ROLE_CARD, result.lines());
            }
        }
        String builtin = BUILTIN.get(category);
        ReplyLinePolicy.Result builtinResult = ReplyLinePolicy.evaluate(builtin, category, card,
                effectiveRules, limits);
        if (builtinResult.accepted())
        {
            return new Selection(Source.BUILTIN, builtinResult.lines());
        }
        return ELLIPSIS;
    }

    /**
     * Returns the built-in short sentence for a category, for tests and previews.
     *
     * @param category event category
     * @return built-in sentence
     */
    public static String builtinFor(RoleEventCategory category)
    {
        return BUILTIN.get(category);
    }

    /**
     * Returns the mandatory final fallback line.
     *
     * @return ellipsis selection
     */
    public static Selection ellipsis()
    {
        return ELLIPSIS;
    }
}
