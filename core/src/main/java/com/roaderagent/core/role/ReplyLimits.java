package com.roaderagent.core.role;

/**
 * User-visible output limits: non-punctuation characters per logical line and maximum logical
 * lines. Punctuation is displayed but does not consume a character slot. The defaults are
 * 10 x 2 as specified by the v3.4 PRD.
 */
public final class ReplyLimits
{
    public static final int MIN_CHARS_PER_LINE = 1;
    public static final int MAX_CHARS_PER_LINE = 20;
    public static final int MIN_LINES = 1;
    public static final int MAX_LINES = 10;
    public static final int DEFAULT_CHARS_PER_LINE = 10;
    public static final int DEFAULT_LINES = 2;

    private final int charsPerLine;
    private final int maxLines;

    /**
     * Creates a validated limit pair.
     *
     * @param charsPerLine non-punctuation characters per line, 1-20
     * @param maxLines maximum logical lines, 1-10
     * @throws IllegalArgumentException when a value is outside the supported range
     */
    public ReplyLimits(int charsPerLine, int maxLines)
    {
        if (!isValid(charsPerLine, maxLines))
        {
            throw new IllegalArgumentException("reply limits out of range");
        }
        this.charsPerLine = charsPerLine;
        this.maxLines = maxLines;
    }

    /**
     * Returns the default 10 x 2 limit.
     *
     * @return default limits
     */
    public static ReplyLimits defaults()
    {
        return new ReplyLimits(DEFAULT_CHARS_PER_LINE, DEFAULT_LINES);
    }

    /**
     * Returns a valid pair, falling back to the default when either value is missing or invalid.
     *
     * @param charsPerLine requested characters per line
     * @param maxLines requested lines
     * @return valid limits
     */
    public static ReplyLimits normalized(int charsPerLine, int maxLines)
    {
        if (!isValid(charsPerLine, maxLines))
        {
            return defaults();
        }
        return new ReplyLimits(charsPerLine, maxLines);
    }

    /**
     * Indicates whether both values are inside the supported range.
     *
     * @param charsPerLine characters per line
     * @param maxLines lines
     * @return true when valid
     */
    public static boolean isValid(int charsPerLine, int maxLines)
    {
        return charsPerLine >= MIN_CHARS_PER_LINE && charsPerLine <= MAX_CHARS_PER_LINE
                && maxLines >= MIN_LINES && maxLines <= MAX_LINES;
    }

    public int charsPerLine()
    {
        return charsPerLine;
    }

    public int maxLines()
    {
        return maxLines;
    }

    /**
     * Returns the total counted character capacity after wrapping.
     *
     * @return characters per line times maximum lines
     */
    public int capacity()
    {
        return charsPerLine * maxLines;
    }

    @Override
    public String toString()
    {
        return charsPerLine + "x" + maxLines;
    }
}
