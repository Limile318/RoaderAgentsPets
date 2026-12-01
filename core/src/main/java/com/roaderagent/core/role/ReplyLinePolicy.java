package com.roaderagent.core.role;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Single final validation and wrapping entry shared by model candidates, user presets, local
 * role lines and the editor preview. Text is split by Unicode extended grapheme clusters, so
 * combining accents, ZWJ emoji and skin-tone sequences count as one visible character.
 */
public final class ReplyLinePolicy
{
    /**
     * Safe rejection reason shown in diagnostics. Raw vendor errors, candidate text and
     * exception details never reach the UI through this enum.
     */
    public enum Reason
    {
        NONE(""),
        RULE_HIT("命中规则"),
        FACT_MISMATCH("事实不符"),
        INCOMPLETE("句子不完整"),
        INVALID_FORMAT("格式无效"),
        LENGTH_EXCEEDED("长度超限"),
        CONFIG_INVALID("当前配置不可用");

        private final String label;

        Reason(String label)
        {
            this.label = label;
        }

        public String label()
        {
            return label;
        }
    }

    /**
     * Validation result with already wrapped logical lines.
     *
     * @param accepted whether the candidate can be displayed
     * @param lines wrapped logical lines, empty when rejected
     * @param reason safe rejection reason
     */
    public record Result(boolean accepted, List<String> lines, Reason reason)
    {
        public Result
        {
            lines = accepted ? List.copyOf(lines) : List.of();
        }

        static Result reject(Reason reason)
        {
            return new Result(false, List.of(), reason);
        }
    }

