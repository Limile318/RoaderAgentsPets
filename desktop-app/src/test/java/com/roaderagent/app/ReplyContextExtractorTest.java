package com.roaderagent.app;

import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.role.ReplyEventAnchor;
import com.roaderagent.core.role.ReplyEventFacts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Bounded local extraction: one complete record, 32 KiB, 200 ms and never a guessed identity.
 */
class ReplyContextExtractorTest
{
    @TempDir
    Path temporary;

    private ReplyEventAnchor anchor(String turnId)
    {
        return new ReplyEventAnchor("conn", "workspace", "session", turnId, null,
                "src|event", EventKind.TURN_STOPPED, "Codex", "gen-1");
    }

    @Test
    void verifiedProviderAddsOnlyOptionalTopicToTheBoundEvent()
    {
        ReplyContextExtractor.Provider provider = new ReplyContextExtractor.Provider()
        {
            @Override
            public boolean supports(ReplyEventAnchor anchor, ReplyContextExtractor.Budget budget)
            {
                return true;
            }

            @Override
            public Optional<ReplyEventFacts> extract(ReplyEventAnchor anchor,
                    ReplyContextExtractor.Budget budget)
            {
                return Optional.of(new ReplyEventFacts(null, null, null, null, null, "test",
                        "ended"));
            }
        };
        ReplyContextExtractor extractor = new ReplyContextExtractor(List.of(provider));
        ReplyContextExtractor.Result result = extractor.extract(anchor("turn-1"),
                EventKind.TURN_STOPPED, System.nanoTime());
        assertEquals(ReplyContextExtractor.SOURCE_SINGLE_RECORD, result.source());
        assertNotNull(result.facts());
        assertEquals(ReplyEventFacts.Topic.TEST.label(), result.facts().topic());
        assertNull(result.facts().agent());
    }

    @Test
    void slowProviderIsDiscardedAfterTwoHundredMilliseconds()
    {
        ReplyContextExtractor.Provider provider = new ReplyContextExtractor.Provider()
        {
            @Override
            public boolean supports(ReplyEventAnchor anchor, ReplyContextExtractor.Budget budget)
            {
                return true;
            }

            @Override
            public Optional<ReplyEventFacts> extract(ReplyEventAnchor anchor,
                    ReplyContextExtractor.Budget budget)
            {
                try
                {
                    Thread.sleep(260);
                }
                catch (InterruptedException exception)
                {
                    Thread.currentThread().interrupt();
                }
                return Optional.of(new ReplyEventFacts(null, null, null, null, null, "test",
                        null));
            }
        };
        ReplyContextExtractor extractor = new ReplyContextExtractor(List.of(provider));
        ReplyContextExtractor.Result result = extractor.extract(anchor("turn-2"),
                EventKind.TURN_STOPPED, System.nanoTime());
        assertNull(result.facts());
        assertEquals(ReplyContextExtractor.SOURCE_BASE, result.source());
        assertTrue(result.reason().contains("200"));
    }

    @Test
    void missingRequestOrTurnIdentityUsesEventFieldsOnly()
    {
        ReplyContextExtractor.Provider provider = new ReplyContextExtractor.Provider()
        {
            @Override
            public boolean supports(ReplyEventAnchor anchor, ReplyContextExtractor.Budget budget)
            {
                return true;
            }

            @Override
            public Optional<ReplyEventFacts> extract(ReplyEventAnchor anchor,
                    ReplyContextExtractor.Budget budget)
            {
                return Optional.of(new ReplyEventFacts(null, null, null, null, null, "test",
                        null));
            }
        };
        ReplyContextExtractor extractor = new ReplyContextExtractor(List.of(provider));
        ReplyContextExtractor.Result result = extractor.extract(anchor(null),
                EventKind.TURN_STOPPED, System.nanoTime());
        assertNull(result.facts());
        assertEquals(ReplyContextExtractor.SOURCE_BASE, result.source());
    }

    @Test
    void readerConsumesOneCompleteRecordAndRejectsOversizedRecords() throws Exception
    {
        Path log = temporary.resolve("turn.log");
        Files.writeString(log, "first record\u001f\nsecond record\n", StandardCharsets.UTF_8);
        ReplyContextExtractor.Budget budget = new ReplyContextExtractor.Budget(
                System.nanoTime() + 1_000_000_000L);
        Optional<byte[]> first = ReplyContextExtractor.readSingleRecord(log, 0, budget);
        assertTrue(first.isPresent());
        assertEquals("first record\u001f\n", new String(first.get(), StandardCharsets.UTF_8));
        assertTrue(budget.bytesConsumed() <= ReplyContextExtractor.MAX_LOG_BYTES);

        StringBuilder huge = new StringBuilder();
        for (int index = 0; index < ReplyContextExtractor.MAX_LOG_BYTES + 10; index++)
        {
            huge.append('x');
        }
        Path oversized = temporary.resolve("huge.log");
        Files.writeString(oversized, huge.toString(), StandardCharsets.UTF_8);
        ReplyContextExtractor.Budget second = new ReplyContextExtractor.Budget(
                System.nanoTime() + 1_000_000_000L);
        assertTrue(ReplyContextExtractor.readSingleRecord(oversized, 0, second).isEmpty());
    }
}
