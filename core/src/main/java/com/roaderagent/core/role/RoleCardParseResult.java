package com.roaderagent.core.role;

import java.util.List;

/**
 * Result of parsing an untrusted role card. Invalid cards report field-level errors and the
 * caller keeps the current usable card.
 *
 * @param card parsed card, null when parsing failed
 * @param errors field-level errors
 * @param valid true when the card can be activated
 */
public record RoleCardParseResult(RoleCard card, List<String> errors, boolean valid)
{
    /**
     * Returns a concise error summary for the UI.
     *
     * @return semicolon-joined errors
     */
    public String errorSummary()
    {
        return errors == null || errors.isEmpty() ? "" : String.join("；", errors);
    }
}
