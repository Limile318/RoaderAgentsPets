package com.roaderagent.app;

import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.role.ReplyEventAnchor;
import com.roaderagent.core.role.ReplyEventFacts;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Optional;

/**
 * Optional, bounded single-record extraction used only to add a topic or stage to an already
 * bound event. No provider is enabled by default: the architecture requires a source capability
 * to be verified on a real target version first. A source that is enabled must complete within
 * the 200 ms local budget and may consume at most one complete record and 32 KiB in total.
 */
public final class ReplyContextExtractor
{
    /** Total local extraction budget from reply-chain entry. */
    public static final long MAX_EXTRACTION_MILLIS = 200;
    /** Maximum bytes any authorized log read may consume for one event. */
    public static final int MAX_LOG_BYTES = 32 * 1024;
    /** Fixed source labels for test-mode diagnostics. */
    public static final String SOURCE_EVENT_FIELD = "事件字段";
    public static final String SOURCE_SINGLE_RECORD = "单条提取";
    public static final String SOURCE_BASE = "基础事件";
    public static final String SOURCE_LOCAL = "本地预设";

    /**
     * A verified source provider. Implementations must be local, read-only and bound to the
     * authorized source instance; they receive only a local anchor and never a model key.
     */
    public interface Provider
    {
        /**
         * Indicates whether this provider can read the anchored event.
         *
         * @param anchor local anchor
         * @param budget remaining local budget
         * @return true when verified and enabled for this source
         */
        boolean supports(ReplyEventAnchor anchor, Budget budget);

        /**
         * Extracts optional whitelisted facts. Must stop at the budget deadline.
         *
         * @param anchor local anchor
         * @param budget local budget
         * @return optional labels or empty when the record is missing, ambiguous or over budget
         */
        Optional<ReplyEventFacts> extract(ReplyEventAnchor anchor, Budget budget);
    }

    /**
     * One extraction result with a fixed source category and a safe degradation reason.
     *
     * @param facts extracted optional labels, null when nothing was used
     * @param source fixed source category
     * @param reason fixed reason, empty on success
     * @param elapsedMillis local cost
     */
    public record Result(ReplyEventFacts facts, String source, String reason, long elapsedMillis)
    {
        public static Result none(String reason)
        {
            return new Result(null, SOURCE_BASE, reason, 0);
        }
    }

    /** Remaining local extraction budget, shared by the extraction and its reads. */
    public static final class Budget
    {
        private final long deadlineNanos;
        private int bytesConsumed;

        public Budget(long deadlineNanos)
        {
            this.deadlineNanos = deadlineNanos;
        }

        public boolean expired()
        {
            return System.nanoTime() >= deadlineNanos;
        }

        public long remainingMillis()
        {
            return Math.max(0, (deadlineNanos - System.nanoTime()) / 1_000_000L);
        }

        /**
         * Accounts bytes before a read. A read that would exceed 32 KiB is rejected.
         *
         * @param bytes bytes about to be consumed
         * @return true when allowed
         */
        public boolean consume(int bytes)
        {
            if (bytes < 0 || bytesConsumed + bytes > MAX_LOG_BYTES || expired())
            {
                return false;
            }
            bytesConsumed += bytes;
            return true;
        }

        public int bytesConsumed()
        {
            return bytesConsumed;
        }
    }

    private final List<Provider> providers;

    /**
     * Creates an extractor. Production uses an empty provider list until a real capability is
     * verified; tests can inject one.
     *
     * @param providers verified providers
     */
    public ReplyContextExtractor(List<Provider> providers)
    {
        this.providers = providers == null ? List.of() : List.copyOf(providers);
    }

    /**
     * Returns the production extractor with no unverified capability enabled.
     *
     * @return extractor with no providers
     */
    public static ReplyContextExtractor none()
    {
        return new ReplyContextExtractor(List.of());
    }

    /**
     * Runs one bounded extraction. This method runs on a worker thread and never throws.
     *
     * @param anchor local anchor
     * @param kind event kind
     * @param nowNanos start time
     * @return result with a fixed source category
     */
    public Result extract(ReplyEventAnchor anchor, EventKind kind, long nowNanos)
    {
        long start = nowNanos;
        try
        {
            if (anchor == null || !anchor.hasRecordIdentity())
            {
                return Result.none("缺少可核验的事件身份");
            }
            if (!isEligible(kind))
            {
                return Result.none("事件类别无需补读");
            }
            Budget budget = new Budget(start + MAX_EXTRACTION_MILLIS * 1_000_000L);
            for (Provider provider : providers)
            {
                if (budget.expired())
                {
                    break;
                }
                if (!provider.supports(anchor, budget))
                {
                    continue;
                }
                Optional<ReplyEventFacts> facts = provider.extract(anchor, budget);
                long elapsed = Math.max(0, (System.nanoTime() - start) / 1_000_000L);
                if (elapsed > MAX_EXTRACTION_MILLIS)
                {
                    return new Result(null, SOURCE_BASE, "单条取数超过 200 ms", elapsed);
                }
                if (facts != null && facts.isPresent())
                {
                    return new Result(facts.get(), SOURCE_SINGLE_RECORD, "", elapsed);
                }
                return new Result(null, SOURCE_BASE, "单条记录不完整或无法安全归类", elapsed);
            }
            return new Result(null, SOURCE_BASE, "来源无可验证的单条读取能力",
                    Math.max(0, (System.nanoTime() - start) / 1_000_000L));
        }
        catch (RuntimeException exception)
        {
            return new Result(null, SOURCE_BASE, "单条取数失败",
                    Math.max(0, (System.nanoTime() - start) / 1_000_000L));
        }
    }

    private boolean isEligible(EventKind kind)
    {
        return kind == EventKind.TURN_STOPPED || kind == EventKind.TASK_COMPLETED
                || kind == EventKind.ERROR || kind == EventKind.EXECUTION_FAILED
                || kind == EventKind.PROGRESS;
    }

    /**
     * Reads at most one complete newline-terminated record from a known offset. Rotation,
     * truncation and a record longer than the remaining byte budget are rejected.
     *
     * @param file authorized regular file inside its canonical root
     * @param offset known record offset
     * @param budget shared budget
     * @return complete record bytes, empty when incomplete or over budget
     */
    public static Optional<byte[]> readSingleRecord(Path file, long offset, Budget budget)
    {
        if (file == null || offset < 0 || budget == null || budget.expired())
        {
            return Optional.empty();
        }
        try
        {
            if (!Files.isRegularFile(file) || Files.size(file) <= offset)
            {
                return Optional.empty();
            }
            int allowance = MAX_LOG_BYTES - budget.bytesConsumed();
            if (allowance <= 0)
            {
                return Optional.empty();
            }
            byte[] buffer = new byte[allowance];
            int read;
            try (InputStream input = Files.newInputStream(file, StandardOpenOption.READ))
            {
                long skipped = input.skip(offset);
                if (skipped != offset)
                {
                    return Optional.empty();
                }
                read = input.read(buffer);
            }
            if (read <= 0)
            {
                return Optional.empty();
            }
            for (int index = 0; index < read; index++)
            {
                if (buffer[index] == '\n')
                {
                    if (!budget.consume(index + 1))
                    {
                        return Optional.empty();
                    }
                    byte[] record = new byte[index + 1];
                    System.arraycopy(buffer, 0, record, 0, index + 1);
                    return Optional.of(record);
                }
            }
            return Optional.empty();
        }
        catch (IOException exception)
        {
            return Optional.empty();
        }
    }
}
