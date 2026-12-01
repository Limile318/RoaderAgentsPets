package com.roaderagent.core.alert;

import com.roaderagent.core.domain.QuotaWindow;
import com.roaderagent.core.domain.SessionSnapshot;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;

/**
 * Trusted context and quota threshold crossing detector.
 *
 * <p>The first observation of a metric only establishes a baseline. Context reminders fire on a
 * transition from below the threshold to at or above it and re-arm when the value drops below.
 * Quota reminders are deduplicated per source account, window, threshold and reset window, so a
 * shared account cannot produce one reminder per session. Unknown values and missing account or
 * window identity never raise a reminder.</p>
 */
public final class ThresholdMonitor
{
    private final Set<String> contextSeen = new HashSet<>();
    private final Map<String, Boolean> contextArmed = new HashMap<>();
    private final Set<String> quotaSeen = new HashSet<>();
    private final Set<String> quotaFired = new HashSet<>();
    private final Map<String, Boolean> quotaArmed = new HashMap<>();

    /**
     * Evaluates all sessions.
     *
     * @param snapshots session snapshots
     * @param settings threshold settings
     * @param now current time
     * @return hits and skip notes
     */
    public synchronized ThresholdReport evaluate(List<SessionSnapshot> snapshots,
            ThresholdSettings settings, Instant now)
    {
        List<ThresholdHit> hits = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        if (settings == null || snapshots == null)
        {
            return new ThresholdReport(hits, notes);
        }
        int threshold = settings.contextPercent();
        for (SessionSnapshot snapshot : snapshots)
        {
            if (!settings.contextEnabled())
            {
                break;
            }
            if (snapshot.context() == null)
            {
                continue;
            }
            OptionalDouble percent = snapshot.context().percentage();
            if (percent.isEmpty())
            {
                continue;
            }
            String key = snapshot.key().storageKey() + "|context|" + threshold;
            double value = percent.getAsDouble();
            if (contextSeen.add(key))
            {
                // A value that is already above the threshold at first sight establishes a
                // baseline only; the user sees the panel value, not a fabricated crossing.
                contextArmed.put(key, value < threshold);
                continue;
            }
            boolean armed = Boolean.TRUE.equals(contextArmed.get(key));
            if (value < threshold)
            {
                contextArmed.put(key, true);
                continue;
            }
            if (!armed)
            {
                continue;
            }
            contextArmed.put(key, false);
            hits.add(new ThresholdHit(snapshot.key(), true,
                    "context|" + snapshot.key().storageKey() + "|" + threshold,
                    "上下文用量达到 " + threshold + "%（当前 "
                            + String.format(java.util.Locale.ROOT, "%.1f", value) + "%）",
                    "来源：" + safe(snapshot.context().source()) + "；口径："
                            + snapshot.context().basisText() + "；上下文仅按会话去重"));
        }
        int quotaThreshold = settings.quotaPercent();
        for (SessionSnapshot snapshot : snapshots)
        {
            if (!settings.quotaEnabled())
            {
                break;
            }
            for (QuotaWindow quota : snapshot.quotas())
            {
                OptionalDouble percent = quota.usedPercentage();
                if (percent.isEmpty())
                {
                    continue;
                }
                if (quota.accountRef() == null || quota.accountRef().isBlank())
                {
                    addNote(notes, "额度阈值跳过：缺少可信账户（"
                            + safe(quota.windowLabel()) + "）");
                    continue;
                }
                if (quota.windowId() == null || quota.windowId().isBlank())
                {
                    addNote(notes, "额度阈值跳过：缺少可核验窗口（"
                            + safe(quota.windowLabel()) + "）");
                    continue;
                }
                String reset = quota.resetAt() == null ? "no-reset" : quota.resetAt().toString();
                String key = quota.accountRef() + "|" + quota.windowId() + "|"
                        + quotaThreshold + "|" + reset;
                double value = percent.getAsDouble();
                if (quotaSeen.add(key))
                {
                    quotaArmed.put(key, value < quotaThreshold);
                    continue;
                }
                if (value < quotaThreshold)
                {
                    quotaArmed.put(key, true);
                    continue;
                }
                if (!Boolean.TRUE.equals(quotaArmed.get(key)))
                {
                    continue;
                }
                if (!quotaFired.add(key))
                {
                    continue;
                }
                quotaArmed.put(key, false);
                hits.add(new ThresholdHit(snapshot.key(), false,
                        "quota|" + key,
                        "额度已用达到 " + quotaThreshold + "%（当前 "
                                + String.format(java.util.Locale.ROOT, "%.0f", value) + "%）",
                        "来源：" + safe(quota.source()) + "；窗口："
                                + safe(quota.windowLabel()) + "；同账户同窗口至多一次"));
            }
        }
        return new ThresholdReport(hits, notes);
    }

    private void addNote(List<String> notes, String note)
    {
        if (!notes.contains(note))
        {
            notes.add(note);
        }
    }

    private String safe(String value)
    {
        return value == null || value.isBlank() ? "未提供" : value;
    }

    /**
     * Clears all baselines. Used only by tests or when the user changes thresholds.
     */
    public synchronized void reset()
    {
        contextSeen.clear();
        contextArmed.clear();
        quotaSeen.clear();
        quotaFired.clear();
        quotaArmed.clear();
    }

    /**
     * Seeds quota dedup keys restored from settings so a restart cannot repeat a reminder in the
     * same reset window.
     *
     * @param keys persisted keys
     */
    public synchronized void seedQuotaFired(java.util.Collection<String> keys)
    {
        if (keys != null)
        {
            quotaFired.addAll(keys);
        }
    }

    /**
     * Returns the quota dedup keys to persist.
     *
     * @return bounded copy
     */
    public synchronized java.util.List<String> quotaFiredKeys()
    {
        int start = Math.max(0, quotaFired.size() - 500);
        List<String> keys = new ArrayList<>(quotaFired);
        return List.copyOf(keys.subList(start, keys.size()));
    }

    /**
     * One threshold crossing.
     *
     * @param sessionKey owning session
     * @param context true for context, false for quota
     * @param dedupKey stable event id used by the session engine
     * @param summary safe summary
     * @param detail safe detail
     */
    public record ThresholdHit(
            com.roaderagent.core.domain.SessionKey sessionKey,
            boolean context,
            String dedupKey,
            String summary,
            String detail)
    {
    }

    /**
     * Result of one evaluation.
     *
     * @param hits threshold crossings
     * @param notes safe skip reasons
     */
    public record ThresholdReport(List<ThresholdHit> hits, List<String> notes)
    {
        public ThresholdReport
        {
            hits = hits == null ? List.of() : List.copyOf(hits);
            notes = notes == null ? List.of() : List.copyOf(notes);
        }
    }
}
