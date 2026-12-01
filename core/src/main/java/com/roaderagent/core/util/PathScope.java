package com.roaderagent.core.util;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * Shared workspace scope check. An empty scope list means the connector has no additional
 * restriction; malformed scopes never authorize a path.
 */
public final class PathScope
{
    private PathScope()
    {
    }

    /**
     * Checks whether a path is inside one of the authorized scopes.
     *
     * @param candidatePath candidate path
     * @param scopes authorized roots
     * @return true when no scope is configured or the path is inside a scope
     */
    public static boolean withinScope(String candidatePath, List<String> scopes)
    {
        if (scopes == null || scopes.isEmpty())
        {
            return true;
        }
        if (candidatePath == null || candidatePath.isBlank())
        {
            return false;
        }
        Path candidate;
        try
        {
            candidate = Path.of(candidatePath).toAbsolutePath().normalize();
        }
        catch (Exception exception)
        {
            return false;
        }
        for (String scope : scopes)
        {
            try
            {
                Path root = Path.of(scope).toAbsolutePath().normalize();
                String candidateText = candidate.toString().toLowerCase(Locale.ROOT);
                String rootText = root.toString().toLowerCase(Locale.ROOT);
                if (candidateText.equals(rootText)
                        || candidateText.startsWith(rootText + java.io.File.separator))
                {
                    return true;
                }
            }
            catch (Exception ignored)
            {
                // Malformed scope entries never authorize anything.
            }
        }
        return false;
    }
}