    private static final Pattern GRAPHEME = Pattern.compile("\\X");
    private static final Pattern LIST_ITEM = Pattern.compile("^(?:[-*+•]\\s|\\d+[.)]\\s).*");
    private static final Pattern LINK = Pattern.compile("(?:https?://|\\[[^\\]]*\\]\\([^)]*\\))");
    private static final Pattern HTML_TAG = Pattern.compile("<[A-Za-z!/][^>]*>");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([^{}]*)\\}");
    private static final Pattern WINDOWS_PATH = Pattern.compile("[A-Za-z]:[\\\\/]|\\\\[A-Za-z0-9._-]+\\\\");
    private static final Pattern POSIX_PATH = Pattern.compile("(?:^|\\s)/(?:home|Users|var|tmp)/");
    private static final Pattern IDENTIFIER = Pattern.compile(
            "(?i)\\b(?:ses|conn|req|evt|dlv)_[A-Za-z0-9]{4,}");
    private static final Pattern SECRET = Pattern.compile("(?i)(?:sk-[A-Za-z0-9_-]{6,}|bearer\\s+\\S+)");
    private static final List<String> CLOSING_MARKS = List.of(
            "”", "’", "」", "』", "）", ")", "》", "】", "]", "}", "\"", "'");
    private static final List<String> SUCCESS_CLAIMS = List.of(
            "任务成功", "全部成功", "整体成功", "全部完成", "任务完成", "已经完成", "都完成了", "成功了");
    private static final List<String> APPROVAL_CLAIMS = List.of(
            "已经批准", "已批准", "允许了", "审批通过", "已经允许", "已经同意");
    private static final List<String> DANGLING_ENDINGS = List.of(
            "，", ",", "、", "；", ";", "：", ":", "因为", "所以", "但是", "而且", "不过",
            "如果", "虽然", "或者", "以及", "并且", "然后", "于是");

    private ReplyLinePolicy()
    {
    }

    /**
     * Validates a whole candidate and wraps it into logical lines.
     *
     * @param text candidate text
     * @param category event category
     * @param card active role card, may be null
     * @param rules effective editable rules, null for built-in defaults
     * @param limits output limits
     * @return validation result
     */
    public static Result evaluate(String text, RoleEventCategory category, RoleCard card,
            ReplyFilterRules rules, ReplyLimits limits)
    {
        ReplyLimits effectiveLimits = limits == null ? ReplyLimits.defaults() : limits;
        if (text == null)
        {
            return Result.reject(Reason.INCOMPLETE);
        }
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n').strip();
        if (normalized.isEmpty())
        {
            return Result.reject(Reason.INCOMPLETE);
        }
        if (containsControlCharacter(normalized))
        {
            return Result.reject(Reason.INVALID_FORMAT);
        }
        String[] explicitLines = normalized.split("\n", -1);
        for (String line : explicitLines)
        {
            if (line.isBlank())
            {
                return Result.reject(Reason.INVALID_FORMAT);
            }
            Reason structureReason = checkStructure(line);
            if (structureReason != Reason.NONE)
            {
                return Result.reject(structureReason);
            }
        }
        if (!hasBalancedBrackets(normalized) || !hasTerminalPunctuation(normalized))
        {
            return Result.reject(Reason.INCOMPLETE);
        }
        String matchingText = ReplyWordingPolicy.fold(normalized.replace("\n", ""));
        ReplyFilterRules effectiveRules = rules == null ? ReplyFilterRules.defaults() : rules;
        for (String word : effectiveRules.wordsFor(category))
        {
            if (containsWord(matchingText, word))
            {
                return Result.reject(Reason.RULE_HIT);
            }
        }
        if (card != null && card.bannedPhrases != null)
        {
            for (String word : card.bannedPhrases)
            {
                if (containsWord(matchingText, word))
                {
                    return Result.reject(Reason.RULE_HIT);
                }
            }
        }
        if (ReplyWordingPolicy.containsDirective(matchingText))
        {
            return Result.reject(Reason.RULE_HIT);
        }
        if (containsSensitiveDetail(normalized))
        {
            return Result.reject(Reason.INVALID_FORMAT);
        }
        if (!matchesEventFacts(category, matchingText))
        {
            return Result.reject(Reason.FACT_MISMATCH);
        }
        List<String> lines = wrap(normalized, effectiveLimits.charsPerLine(),
                effectiveLimits.maxLines());
        if (lines == null)
        {
            return Result.reject(Reason.LENGTH_EXCEEDED);
        }
        if (lines.isEmpty())
        {
            return Result.reject(Reason.INCOMPLETE);
        }
        return new Result(true, lines, Reason.NONE);
    }

    /**
     * Wraps text into logical lines of at most {@code charsPerLine} counted characters.
     * Punctuation is kept on the line it follows and never consumes a character slot. Every
     * line except the last is filled to the limit before the next non-punctuation grapheme
     * starts a new line.
     *
     * @param text source text with optional explicit line breaks
     * @param charsPerLine counted characters per line
     * @param maxLines maximum logical lines
     * @return logical lines or null when the wrapped result exceeds {@code maxLines}
     */
    public static List<String> wrap(String text, int charsPerLine, int maxLines)
    {
        if (text == null || charsPerLine <= 0 || maxLines <= 0)
        {
            return null;
        }
        // Reflow the whole answer: explicit line breaks only separate source lines, they must
        // not leave a short first line. Every line except the last is filled with counted
        // characters; trailing punctuation stays attached to the preceding line.
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        StringBuilder continuous = new StringBuilder();
        for (String explicitLine : normalized.split("\n", -1))
        {
            continuous.append(explicitLine);
        }
        List<String> graphemes = graphemes(continuous.toString());
        if (graphemes.isEmpty())
        {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        int countedInLine = 0;
        for (String grapheme : graphemes)
        {
            boolean punctuation = isPunctuation(grapheme);
            if (!punctuation && countedInLine >= charsPerLine)
            {
                result.add(line.toString());
                if (result.size() > maxLines)
                {
                    return null;
                }
                line.setLength(0);
                countedInLine = 0;
            }
            line.append(grapheme);
            if (!punctuation)
            {
                countedInLine++;
            }
        }
        if (line.length() > 0)
        {
            result.add(line.toString());
        }
        return result.size() > maxLines ? null : result;
    }

    /**
     * Splits text into Unicode extended grapheme clusters.
     *
     * @param text source text
     * @return grapheme list
     */
    public static List<String> graphemes(String text)
    {
        List<String> result = new ArrayList<>();
        if (text == null || text.isEmpty())
        {
            return result;
        }
        Matcher matcher = GRAPHEME.matcher(text);
        while (matcher.find())
        {
            result.add(matcher.group());
        }
        return result;
    }

    /**
     * Counts user-visible **words**: a grapheme cluster counts as one unless it is punctuation.
     * Punctuation, ellipsis and quote marks are excluded from the per-line/line-count budget.
     *
     * @param text source text
     * @return non-punctuation grapheme count
     */
    public static int visibleLength(String text)
    {
        int count = 0;
        for (String grapheme : graphemes(text))
        {
            if (!isPunctuation(grapheme))
            {
                count++;
            }
        }
        return count;
    }

    /**
     * Indicates whether a grapheme is punctuation and therefore does not consume a character
     * slot. This uses the Unicode punctuation categories so CJK marks, ASCII marks, ellipsis,
     * quotes, brackets, dashes and underscores are all excluded.
     *
     * @param grapheme one extended grapheme cluster
     * @return true for punctuation
     */
    public static boolean isPunctuation(String grapheme)
    {
        if (grapheme == null || grapheme.isEmpty())
        {
            return false;
        }
        int codePoint = grapheme.codePointAt(0);
        return switch (Character.getType(codePoint))
        {
            case Character.CONNECTOR_PUNCTUATION,
                    Character.DASH_PUNCTUATION,
                    Character.START_PUNCTUATION,
                    Character.END_PUNCTUATION,
                    Character.INITIAL_QUOTE_PUNCTUATION,
                    Character.FINAL_QUOTE_PUNCTUATION,
                    Character.OTHER_PUNCTUATION -> true;
            default -> false;
        };
    }

    private static boolean containsControlCharacter(String text)
    {
        for (int index = 0; index < text.length(); index++)
        {
            char value = text.charAt(index);
            if (value == '\n')
            {
                continue;
            }
            if (Character.isISOControl(value))
            {
                return true;
            }
        }
        return false;
    }

    private static Reason checkStructure(String line)
    {
        String trimmed = line.strip();
        if (trimmed.startsWith("```") || trimmed.startsWith("~~~"))
        {
            return Reason.INVALID_FORMAT;
        }
        if (trimmed.startsWith("#") || trimmed.startsWith(">") || trimmed.startsWith("|"))
        {
            return Reason.INVALID_FORMAT;
        }
        if (LIST_ITEM.matcher(trimmed).matches())
        {
            return Reason.INVALID_FORMAT;
        }
        if (LINK.matcher(trimmed).find() || HTML_TAG.matcher(trimmed).find())
        {
            return Reason.INVALID_FORMAT;
        }
        Matcher placeholder = PLACEHOLDER.matcher(trimmed);
        if (placeholder.find())
        {
            // Local and preset wording is interpolated before validation. Any placeholder that
            // still reaches this point is unresolved (for example the legacy {project}) and the
            // whole candidate must be rejected instead of showing a literal field name.
            return Reason.INVALID_FORMAT;
        }
        if (trimmed.indexOf('{') >= 0 || trimmed.indexOf('}') >= 0)
        {
            return Reason.INVALID_FORMAT;
        }
        return Reason.NONE;
    }

    private static boolean hasBalancedBrackets(String text)
    {
        Map<Character, Character> pairs = Map.of(
                '(', ')', '（', '）', '[', ']', '【', '】', '「', '」', '『', '』', '《', '》',
                '“', '”', '‘', '’');
        Deque<Character> stack = new ArrayDeque<>();
        int asciiQuotes = 0;
        for (int index = 0; index < text.length(); index++)
        {
            char value = text.charAt(index);
            if (value == '"')
            {
                asciiQuotes++;
                continue;
            }
            if (pairs.containsKey(value))
            {
                stack.push(value);
                continue;
            }
            Character opening = null;
            for (Map.Entry<Character, Character> entry : pairs.entrySet())
            {
                if (entry.getValue() == value)
                {
                    opening = entry.getKey();
                    break;
                }
            }
            if (opening != null)
            {
                if (stack.isEmpty() || !stack.pop().equals(opening))
                {
                    return false;
                }
            }
        }
        return stack.isEmpty() && asciiQuotes % 2 == 0;
    }

    private static boolean hasTerminalPunctuation(String text)
    {
        String trimmed = text.strip();
        boolean changed = true;
        while (changed && !trimmed.isEmpty())
        {
            changed = false;
            for (String mark : CLOSING_MARKS)
            {
                if (trimmed.endsWith(mark))
                {
                    trimmed = trimmed.substring(0, trimmed.length() - mark.length()).strip();
                    changed = true;
                    break;
                }
            }
        }
        if (trimmed.isEmpty())
        {
            return false;
        }
        for (String ending : DANGLING_ENDINGS)
        {
            if (trimmed.endsWith(ending))
            {
                return false;
            }
        }
        char last = trimmed.charAt(trimmed.length() - 1);
        return last == '。' || last == '！' || last == '？' || last == '.' || last == '!'
                || last == '?' || last == '…';
    }

    private static boolean containsWord(String foldedText, String word)
    {
        if (word == null)
        {
            return false;
        }
        String folded = ReplyWordingPolicy.fold(word.strip());
        return !folded.isEmpty() && foldedText.contains(folded);
    }

    private static boolean containsSensitiveDetail(String text)
    {
        return WINDOWS_PATH.matcher(text).find()
                || POSIX_PATH.matcher(text).find()
                || IDENTIFIER.matcher(text).find()
                || SECRET.matcher(text).find();
    }

    private static boolean matchesEventFacts(RoleEventCategory category, String foldedText)
    {
        boolean successClaim = SUCCESS_CLAIMS.stream().anyMatch(foldedText::contains);
        boolean approvalClaim = APPROVAL_CLAIMS.stream().anyMatch(foldedText::contains);
        return switch (category)
        {
            case TURN_END -> !successClaim;
            case PERMISSION -> !approvalClaim;
            case PROGRESS, FAILURE -> !successClaim;
        };
    }
}
