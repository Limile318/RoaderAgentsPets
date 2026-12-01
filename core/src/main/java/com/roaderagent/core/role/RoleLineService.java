package com.roaderagent.core.role;

import com.roaderagent.core.domain.EventKind;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Chooses a role line for a fixed event category. It can only change wording; it never sees
 * or modifies the structured event facts that the bubble displays beside it.
 */
public final class RoleLineService
{
    private static final Map<RoleEventCategory, List<String>> NEUTRAL = new LinkedHashMap<>();

    static
    {
        NEUTRAL.put(RoleEventCategory.PERMISSION, List.of(
                "{address}，这边收到一个请求。",
                "{address}，有一个请求在等待。",
                "{address}，原工具有一个请求还没有结果。"));
        NEUTRAL.put(RoleEventCategory.TURN_END, List.of(
                "{address}，这个会话的一轮结束了。",
                "{address}，刚才那一轮已经结束，结果以来源为准。",
                "{address}，原工具有一轮结束的消息。"));
        NEUTRAL.put(RoleEventCategory.PROGRESS, List.of(
                "{address}，会话有新的进度。",
                "{address}，来源报告了一步新的进展。",
                "{address}，这个会话有新的动态。"));
        NEUTRAL.put(RoleEventCategory.FAILURE, List.of(
                "{address}，来源报告了一个错误。",
                "{address}，这个会话出现了错误信息。",
                "{address}，连接或执行返回了错误。"));
    }

    /**
     * Returns a role line for a kind.
     *
     * @param card active card, may be null
     * @param kind event kind
     * @param seed stable event key used for variant selection
     * @param agentLabel agent display label
     * @param projectLabel legacy project label, never interpolated
     * @return safe single-line wording
     */
    public String lineFor(RoleCard card, EventKind kind, String seed, String agentLabel,
            String projectLabel)
    {
        RoleEventCategory category = RoleEventCategory.fromEventKind(kind);
        RoleCard effective = card == null ? RoleCard.neutral() : card;
        for (String candidate : candidatesFor(effective, category, seed, agentLabel))
        {
            if (!isDisallowed(candidate, effective.bannedPhrases))
            {
                return candidate;
            }
        }
        List<String> neutral = NEUTRAL.get(category);
        for (String template : neutral)
        {
            String rendered = renderTemplate(template, effective, agentLabel);
            if (!isDisallowed(rendered, effective.bannedPhrases))
            {
                return rendered;
            }
        }
        return renderTemplate(neutral.get(0), effective, agentLabel);
    }

    /**
     * Returns ordered, rendered local wording candidates for final validation. Card examples
     * come first, then neutral safety lines. The caller must still apply the editable rules,
     * fact guards and length limits; this method only supplies wording.
     *
     * @param card active card, may be null
     * @param category event category
     * @param seed stable event key used for variant selection
     * @param agentLabel agent display label
     * @return ordered candidates, never empty
     */
    public List<String> candidatesFor(RoleCard card, RoleEventCategory category, String seed,
            String agentLabel)
    {
        RoleCard effective = card == null ? RoleCard.neutral() : card;
        List<String> templates = new ArrayList<>();
        List<String> examples = effective.examplesFor(category);
        if (!examples.isEmpty())
        {
            templates.addAll(examples);
        }
        else
        {
            templates.addAll(effective.commonPhrases);
            templates.addAll(NEUTRAL.get(category));
        }
        if (templates.isEmpty())
        {
            templates.addAll(NEUTRAL.get(category));
        }
        int start = Math.floorMod(Objects.hash(seed, effective.id, category.name()), templates.size());
        List<String> ordered = new ArrayList<>();
        for (int offset = 0; offset < templates.size(); offset++)
        {
            ordered.add(renderTemplate(templates.get((start + offset) % templates.size()),
                    effective, agentLabel));
        }
        List<String> neutral = NEUTRAL.get(category);
        int neutralStart = Math.floorMod(Objects.hash(seed, effective.id), neutral.size());
        for (int offset = 0; offset < neutral.size(); offset++)
        {
            String rendered = renderTemplate(neutral.get((neutralStart + offset) % neutral.size()),
                    effective, agentLabel);
            if (!ordered.contains(rendered))
            {
                ordered.add(rendered);
            }
        }
        return ordered;
    }

    /**
     * Interpolates the three safe role fields and leaves any other placeholder untouched so the
     * final validator can reject it. Line breaks are preserved for multi-line presets.
     *
     * @param template template text
     * @param card active card, may be null
     * @param agentLabel agent display label
     * @return rendered text
     */
    public String renderTemplate(String template, RoleCard card, String agentLabel)
    {
        RoleCard effective = card == null ? RoleCard.neutral() : card;
        String safeTemplate = template == null ? "" : template;
        String address = effective.address == null || effective.address.isBlank()
                ? "你" : effective.address;
        String name = effective.name == null || effective.name.isBlank() ? "桌宠" : effective.name;
        String agent = agentLabel == null || agentLabel.isBlank() ? "Agent" : agentLabel;
        String rendered = safeTemplate
                .replace("{address}", address)
                .replace("{name}", name)
                .replace("{agent}", agent);
        rendered = rendered.replace("\r\n", "\n").replace('\r', '\n').strip();
        if (rendered.isEmpty())
        {
            return "有一条新的来源事件。";
        }
        return rendered;
    }

    private boolean isBanned(String line, List<String> bannedPhrases)
    {
        if (bannedPhrases == null)
        {
            return false;
        }
        String folded = ReplyWordingPolicy.fold(line);
        return bannedPhrases.stream()
                .filter(phrase -> phrase != null && !phrase.isBlank())
                .map(phrase -> phrase.toLowerCase(Locale.ROOT))
                .anyMatch(folded::contains);
    }

    private boolean isDisallowed(String line, List<String> bannedPhrases)
    {
        return isBanned(line, bannedPhrases) || ReplyWordingPolicy.containsDirective(line);
    }
}
