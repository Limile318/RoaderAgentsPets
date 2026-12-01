package com.roaderagent.core.role;

import com.fasterxml.jackson.databind.JsonNode;
import com.roaderagent.core.util.Ids;
import com.roaderagent.core.util.Json;
import com.roaderagent.core.util.TextSanitizer;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Parses untrusted Markdown, JSON or plain-text role cards into bounded local data. The parser
 * never executes content and never accepts scripts, tool calls or links as actions.
 */
public final class RoleCardParser
{
    private static final int MAX_TEXT_LENGTH = 20000;
    private static final int MAX_PHRASES = 20;
    private static final int MAX_EXAMPLES_PER_CATEGORY = 10;

    private RoleCardParser()
    {
    }

    /**
     * Parses a card.
     *
     * @param text raw file content
     * @param formatHint "json", "markdown", "text" or null to detect
     * @param cardId stable id to assign
     * @return parse result with field errors
     */
    public static RoleCardParseResult parse(String text, String formatHint, String cardId)
    {
        List<String> errors = new ArrayList<>();
        if (text == null || text.isBlank())
        {
            errors.add("文件为空");
            return new RoleCardParseResult(null, List.copyOf(errors), false);
        }
        if (text.length() > MAX_TEXT_LENGTH)
        {
            errors.add("文件超过 " + MAX_TEXT_LENGTH + " 字符限制");
            return new RoleCardParseResult(null, List.copyOf(errors), false);
        }
        String trimmed = text.stripLeading();
        String format = formatHint == null ? detectFormat(trimmed) : formatHint;
        RoleCard card;
        switch (format)
        {
            case "json" -> card = parseJson(text, errors);
            case "markdown", "md" -> card = parseMarkdown(text, errors);
            default -> card = parsePlainText(text, errors);
        }
        if (card == null)
        {
            return new RoleCardParseResult(null, List.copyOf(errors), false);
        }
        card.id = cardId == null || cardId.isBlank() ? Ids.random("card") : cardId;
        card.importedAt = Instant.now();
        card.sourceFormat = format;
        if (!errors.isEmpty())
        {
            return new RoleCardParseResult(null, List.copyOf(errors), false);
        }
        return new RoleCardParseResult(card, List.copyOf(errors), true);
    }

    private static String detectFormat(String trimmed)
    {
        if (trimmed.startsWith("{") || trimmed.startsWith("["))
        {
            return "json";
        }
        if (trimmed.startsWith("#") || trimmed.contains("\n#") || trimmed.contains("##"))
        {
            return "markdown";
        }
        return "text";
    }

    private static RoleCard parseJson(String text, List<String> errors)
    {
        try
        {
            JsonNode root = Json.mapper().readTree(text);
            if (!root.isObject())
            {
                errors.add("根字段必须为 JSON 对象");
                return null;
            }
            RoleCard card = new RoleCard();
            card.name = requiredText(root, "name", errors);
            if (card.name == null)
            {
                card.name = requiredText(root, "displayName", errors);
            }
            card.address = optionalText(root, "address", errors);
            if (card.address == null)
            {
                card.address = optionalText(root, "称呼", errors);
            }
            card.tone = optionalText(root, "tone", errors);
            if (card.address == null)
            {
                card.address = "你";
            }
            if (card.tone == null)
            {
                card.tone = "来源事实优先";
            }
            card.commonPhrases = readStringArray(root, "commonPhrases", errors);
            if (card.commonPhrases.isEmpty())
            {
                card.commonPhrases = readStringArray(root, "phrases", errors);
            }
            card.bannedPhrases = readStringArray(root, "bannedPhrases", errors);
            if (card.bannedPhrases.isEmpty())
            {
                card.bannedPhrases = readStringArray(root, "banned", errors);
            }
            JsonNode examplesNode = root.get("examples");
            if (examplesNode != null)
            {
                if (!examplesNode.isObject())
                {
                    errors.add("examples: 必须为对象");
                }
                else
                {
                    Iterator<Map.Entry<String, JsonNode>> fields = examplesNode.fields();
                    while (fields.hasNext())
                    {
                        Map.Entry<String, JsonNode> entry = fields.next();
                        RoleEventCategory category = RoleEventCategory.fromLabel(entry.getKey()).orElse(null);
                        if (category == null)
                        {
                            errors.add("examples." + entry.getKey() + ": 未知事件类别");
                            continue;
                        }
                        List<String> lines = readArray(entry.getValue(), "examples." + entry.getKey(), errors);
                        if (lines.size() > MAX_EXAMPLES_PER_CATEGORY)
                        {
                            lines = lines.subList(0, MAX_EXAMPLES_PER_CATEGORY);
                        }
                        card.examples.put(category.displayName(), lines);
                    }
                }
            }
            if (card.name == null || card.name.isBlank())
            {
                errors.add("name: 必填");
                return null;
            }
            return card;
        }
        catch (Exception exception)
        {
            errors.add("JSON 解析失败：" + exception.getClass().getSimpleName());
            return null;
        }
    }

