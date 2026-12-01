package com.roaderagent.core.util;

import java.util.Locale;

/**
 * Normalizes trusted project identity for filtering. A key is only produced from a source
 * reported project path or name; unknown ownership stays empty so the UI can show
 * "项目未知" instead of merging unrelated sessions.
 */
public final class ProjectKey
{
    private ProjectKey()
    {
    }

    /**
     * Returns a stable comparison key.
     *
     * @param projectPath trusted project path, may be null
     * @param projectName trusted display name, may be null
     * @return normalized key, empty when both are unknown
     */
    public static String of(String projectPath, String projectName)
    {
        String path = normalizePath(projectPath);
        if (!path.isEmpty())
        {
            return "path:" + path;
        }
        String name = projectName == null ? "" : projectName.strip().toLowerCase(Locale.ROOT);
        if (!name.isEmpty() && !name.equals("未命名项目") && !name.equals("项目未知"))
        {
            return "name:" + name;
        }
        return "";
    }

    /**
     * Returns the short display label.
     *
     * @param projectPath project path, may be null
     * @param projectName project name, may be null
     * @return short label or "项目未知"
     */
    public static String label(String projectPath, String projectName)
    {
        if (projectName != null && !projectName.isBlank()
                && !projectName.equals("未命名项目"))
        {
            return projectName;
        }
        if (projectPath != null && !projectPath.isBlank())
        {
            String path = projectPath.strip().replace('\\', '/');
            while (path.endsWith("/") && path.length() > 1)
            {
                path = path.substring(0, path.length() - 1);
            }
            int slash = path.lastIndexOf('/');
            return slash >= 0 && slash + 1 < path.length()
                    ? path.substring(slash + 1) : path;
        }
        return "项目未知";
    }

    /**
     * Indicates whether the source gave a verifiable project identity.
     *
     * @param projectPath project path
     * @param projectName project name
     * @return true when a key can be produced
     */
    public static boolean isKnown(String projectPath, String projectName)
    {
        return !of(projectPath, projectName).isEmpty();
    }

    private static String normalizePath(String value)
    {
        if (value == null || value.isBlank())
        {
            return "";
        }
        String path = value.strip().replace('\\', '/').toLowerCase(Locale.ROOT);
        while (path.endsWith("/") && path.length() > 1)
        {
            path = path.substring(0, path.length() - 1);
        }
        return path;
    }
}
