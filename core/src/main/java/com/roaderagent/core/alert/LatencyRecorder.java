package com.roaderagent.core.alert;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Records ingest-to-display latency for high-priority reminders. These are local simulated or
 * real measurements depending on the caller; the report never claims source-side latency.
 */
public final class LatencyRecorder
{
    private final List<Double> samplesMillis = new ArrayList<>();
    private long lostEvents;

    /**
     * Records one high-priority delivery.
     *
     * @param startNanos value of {@link System#nanoTime()} when the bridge payload was received
     * @param endNanos value of {@link System#nanoTime()} after the bubble or badge update
     */
    public synchronized void record(long startNanos, long endNanos)
    {
        samplesMillis.add((endNanos - startNanos) / 1_000_000.0);
    }

    /**
     * Records a high-priority event that never produced a reminder.
     */
    public synchronized void recordLost()
    {
        lostEvents++;
    }

    /**
     * Returns the number of recorded samples.
     *
     * @return sample count
     */
    public synchronized int sampleCount()
    {
        return samplesMillis.size();
    }

    /**
     * Returns the number of lost high-priority events.
     *
     * @return lost count
     */
    public synchronized long lostCount()
    {
        return lostEvents;
    }

    /**
     * Builds a report with nearest-rank percentiles.
     *
     * @return latency report
     */
    public synchronized LatencyReport report()
    {
        List<Double> sorted = new ArrayList<>(samplesMillis);
        Collections.sort(sorted);
        double p50 = percentile(sorted, 50);
        double p95 = percentile(sorted, 95);
        double max = sorted.isEmpty() ? 0.0 : sorted.get(sorted.size() - 1);
        return new LatencyReport(sorted.size(), p50, p95, max, lostEvents);
    }

    private double percentile(List<Double> sorted, double percent)
    {
        if (sorted.isEmpty())
        {
            return 0.0;
        }
        int rank = (int) Math.ceil(percent / 100.0 * sorted.size());
        int index = Math.max(0, Math.min(sorted.size() - 1, rank - 1));
        return sorted.get(index);
    }

    /**
     * Immutable latency summary.
     *
     * @param samples sample count
     * @param p50Millis median
     * @param p95Millis 95th percentile
     * @param maxMillis maximum
     * @param lostCount lost high-priority events
     */
    public record LatencyReport(int samples, double p50Millis, double p95Millis, double maxMillis, long lostCount)
    {
        /**
         * Returns a compact text report.
         *
         * @return summary
         */
        public String summary()
        {
            return String.format(java.util.Locale.ROOT,
                    "样本 %d，P50 %.0f ms，P95 %.0f ms，最大 %.0f ms，漏报 %d",
                    samples, p50Millis, p95Millis, maxMillis, lostCount);
        }
    }
}
