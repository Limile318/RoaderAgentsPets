package com.roaderagent.app;

/**
 * Minimal shell-link data needed to recognise and recreate the RoaderAgent login shortcut.
 * Only the fields that participate in ownership and verification are kept.
 *
 * @param targetPath absolute executable path
 * @param arguments fixed command line arguments, may be empty
 * @param workingDirectory working directory, may be empty
 * @param iconLocation icon location, may be empty
 * @param description shell-link description, may be empty
 */
public record ShortcutLink(String targetPath, String arguments, String workingDirectory,
        String iconLocation, String description)
{
}
