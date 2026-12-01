package com.roaderagent.app;

import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.role.ModelReplyClient;
import com.roaderagent.core.role.ReplyComposer;
import com.roaderagent.core.role.ReplyFilterRules;
import com.roaderagent.core.role.ReplyLimits;
import com.roaderagent.core.role.ReplyReason;
import com.roaderagent.core.role.ReplyStatus;
import com.roaderagent.core.role.ReplyEventAnchor;
import com.roaderagent.core.role.ReplyEventFacts;
import com.roaderagent.core.role.RoleCard;
import com.roaderagent.core.settings.ModelReplySettings;

import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Bounded asynchronous role-line generation and connection probing. All requests capture an
 * immutable configuration before leaving the FX thread, so later settings edits cannot change
 * an in-flight request. DPAPI decryption, HTTP and validation run on worker threads. The class
 * never displays anything by itself and its diagnostics contain only fixed categories.
 */
public final class AsyncRoleLineService implements AutoCloseable
{
    /**
     * Immutable request parameters captured on the FX thread.
     *
     * @param configGeneration configuration generation at capture time
     * @param roleVersion active role-card generation at capture time
     * @param enabled whether model replies were enabled
     * @param endpoint endpoint
     * @param model model id
     * @param credentialRef DPAPI reference
     * @param credentialEndpoint endpoint the credential was bound to
     * @param limits output limits
     * @param rules editable rules
     * @param card role card copy
     * @param state normalized state enum
     */
    public record RequestConfig(
            long configGeneration,
            long roleVersion,
            boolean enabled,
            String endpoint,
            String model,
            String credentialRef,
            String credentialEndpoint,
            ReplyLimits limits,
            ReplyFilterRules rules,
            RoleCard card,
            String state,
            ReplyEventAnchor anchor,
            ReplyEventFacts facts,
            boolean enhancementEnabled)
    {
        public RequestConfig
        {
            limits = limits == null ? ReplyLimits.defaults() : limits;
            rules = rules == null ? ReplyFilterRules.defaults() : rules;
            card = card == null ? RoleCard.neutral() : card;
        }

        /**
         * Compatibility constructor for callers without event-context enhancement.
         *
         * @param configGeneration configuration generation
         * @param roleVersion role-card generation
         * @param enabled whether model replies are enabled
         * @param endpoint endpoint
         * @param model model id
         * @param credentialRef DPAPI reference
         * @param credentialEndpoint bound endpoint
         * @param limits output limits
         * @param rules editable rules
         * @param card role card
         * @param state event state
         */
        public RequestConfig(long configGeneration, long roleVersion, boolean enabled,
                String endpoint, String model, String credentialRef, String credentialEndpoint,
                ReplyLimits limits, ReplyFilterRules rules, RoleCard card, String state)
        {
            this(configGeneration, roleVersion, enabled, endpoint, model, credentialRef,
                    credentialEndpoint, limits, rules, card, state, null, null, false);
        }
    }

    /**
     * Generation outcome.
     *
     * @param token display token
     * @param status safe processing status
     * @param selection accepted model wording, null when not accepted
     * @param reason safe reason category
     * @param completedAtNanos monotonic time when the full result was validated
     * @param latencyMillis request duration
     * @param facts facts allowed to leave, null on pre-send failure
     * @param inputTokens input tokens reported by the provider, 0 when absent
     * @param outputTokens output tokens reported by the provider, 0 when absent
     * @param usageSource usage source label
     * @param wordingSource event-field, single-record or local source category
     */
    public record Outcome(long token, ReplyStatus status, ReplyComposer.Selection selection,
            ReplyReason reason, long completedAtNanos, long latencyMillis,
            ReplyEventFacts facts, int inputTokens, int outputTokens, String usageSource,
            String wordingSource)
    {
        /**
         * Compatibility constructor.
         *
         * @param token display token
         * @param status status
         * @param selection selection
         * @param reason reason
         * @param completedAtNanos completion time
         * @param latencyMillis latency
         */
        public Outcome(long token, ReplyStatus status, ReplyComposer.Selection selection,
                ReplyReason reason, long completedAtNanos, long latencyMillis)
        {
            this(token, status, selection, reason, completedAtNanos, latencyMillis, null, 0, 0,
                    "未提供", ReplyContextExtractor.SOURCE_LOCAL);
        }

        /**
         * Returns the safe diagnosis for the diagnostic area.
         *
         * @return diagnosis
         */
        public com.roaderagent.core.role.ReplyDiagnosis diagnosis()
        {
            return new com.roaderagent.core.role.ReplyDiagnosis(status, reason);
        }

        /**
         * Returns the fixed source and usage label for test mode.
         *
         * @return safe label
         */
        public String detailLabel()
        {
            StringBuilder builder = new StringBuilder(wordingSource == null
                    ? ReplyContextExtractor.SOURCE_LOCAL : wordingSource);
            if (facts != null && !facts.optionalContext().isBlank())
            {
                builder.append(" · ").append(facts.optionalContext()
                        .replace("\r", "").replace("\n", " / "));
            }
            if (inputTokens > 0 || outputTokens > 0)
            {
                builder.append(" · 输入 ").append(inputTokens)
                        .append(" / 输出 ").append(outputTokens)
                        .append("（").append(usageSource).append("）");
            }
            else if (!"已过滤".equals(status.label()))
            {
                builder.append(" · token ").append(usageSource);
            }
            return builder.toString();
        }
    }

