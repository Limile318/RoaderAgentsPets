package com.roaderagent.core.role;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Parses and renders the v3.4 filter Markdown document. The parser is strict: the three section
 * headings must each appear exactly once, only the four fixed event keys are accepted, duplicate
 * keys, unknown headings, orphan continuation lines and content outside the structure are
 * rejected with a line number. Nothing is rendered as HTML or executed.
 */
public final class ReplyMarkdown
{
    public static final int MAX_IMPORT_CHARS = 20000;

    private static final String COMMON_TITLE = "通用禁用表达";
    private static final String EVENT_TITLE = "按事件禁用表达";
    private static final String PRESET_TITLE = "预设回答";

    private enum Section
    {
        NONE,
        COMMON,
        EVENT_BANNED,
        PRESETS
    }

    /**
     * Parse outcome. A non-empty error list means the document is invalid and must not replace
     * the active rules.
     *
     * @param rules parsed rules, possibly partial when invalid
     * @param errors line-numbered error messages
     */
    public record Result(ReplyFilterRules rules, List<String> errors)
    {
        public Result
        {
            errors = errors == null ? List.of() : List.copyOf(errors);
        }

        /**
         * Indicates whether the document can be saved.
         *
         * @return true when there are no errors
         */
        public boolean valid()
        {
            return errors.isEmpty();
        }

        /**
         * Returns a compact line for the editor status area.
         *
         * @return summary text
         */
        public String summary()
        {
            if (!valid())
            {
                return String.join("；", errors);
            }
            int eventWords = rules.eventBanned.values().stream()
                    .mapToInt(java.util.List::size).sum();
            return "过滤器文档有效（通用 " + rules.commonBanned.size() + " 条，事件 "
                    + eventWords + " 条，预设 " + rules.presets.size() + " 组）";
        }
    }

    private ReplyMarkdown()
    {
    }

    /**
     * Parses a UTF-8 Markdown document. The caller is responsible for strict UTF-8 decoding and
     * for running this off the JavaFX thread.
     *
     * @param text document text, may start with a BOM
     * @return parse result
     */
    public static Result parse(String text)
    {
        List<String> errors = new ArrayList<>();
        ReplyFilterRules rules = new ReplyFilterRules();
        if (text == null || text.isBlank())
        {
            errors.add("第 1 行：内容为空");
            return new Result(rules, errors);
        }
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        if (!normalized.isEmpty() && normalized.charAt(0) == '\uFEFF')
        {
            normalized = normalized.substring(1);
        }
        if (normalized.length() > MAX_IMPORT_CHARS)
        {
            errors.add("第 1 行：文件超过 " + MAX_IMPORT_CHARS + " 字符上限");
            return new Result(rules, errors);
        }
        String[] lines = normalized.split("\n", -1);
        Section section = Section.NONE;
        String currentEvent = null;
        Set<String> seenSections = new LinkedHashSet<>();
        Set<String> seenEvents = new LinkedHashSet<>();
        Map<String, StringBuilder> presetBuilders = new LinkedHashMap<>();
        Set<String> startedPresets = new LinkedHashSet<>();

        for (int index = 0; index < lines.length; index++)
        {
            int lineNumber = index + 1;
            String line = lines[index];
            if (line.isBlank())
            {
                continue;
            }
            if (line.startsWith("## "))
            {
                String title = line.substring(3).strip();
                Section parsed = switch (title)
                {
                    case COMMON_TITLE -> Section.COMMON;
                    case EVENT_TITLE -> Section.EVENT_BANNED;
                    case PRESET_TITLE -> Section.PRESETS;
                    default -> null;
                };
                if (parsed == null)
                {
                    errors.add("第 " + lineNumber + " 行：未知二级标题「" + title + "」");
                    continue;
                }
                if (!seenSections.add(parsed.name()))
                {
                    errors.add("第 " + lineNumber + " 行：二级标题「" + title + "」重复");
                }
                section = parsed;
                currentEvent = null;
                continue;
            }
            if (line.startsWith("### "))
            {
                if (section != Section.EVENT_BANNED && section != Section.PRESETS)
                {
                    errors.add("第 " + lineNumber + " 行：三级标题不能出现在此小节");
                    continue;
                }
                String key = line.substring(4).strip();
                RoleEventCategory category = parseEventKey(key);
                if (category == null)
                {
                    errors.add("第 " + lineNumber + " 行：未知事件键「" + key + "」");
                    currentEvent = null;
                    continue;
                }
                String marker = section.name() + ":" + category.name();
                if (!seenEvents.add(marker))
                {
                    errors.add("第 " + lineNumber + " 行：事件键「" + category.name() + "」重复");
                }
                currentEvent = category.name();
                continue;
            }
            if (line.startsWith("#"))
            {
                errors.add("第 " + lineNumber + " 行：标题格式无效");
                continue;
            }
            if (line.startsWith("- "))
            {
                if (section == Section.COMMON)
                {
                    String word = line.substring(2).strip();
                    if (word.isEmpty())
                    {
                        errors.add("第 " + lineNumber + " 行：禁用词不能为空");
                    }
                    else
                    {
                        rules.commonBanned.add(word);
                    }
                }
                else if (section == Section.EVENT_BANNED)
                {
                    if (currentEvent == null)
                    {
                        errors.add("第 " + lineNumber + " 行：事件禁用表达缺少事件键");
                        continue;
                    }
                    String word = line.substring(2).strip();
                    if (word.isEmpty())
                    {
                        errors.add("第 " + lineNumber + " 行：禁用词不能为空");
                    }
                    else
                    {
                        rules.eventBanned.computeIfAbsent(currentEvent, ignored -> new ArrayList<>())
                                .add(word);
                    }
                }
                else if (section == Section.PRESETS)
                {
                    if (currentEvent == null)
                    {
                        errors.add("第 " + lineNumber + " 行：预设回答缺少事件键");
                        continue;
                    }
                    if (!startedPresets.add(currentEvent))
                    {
                        errors.add("第 " + lineNumber + " 行：事件「" + currentEvent
                                + "」的预设回答重复");
                        continue;
                    }
                    StringBuilder preset = new StringBuilder(line.substring(2));
                    presetBuilders.put(currentEvent, preset);
                }
                else
                {
                    errors.add("第 " + lineNumber + " 行：内容不在二级标题内");
                }
                continue;
            }
            if (line.startsWith("  "))
            {
                if (section != Section.PRESETS || currentEvent == null
                        || !startedPresets.contains(currentEvent))
                {
                    errors.add("第 " + lineNumber + " 行：孤立续行");
                    continue;
                }
                presetBuilders.get(currentEvent).append('\n').append(line.substring(2));
                continue;
            }
            errors.add("第 " + lineNumber + " 行：不在结构内的内容");
        }
        for (Section required : List.of(Section.COMMON, Section.EVENT_BANNED, Section.PRESETS))
        {
            if (!seenSections.contains(required.name()))
            {
                errors.add("缺少二级标题：" + titleFor(required));
            }
        }
        presetBuilders.forEach((key, builder) ->
        {
            String preset = builder.toString();
            if (!preset.isBlank())
            {
                rules.presets.put(key, preset);
            }
        });
        return new Result(rules.normalized(), errors);
    }

