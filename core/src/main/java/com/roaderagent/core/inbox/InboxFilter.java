package com.roaderagent.core.inbox;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Inbox filters. Filtering only changes the visible list; it never changes the global badge,
 * pending state or alert decisions.
 *
 * @param query free-text search over cropped summaries, project labels and agent labels
 * @param agent agent display name, null or blank for all
 * @param kind event kind wire name, null or blank for all
 * @param status pending status wire name or "EVENT", null or blank for all
 * @param projectKey project key, null or blank for all
 * @param onlyPending true to show open/unverified requests only
 * @param onlyUnread true to show unread pending items only
 * @param onlyRead true to show read pending items only
 */
public record InboxFilter(
        String query,
        String agent,
        String kind,
        String status,
        String projectKey,
        boolean onlyPending,
        boolean onlyUnread,
        boolean onlyRead)
{
    public InboxFilter
    {
        query = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        agent = agent == null || agent.isBlank() ? null : agent;
        kind = kind == null || kind.isBlank() ? null : kind;
        status = status == null || status.isBlank() ? null : status;
        projectKey = projectKey == null || projectKey.isBlank() ? null : projectKey;
    }

    /**
     * Returns an unfiltered filter.
     *
     * @return filter
     */
    public static InboxFilter all()
    {
        return new InboxFilter("", null, null, null, null, false, false, false);
    }

    /**
     * Applies the filter.
     *
     * @param entries entries in display order
     * @return filtered entries
     */
    public List<InboxEntry> apply(List<InboxEntry> entries)
    {
        List<InboxEntry> result = new ArrayList<>();
        if (entries == null)
        {
            return result;
        }
        for (InboxEntry entry : entries)
        {
            if (!matches(entry))
            {
                continue;
            }
            result.add(entry);
        }
        return result;
    }

    private boolean matches(InboxEntry entry)
    {
        if (agent != null && !agent.equals(entry.agentLabel()))
        {
            return false;
        }
        if (kind != null && !kind.equalsIgnoreCase(entry.kindWire()))
        {
            return false;
        }
        if (status != null && !status.equalsIgnoreCase(entry.statusWire()))
        {
            return false;
        }
        if (projectKey != null && !projectKey.equals(entry.projectKey()))
        {
            return false;
        }
        if (onlyPending && (!entry.pending()
                || (!"ACTIVE".equals(entry.statusWire()) && !"UNVERIFIED".equals(entry.statusWire()))))
        {
            return false;
        }
        if (onlyUnread && (!entry.pending() || entry.read()))
        {
            return false;
        }
        if (onlyRead && (!entry.pending() || !entry.read()))
        {
            return false;
        }
        if (!query.isEmpty())
        {
            String haystack = (entry.summary() + " " + entry.projectLabel() + " "
                    + entry.agentLabel() + " " + entry.kindLabel() + " "
                    + entry.statusLabel()).toLowerCase(Locale.ROOT);
            if (!haystack.contains(query))
            {
                return false;
            }
        }
        return true;
    }

    /**
     * Returns distinct agents in the given entries.
     *
     * @param entries entries
     * @return agents
     */
    public static List<String> agents(List<InboxEntry> entries)
    {
        Set<String> values = new LinkedHashSet<>();
        for (InboxEntry entry : entries)
        {
            values.add(entry.agentLabel());
        }
        return List.copyOf(values);
    }

    /**
     * Returns distinct project keys and labels in the given entries.
     *
     * @param entries entries
     * @return project options, label plus key
     */
    public static List<ProjectOption> projects(List<InboxEntry> entries)
    {
        Set<String> keys = new LinkedHashSet<>();
        List<ProjectOption> options = new ArrayList<>();
        for (InboxEntry entry : entries)
        {
            if (keys.add(entry.projectKey()))
            {
                options.add(new ProjectOption(entry.projectLabel(), entry.projectKey()));
            }
        }
        return options;
    }

    /**
     * A project filter option.
     *
     * @param label display label
     * @param key normalized project key
     */
    public record ProjectOption(String label, String key)
    {
    }
}