    /**
     * Probe outcome carrying the configuration generation it belongs to.
     *
     * @param generation configuration generation
     * @param status fixed probe category
     * @param latencyMillis duration
     */
    public record ProbeOutcome(long generation, ModelReplyClient.ProbeStatus status,
            long latencyMillis)
    {
    }

    /**
     * Worker callback, always invoked off the FX thread.
     */
    public interface Callback
    {
        void onOutcome(Outcome outcome);
    }

    private static final int QUEUE_CAPACITY = 16;
    private static final int MAX_DEDUPE = 1024;

    private final CredentialStore credentials;
    private final ModelReplyClient client;
    private final ModelReplyClient probeClient;
    private final ReplyContextExtractor extractor;
    private final ThreadPoolExecutor generator;
    private final ThreadPoolExecutor prober;
    private final Set<String> seen = new LinkedHashSet<>();
    private final Map<Long, Future<?>> running = new ConcurrentHashMap<>();
    private final AtomicBoolean probeInFlight = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();

    public AsyncRoleLineService(CredentialStore credentials)
    {
        this(credentials, new ModelReplyClient(), new ModelReplyClient(Duration.ofSeconds(8), false),
                ReplyContextExtractor.none());
    }

    public AsyncRoleLineService(CredentialStore credentials, ModelReplyClient client,
            ModelReplyClient probeClient)
    {
        this(credentials, client, probeClient, ReplyContextExtractor.none());
    }

    public AsyncRoleLineService(CredentialStore credentials, ModelReplyClient client,
            ModelReplyClient probeClient, ReplyContextExtractor extractor)
    {
        this.credentials = credentials;
        this.client = client;
        this.probeClient = probeClient;
        this.extractor = extractor == null ? ReplyContextExtractor.none() : extractor;
        this.generator = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(QUEUE_CAPACITY),
                runnable ->
                {
                    Thread thread = new Thread(runnable, "roaderagent-model-reply");
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.AbortPolicy());
        this.prober = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(4),
                runnable ->
                {
                    Thread thread = new Thread(runnable, "roaderagent-model-probe");
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.AbortPolicy());
    }

    /**
     * Requests one model role line.
     *
     * @param token display token
     * @param dedupeKey stable event key, called at most once automatically
     * @param kind event kind
     * @param config immutable captured configuration
     * @param callback worker-thread callback
     */
    public void request(long token, String dedupeKey, EventKind kind, RequestConfig config,
            Callback callback)
    {
        if (closed.get())
        {
            callback.onOutcome(new Outcome(token, ReplyStatus.SKIPPED, null, ReplyReason.CONFIG,
                    System.nanoTime(), 0));
            return;
        }
        if (config == null || !config.enabled())
        {
            callback.onOutcome(new Outcome(token, ReplyStatus.SKIPPED, null,
                    ReplyReason.DISABLED, System.nanoTime(), 0));
            return;
        }
        if (dedupeKey == null || !markSeen(dedupeKey))
        {
            callback.onOutcome(new Outcome(token, ReplyStatus.SKIPPED, null,
                    ReplyReason.DUPLICATE, System.nanoTime(), 0));
            return;
        }
        if (config.credentialRef() == null || config.credentialRef().isBlank())
        {
            callback.onOutcome(new Outcome(token, ReplyStatus.SKIPPED, null, ReplyReason.CONFIG,
                    System.nanoTime(), 0));
            return;
        }
        try
        {
            synchronized (running)
            {
                Future<?> future = generator.submit(() -> runRequest(token, kind, config, callback));
                running.put(token, future);
            }
        }
        catch (RejectedExecutionException exception)
        {
            callback.onOutcome(new Outcome(token, ReplyStatus.FALLBACK, null,
                    ReplyReason.QUEUE_FULL, System.nanoTime(), 0));
        }
    }