    private static RoleCard parseMarkdown(String text, List<String> errors)
    {
        RoleCard card = new RoleCard();
        card.commonPhrases = new ArrayList<>();
        card.bannedPhrases = new ArrayList<>();
        card.examples = new LinkedHashMap<>();
        RoleEventCategory currentCategory = null;
        List<String> currentLines = new ArrayList<>();
        boolean inExamples = false;
        String[] lines = text.split("\\R", -1);
        for (String rawLine : lines)
        {
            String line = rawLine.strip();
            if (line.isEmpty())
            {
                continue;
            }
            if (line.startsWith("##"))
            {
                flushExample(card, currentCategory, currentLines);
                currentLines = new ArrayList<>();
                String heading = line.replaceFirst("^#+", "").strip();
                currentCategory = RoleEventCategory.fromLabel(heading).orElse(null);
                inExamples = currentCategory != null;
                continue;
            }
            if (line.startsWith("#"))
            {
                if (card.name == null)
                {
                    card.name = limitText(line.replaceFirst("^#+", "").strip(), "name", errors, 80);
                }
                continue;
            }
            if (inExamples)
            {
                String value = stripBullet(line);
                if (!value.isEmpty())
                {
                    currentLines.add(limitText(value, "示例台词", errors, 200));
                }
                continue;
            }
            String keyValue = stripBullet(line);
            int separator = keyValue.indexOf(':');
            if (separator < 0)
            {
                separator = keyValue.indexOf('：');
            }
            if (separator > 0)
            {
                String key = keyValue.substring(0, separator).strip();
                String value = keyValue.substring(separator + 1).strip();
                switch (key)
                {
                    case "称呼", "address" -> card.address = limitText(value, "称呼", errors, 40);
                    case "语气", "tone" -> card.tone = limitText(value, "语气", errors, 200);
                    case "常用表达", "phrases" -> addPhrase(card.commonPhrases, value, errors);
                    case "禁用表达", "banned" -> addPhrase(card.bannedPhrases, value, errors);
                    case "示例台词", "examples" -> inExamples = true;
                    default ->
                    {
                    }
                }
            }
            else if (line.startsWith("-") || line.startsWith("*"))
            {
                addPhrase(card.commonPhrases, stripBullet(line), errors);
            }
        }
        flushExample(card, currentCategory, currentLines);
        if (card.name == null || card.name.isBlank())
        {
            errors.add("缺少一级标题作为角色名");
            return null;
        }
        if (card.address == null)
        {
            card.address = "你";
        }
        if (card.tone == null)
        {
            card.tone = "来源事实优先";
        }
        return card;
    }

    private static RoleCard parsePlainText(String text, List<String> errors)
    {
        String[] lines = text.split("\\R", -1);
        RoleCard card = new RoleCard();
        card.commonPhrases = new ArrayList<>();
        card.bannedPhrases = new ArrayList<>();
        card.examples = new LinkedHashMap<>();
        for (String rawLine : lines)
        {
            String line = rawLine.strip();
            if (line.isEmpty())
            {
                continue;
            }
            if (card.name == null)
            {
                card.name = limitText(line, "name", errors, 80);
                continue;
            }
            addPhrase(card.commonPhrases, line, errors);
        }
        if (card.name == null || card.name.isBlank())
        {
            errors.add("缺少角色名");
            return null;
        }
        card.address = "你";
        card.tone = "来源事实优先";
        return card;
    }

    private static void flushExample(RoleCard card, RoleEventCategory category, List<String> lines)
    {
        if (category != null && !lines.isEmpty())
        {
            List<String> bounded = lines.size() > MAX_EXAMPLES_PER_CATEGORY
                    ? lines.subList(0, MAX_EXAMPLES_PER_CATEGORY)
                    : lines;
            card.examples.put(category.displayName(), new ArrayList<>(bounded));
        }
    }

    private static void addPhrase(List<String> target, String value, List<String> errors)
    {
        if (value == null || value.isBlank() || target.size() >= MAX_PHRASES)
        {
            return;
        }
        target.add(limitText(value, "表达", errors, 200));
    }

    private static String stripBullet(String line)
    {
        String value = line;
        while (value.startsWith("-") || value.startsWith("*") || value.startsWith("+"))
        {
            value = value.substring(1).strip();
        }
        return value;
    }

    private static String requiredText(JsonNode root, String field, List<String> errors)
    {
        JsonNode node = root.get(field);
        if (node == null || node.isNull())
        {
            return null;
        }
        if (!node.isTextual())
        {
            errors.add(field + ": 必须为字符串");
            return null;
        }
        return limitText(node.asText(), field, errors, 80);
    }

    private static String optionalText(JsonNode root, String field, List<String> errors)
    {
        JsonNode node = root.get(field);
        if (node == null || node.isNull())
        {
            return null;
        }
        if (!node.isTextual())
        {
            errors.add(field + ": 必须为字符串");
            return null;
        }
        return limitText(node.asText(), field, errors, 200);
    }

    private static List<String> readStringArray(JsonNode root, String field, List<String> errors)
    {
        JsonNode node = root.get(field);
        if (node == null || node.isNull())
        {
            return new ArrayList<>();
        }
        List<String> values = readArray(node, field, errors);
        if (values.size() > MAX_PHRASES)
        {
            values = new ArrayList<>(values.subList(0, MAX_PHRASES));
        }
        return values;
    }

    private static List<String> readArray(JsonNode node, String field, List<String> errors)
    {
        List<String> values = new ArrayList<>();
        if (node.isTextual())
        {
            values.add(limitText(node.asText(), field, errors, 200));
            return values;
        }
        if (!node.isArray())
        {
            errors.add(field + ": 必须为字符串数组");
            return values;
        }
        for (JsonNode item : node)
        {
            if (!item.isTextual())
            {
                errors.add(field + ": 数组元素必须为字符串");
                continue;
            }
            values.add(limitText(item.asText(), field, errors, 200));
        }
        return values;
    }

    private static String limitText(String value, String field, List<String> errors, int limit)
    {
        String safe = TextSanitizer.singleLine(value, limit + 1);
        if (safe.length() > limit)
        {
            errors.add(field + ": 超过 " + limit + " 字符");
            return safe.substring(0, limit);
        }
        return safe;
    }
}
