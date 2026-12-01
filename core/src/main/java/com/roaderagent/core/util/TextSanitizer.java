package com.roaderagent.core.util;

/**
 * Crops untrusted text before it is persisted or rendered. The bridge and the main process
 * both apply these limits so a malformed source cannot grow the local history without bound.
 */
public final class TextSanitizer
{
    public static final int SUMMARY_LIMIT = 300;
    public static final int DETAIL_LIMIT = 600;
    public static final int PATH_LIMIT = 1024;

    private TextSanitizer()
    {
    }

    /**
     * Returns a single-line, control-character-free, length-limited representation.
     *
     * @param value untrusted text, may be null
     * @param limit maximum code points
     * @return safe text, empty when input is null
     */
    public static String singleLine(String value, int limit)
    {
        if (value == null)
        {
            return "";
        }
        StringBuilder builder = new StringBuilder(Math.min(value.length(), limit));
        int codePoints = 0;
        for (int index = 0; index < value.length() && codePoints < limit; index++)
        {
            char current = value.charAt(index);
            if (current == '\r')
            {
                if (index + 1 < value.length() && value.charAt(index + 1) == '\n')
                {
                    builder.append(' ');
                    index++;
                }
                else
                {
                    builder.append(' ');
                }
                codePoints++;
                continue;
            }
            if (current == '\n' || current == '\t')
            {
                builder.append(' ');
                codePoints++;
                continue;
            }
            if (Character.isISOControl(current))
            {
                continue;
            }
            builder.append(current);
            codePoints++;
        }
        return builder.toString().strip();
    }

    /**
     * Limits a path string without interpreting it.
     *
     * @param value untrusted path
     * @return bounded path text
     */
    public static String path(String value)
    {
        return singleLine(value, PATH_LIMIT);
    }

    /**
     * Converts text to a short display identifier, never used as an identity key.
     *
     * @param value source value
     * @return at most eight visible characters
     */
    public static String shortId(String value)
    {
        if (value == null || value.isEmpty())
        {
            return "未知";
        }
        String safe = singleLine(value, 64);
        return safe.length() <= 8 ? safe : safe.substring(0, 8);
    }
}