    /**
     * Renders rules using the same structure the parser accepts. All four event keys are
     * emitted so the document doubles as the editor template.
     *
     * @param rules rules to render, null for built-in defaults
     * @return Markdown text
     */
    public static String render(ReplyFilterRules rules)
    {
        ReplyFilterRules effective = (rules == null ? ReplyFilterRules.defaults() : rules).normalized();
        StringBuilder builder = new StringBuilder();
        builder.append("## ").append(COMMON_TITLE).append('\n');
        for (String word : effective.commonBanned)
        {
            builder.append("- ").append(word).append('\n');
        }
        builder.append('\n');
        builder.append("## ").append(EVENT_TITLE).append('\n');
        for (RoleEventCategory category : RoleEventCategory.values())
        {
            builder.append("### ").append(category.name()).append('\n');
            List<String> words = effective.eventBanned.get(category.name());
            if (words != null)
            {
                for (String word : words)
                {
                    builder.append("- ").append(word).append('\n');
                }
            }
            builder.append('\n');
        }
        builder.append("## ").append(PRESET_TITLE).append('\n');
        for (RoleEventCategory category : RoleEventCategory.values())
        {
            builder.append("### ").append(category.name()).append('\n');
            String preset = effective.presets.get(category.name());
            if (preset != null && !preset.isBlank())
            {
                String[] rows = preset.split("\n", -1);
                for (int index = 0; index < rows.length; index++)
                {
                    builder.append(index == 0 ? "- " : "  ").append(rows[index]).append('\n');
                }
            }
            builder.append('\n');
        }
        return builder.toString();
    }

    /**
     * Returns the editable default document.
     *
     * @return Markdown template
     */
    public static String sample()
    {
        return render(ReplyFilterRules.defaults());
    }

    private static RoleEventCategory parseEventKey(String key)
    {
        String normalized = key.toUpperCase(Locale.ROOT);
        for (RoleEventCategory category : RoleEventCategory.values())
        {
            if (category.name().equals(normalized))
            {
                return category;
            }
        }
        return null;
    }

    private static String titleFor(Section section)
    {
        return switch (section)
        {
            case COMMON -> COMMON_TITLE;
            case EVENT_BANNED -> EVENT_TITLE;
            case PRESETS -> PRESET_TITLE;
            default -> "";
        };
    }
}
