package com.roaderagent.core.role;

/**
 * Conservative, provider-independent token accounting used before a request is sent. The
 * estimate deliberately over-counts: CJK and full-width code points count as one token each,
 * other visible characters as one token per three code points, and every message adds protocol
 * overhead. A provider-specific verifier may replace this estimate only after its tokenizer and
 * message framing have been checked against real usage.
 */
public final class ReplyTokenBudget
{
    /** Maximum input tokens for one generated reply. */
    public static final int MAX_INPUT_TOKENS = 480;
    /** Maximum optional context tokens inside the input budget. */
    public static final int MAX_OPTIONAL_TOKENS = 80;
    /** Maximum output tokens including billable reasoning. */
    public static final int MAX_OUTPUT_TOKENS = 96;
    /** Total generation budget for one event. */
    public static final int MAX_EVENT_TOKENS = MAX_INPUT_TOKENS + MAX_OUTPUT_TOKENS;
    /** Fixed probe input budget. */
    public static final int MAX_PROBE_INPUT_TOKENS = 64;
    /** Fixed probe output budget. */
    public static final int MAX_PROBE_OUTPUT_TOKENS = 8;

    private static final int MESSAGE_OVERHEAD = 4;
    private static final int REQUEST_OVERHEAD = 3;

    private ReplyTokenBudget()
    {
    }

    /**
     * Estimates the token count of one text block conservatively.
     *
     * @param text text, null treated as empty
     * @return estimated tokens
     */
    public static int estimate(String text)
    {
        if (text == null || text.isEmpty())
        {
            return 0;
        }
        int wide = 0;
        int narrow = 0;
        for (int offset = 0; offset < text.length(); )
        {
            int codePoint = text.codePointAt(offset);
            offset += Character.charCount(codePoint);
            if (isWide(codePoint))
            {
                wide++;
            }
            else
            {
                narrow++;
            }
        }
        return wide + (narrow + 2) / 3;
    }

    /**
     * Estimates a chat request with system and user messages including framing overhead.
     *
     * @param system system message
     * @param user user message
     * @return estimated input tokens
     */
    public static int estimateMessages(String system, String user)
    {
        return estimate(system) + estimate(user) + MESSAGE_OVERHEAD * 2 + REQUEST_OVERHEAD;
    }

    /**
     * Estimates a request made of several text sections as one user message.
     *
     * @param system system message
     * @param sections user sections
     * @return estimated input tokens
     */
    public static int estimateSections(String system, java.util.List<String> sections)
    {
        StringBuilder builder = new StringBuilder();
        if (sections != null)
        {
            for (String section : sections)
            {
                if (section == null || section.isBlank())
                {
                    continue;
                }
                if (builder.length() > 0)
                {
                    builder.append('\n');
                }
                builder.append(section);
            }
        }
        return estimateMessages(system, builder.toString());
    }

    private static boolean isWide(int codePoint)
    {
        Character.UnicodeScript script = Character.UnicodeScript.of(codePoint);
        if (script == Character.UnicodeScript.HAN
                || script == Character.UnicodeScript.HIRAGANA
                || script == Character.UnicodeScript.KATAKANA
                || script == Character.UnicodeScript.HANGUL)
        {
            return true;
        }
        return codePoint >= 0x3000 && codePoint <= 0x9FFF
                || codePoint >= 0xF900 && codePoint <= 0xFAFF
                || codePoint >= 0xFF00 && codePoint <= 0xFFEF
                || codePoint >= 0x1F300 && codePoint <= 0x1FAFF;
    }
}