    private void runRequest(long token, EventKind kind, RequestConfig config, Callback callback)
    {
        long start = System.nanoTime();
        Outcome outcome;
        try
        {
            if (config.credentialEndpoint() != null
                    && !config.credentialEndpoint().equals(config.endpoint()))
            {
                outcome = new Outcome(token, ReplyStatus.SKIPPED, null, ReplyReason.CONFIG,
                        System.nanoTime(), 0);
            }
            else
            {
                String apiKey = credentials.load(config.credentialRef());
                if (apiKey == null)
                {
                    outcome = new Outcome(token, ReplyStatus.SKIPPED, null, ReplyReason.CONFIG,
                            System.nanoTime(), 0);
                }
                else
                {
                    ModelReplySettings model = new ModelReplySettings();
                    model.enabled = true;
                    model.endpoint = config.endpoint();
                    model.model = config.model();
                    ReplyEventFacts facts = config.facts();
                    String wordingSource = ReplyContextExtractor.SOURCE_EVENT_FIELD;
                    if (config.enhancementEnabled() && facts != null)
                    {
                        ReplyContextExtractor.Result extraction = extractor.extract(
                                config.anchor(), kind, start);
                        if (extraction.facts() != null)
                        {
                            facts = facts.withOptional(extraction.facts());
                            wordingSource = extraction.source();
                        }
                        else
                        {
                            wordingSource = ReplyContextExtractor.SOURCE_EVENT_FIELD;
                        }
                    }
                    else if (facts == null)
                    {
                        wordingSource = ReplyContextExtractor.SOURCE_BASE;
                    }
                    ModelReplyClient.Result result = client.complete(model, apiKey, config.card(),
                            kind, config.state(), config.limits(), facts);
                    long completedAt = System.nanoTime();
                    outcome = mapResult(token, kind, result, config, completedAt, elapsed(start),
                            facts, wordingSource);
                }
            }
        }
        catch (RuntimeException exception)
        {
            outcome = new Outcome(token, ReplyStatus.FALLBACK, null, ReplyReason.NETWORK,
                    System.nanoTime(), elapsed(start));
        }
        finally
        {
            synchronized (running)
            {
                running.remove(token);
            }
        }
        callback.onOutcome(outcome);
    }

    private Outcome mapResult(long token, EventKind kind, ModelReplyClient.Result result,
            RequestConfig config, long completedAtNanos, long latencyMillis,
            ReplyEventFacts facts, String wordingSource)
    {
        int input = result.inputTokens();
        int output = result.outputTokens();
        String usage = result.usageSource();
        if (result.isOk())
        {
            ReplyComposer.Attempt attempt = ReplyComposer.tryModel(result.text(),
                    com.roaderagent.core.role.RoleEventCategory.fromEventKind(kind),
                    config.card(), config.rules(), config.limits());
            if (attempt.accepted())
            {
                return new Outcome(token, ReplyStatus.ACCEPTED, attempt.selection(),
                        ReplyReason.NONE, completedAtNanos, latencyMillis, facts, input, output,
                        usage, wordingSource);
            }
            return new Outcome(token, ReplyStatus.FILTERED, null,
                    ReplyReason.fromValidation(attempt.reason()), completedAtNanos, latencyMillis,
                    facts, input, output, usage, wordingSource);
        }
        return switch (result.status())
        {
            case AUTH -> new Outcome(token, ReplyStatus.FALLBACK, null, ReplyReason.AUTH,
                    completedAtNanos, latencyMillis, facts, input, output, usage, wordingSource);
            case RATE_LIMIT -> new Outcome(token, ReplyStatus.FALLBACK, null,
                    ReplyReason.RATE_LIMIT, completedAtNanos, latencyMillis, facts, input, output,
                    usage, wordingSource);
            case TIMEOUT -> new Outcome(token, ReplyStatus.FALLBACK, null, ReplyReason.TIMEOUT,
                    completedAtNanos, latencyMillis, facts, input, output, usage, wordingSource);
            case NETWORK -> new Outcome(token, ReplyStatus.FALLBACK, null, ReplyReason.NETWORK,
                    completedAtNanos, latencyMillis, facts, input, output, usage, wordingSource);
            case FORMAT -> new Outcome(token, ReplyStatus.FILTERED, null,
                    ReplyReason.INVALID_FORMAT, completedAtNanos, latencyMillis, facts, input,
                    output, usage, wordingSource);
            case BUDGET_UNVERIFIED -> new Outcome(token, ReplyStatus.SKIPPED, null,
                    ReplyReason.BUDGET_UNVERIFIED, completedAtNanos, latencyMillis, facts, input,
                    output, usage, wordingSource);
            case INVALID_CONFIG -> new Outcome(token, ReplyStatus.SKIPPED, null,
                    result.detail() != null && result.detail().contains("480")
                            ? ReplyReason.CONTEXT_BUDGET : ReplyReason.CONFIG,
                    completedAtNanos, latencyMillis, facts, input, output, usage, wordingSource);
            case DISABLED -> new Outcome(token, ReplyStatus.SKIPPED, null,
                    ReplyReason.DISABLED, completedAtNanos, latencyMillis, facts, input, output,
                    usage, wordingSource);
            default -> new Outcome(token, ReplyStatus.FALLBACK, null, ReplyReason.NETWORK,
                    completedAtNanos, latencyMillis, facts, input, output, usage, wordingSource);
        };
    }

    /**
     * Starts at most one in-flight probe for the current configuration. The probe uses the saved
     * endpoint, model and credential and never resends the original event.
     *
     * @param generation configuration generation
     * @param model saved model settings
     * @param credentialRef saved DPAPI reference
     * @param callback worker-thread callback
     * @return true when a probe was started
     */
    public boolean probe(long generation, ModelReplySettings model, String credentialRef,
            Consumer<ProbeOutcome> callback)
    {
        if (closed.get() || !probeInFlight.compareAndSet(false, true))
        {
            return false;
        }
        try
        {
            String capturedEndpoint = model == null ? null : model.endpoint;
            String capturedModel = model == null ? null : model.model;
            String capturedCredentialEndpoint = model == null ? null : model.credentialEndpoint;
            prober.execute(() ->
            {
                try
                {
                    ModelReplyClient.ProbeResult result;
                    if (credentialRef == null || credentialRef.isBlank())
                    {
                        result = new ModelReplyClient.ProbeResult(
                                ModelReplyClient.ProbeStatus.CONFIG, 0);
                    }
                    else if (capturedEndpoint == null || capturedModel == null
                            || capturedModel.isBlank()
                            || (capturedCredentialEndpoint != null
                            && !capturedCredentialEndpoint.equals(capturedEndpoint)))
                    {
                        result = new ModelReplyClient.ProbeResult(
                                ModelReplyClient.ProbeStatus.CONFIG, 0);
                    }
                    else
                    {
                        String apiKey = credentials.load(credentialRef);
                        if (apiKey == null)
                        {
                            result = new ModelReplyClient.ProbeResult(
                                    ModelReplyClient.ProbeStatus.CONFIG, 0);
                        }
                        else
                        {
                            ModelReplySettings probeSettings = new ModelReplySettings();
                            probeSettings.enabled = true;
                            probeSettings.endpoint = capturedEndpoint;
                            probeSettings.model = capturedModel;
                            result = probeClient.probe(probeSettings, apiKey);
                        }
                    }
                    callback.accept(new ProbeOutcome(generation, result.status(),
                            result.latencyMillis()));
                }
                catch (RuntimeException exception)
                {
                    callback.accept(new ProbeOutcome(generation,
                            ModelReplyClient.ProbeStatus.NETWORK, 0));
                }
                finally
                {
                    probeInFlight.set(false);
                }
            });
            return true;
        }
        catch (RejectedExecutionException exception)
        {
            probeInFlight.set(false);
            return false;
        }
    }

    /**
     * Cancels one queued or running request and rejects its late callback at the coordinator.
     *
     * @param token display token
     */
    public void cancel(long token)
    {
        Future<?> future = running.remove(token);
        if (future != null)
        {
            future.cancel(true);
        }
    }

    /**
     * Indicates whether a probe is currently running for any generation.
     *
     * @return true when probing
     */
    public boolean isProbeInFlight()
    {
        return probeInFlight.get();
    }

    private boolean markSeen(String key)
    {
        synchronized (seen)
        {
            if (!seen.add(key))
            {
                return false;
            }
            while (seen.size() > MAX_DEDUPE)
            {
                Iterator<String> iterator = seen.iterator();
                if (iterator.hasNext())
                {
                    iterator.next();
                    iterator.remove();
                }
            }
            return true;
        }
    }

    private long elapsed(long startNanos)
    {
        return Math.max(0, (System.nanoTime() - startNanos) / 1_000_000L);
    }

    @Override
    public void close()
    {
        if (!closed.compareAndSet(false, true))
        {
            return;
        }
        generator.shutdownNow();
        prober.shutdownNow();
        running.clear();
    }
}
