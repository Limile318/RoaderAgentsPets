package com.roaderagent.core.engine;

import com.roaderagent.core.alert.Alert;
import com.roaderagent.core.alert.AlertEngine;
import com.roaderagent.core.alert.AlertPlan;
import com.roaderagent.core.alert.AlertSettings;
import com.roaderagent.core.domain.AccessState;
import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.AgentSnapshot;
import com.roaderagent.core.domain.AgentStatus;
import com.roaderagent.core.domain.ConnectionState;
import com.roaderagent.core.domain.ContextInfo;
import com.roaderagent.core.domain.DiscoveryInfo;
import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.domain.Freshness;
import com.roaderagent.core.domain.ProcessState;
import com.roaderagent.core.domain.EventRecord;
import com.roaderagent.core.domain.InboundEvent;
import com.roaderagent.core.domain.ModelInfo;
import com.roaderagent.core.domain.PendingRecord;
import com.roaderagent.core.domain.PendingStatus;
import com.roaderagent.core.domain.QuotaWindow;
import com.roaderagent.core.domain.SessionActivity;
import com.roaderagent.core.domain.SessionKey;
import com.roaderagent.core.domain.SessionRecord;
import com.roaderagent.core.domain.SessionSnapshot;
import com.roaderagent.core.domain.TaskOutcome;
import com.roaderagent.core.role.RoleCard;
import com.roaderagent.core.role.RoleLineService;
import com.roaderagent.core.store.IngestCommit;
import com.roaderagent.core.store.RoaderStore;
import com.roaderagent.core.store.StoreSnapshot;
import com.roaderagent.core.util.Ids;
import com.roaderagent.core.util.TextSanitizer;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Single-writer session core. It owns deduplication, ordering, pending lifecycle, metrics and
 * snapshot assembly. The panel, bubble and renderer all read the same committed facts.
 */
public final class SessionEngine
{
    private final RoaderStore store;
    private final Clock clock;
    private final EngineConfig config;
    private final AlertEngine alertEngine = new AlertEngine();
    private final RoleLineService roleLineService = new RoleLineService();
    private final Map<String, SessionRecord> sessions = new LinkedHashMap<>();
    private final Map<String, PendingRecord> pendings = new LinkedHashMap<>();
    private final Map<String, Deque<EventRecord>> recentEvents = new HashMap<>();
    private final Set<String> dedupKeys = new java.util.LinkedHashSet<>();
    // Agent-level presence evidence is independent of any single session. It only proves that
    // the agent is in the background; it never proves execution.
    private final Map<AgentKind, Instant> sourcePresence = new HashMap<>();
    private final Map<AgentKind, Instant> processPresence = new HashMap<>();
    // Authoritative idle confirmation from a source that exposes a complete active list.
    private final Set<AgentKind> sourceIdle = new HashSet<>();
    private RoleCard activeCard = RoleCard.neutral();

    /**
     * Creates the engine and restores persisted facts.
     *
     * @param store storage
     * @param clock clock used for receive times
     * @param config retention configuration
     */
    public SessionEngine(RoaderStore store, Clock clock, EngineConfig config)
    {
        this.store = store;
        this.clock = clock;
        this.config = config;
        restore();
    }

    private void restore()
    {
        StoreSnapshot snapshot = store.loadSnapshot(config.recentEventsPerSession());
        for (SessionRecord session : snapshot.sessions())
        {
            sessions.put(session.getKey().storageKey(), session);
        }
        for (PendingRecord pending : snapshot.pendings())
        {
            pendings.put(pending.getRequestKey(), pending);
        }
        List<Map.Entry<String, Instant>> dedupEntries = new ArrayList<>(snapshot.dedupKeys().entrySet());
        dedupEntries.sort(Map.Entry.comparingByValue());
        int dedupStart = Math.max(0, dedupEntries.size() - config.maxDedupKeys());
        for (int index = dedupStart; index < dedupEntries.size(); index++)
        {
            dedupKeys.add(dedupEntries.get(index).getKey());
        }
        snapshot.recentEvents().forEach((key, events) ->
        {
            Deque<EventRecord> deque = new ArrayDeque<>(events);
            recentEvents.put(key, deque);
        });
        String activeCardId = snapshot.settings().activeRoleCardId;
        snapshot.roleCards().stream()
                .filter(card -> card.id.equals(activeCardId))
                .findFirst()
                .ifPresent(card -> activeCard = card);

        Instant now = clock.instant();
        List<PendingRecord> downgraded = new ArrayList<>();
        for (PendingRecord pending : pendings.values())
        {
            if (pending.getStatus() == PendingStatus.ACTIVE)
            {
                PendingRecord copy = pending.copy();
                copy.setStatus(PendingStatus.UNVERIFIED);
                copy.setBubbleCollapsed(true);
                copy.setUpdatedAt(now);
                copy.setResolutionNote("应用重启，尚未重新确认；不会作为新提醒重弹");
                pendings.put(copy.getRequestKey(), copy);
                downgraded.add(copy);
            }
        }
        List<SessionRecord> staleSessions = new ArrayList<>();
        for (SessionRecord session : sessions.values())
        {
            // Execution evidence is process-local. A restart restores history and dedup but
            // never the previous run's counts.
            if (session.isExecutionTrusted() || session.getExecutionEvidenceAt() != null)
            {
                SessionRecord cleared = session.copy();
                cleared.setExecutionTrusted(false);
                cleared.setExecutionEvidenceAt(null);
                sessions.put(cleared.getKey().storageKey(), cleared);
                store.saveSession(cleared);
                session = cleared;
            }
            if (session.getConnectionState() == ConnectionState.CONNECTED)
            {
                SessionRecord copy = session.copy();
                copy.setConnectionState(ConnectionState.STALE);
                copy.setConnectionUpdatedAt(now);
                copy.setConnectionNote("应用重启，等待新的来源事件；静默不代表任务结束");
                DiscoveryInfo discovery = copy.getDiscovery() == null
                        ? new DiscoveryInfo() : copy.getDiscovery().copy();
                discovery.accessState = AccessState.AWAITING_VERIFICATION;
                if (discovery.lastTrustedAt != null)
                {
                    discovery.freshness = Freshness.STALE;
                }
                copy.setDiscovery(discovery);
                sessions.put(copy.getKey().storageKey(), copy);
                staleSessions.add(copy);
            }
        }
        if (!downgraded.isEmpty())
        {
            store.savePendings(downgraded);
        }
        for (SessionRecord session : staleSessions)
        {
            store.saveSession(session);
        }
    }

    /**
     * Ingests one validated event.
     *
     * @param event inbound event
     * @param settings alert settings
     * @param fullscreen whether a full-screen foreground app is active
     * @return ingest result
     */
    public synchronized IngestResult ingest(InboundEvent event, AlertSettings settings, boolean fullscreen)
    {
        return ingest(event, settings, fullscreen, false);
    }

    /**
     * Ingests one validated event, optionally without producing a reminder. Authoritative
     * snapshots use quiet ingest so reconnecting or starting the pet never re-pops history.
     *
     * @param event inbound event
     * @param settings alert settings
     * @param fullscreen whether a full-screen foreground app is active
     * @param quiet true to update facts and badges without a bubble
     * @return ingest result
     */
    public synchronized IngestResult ingest(
            InboundEvent event,
            AlertSettings settings,
            boolean fullscreen,
            boolean quiet)
    {
        Instant now = clock.instant();
        SessionKey key = new SessionKey(event.agent(), event.connectorId(), event.nativeSessionId());
        String storageKey = key.storageKey();
        String eventKey = eventKey(event, storageKey);

        if (dedupKeys.contains(eventKey))
        {
            return new IngestResult(IngestResult.Status.DUPLICATE, null, snapshot(key), null, null,
                    "重复投递已忽略");
        }

        SessionRecord existing = sessions.get(storageKey);
        boolean created = existing == null;
        SessionRecord working = created ? SessionRecord.create(key, now) : existing.copy();
        boolean late = isLate(existing, event);
        List<PendingRecord> changedPendings = new ArrayList<>();
        boolean newPending = false;
        PendingRecord changedPending = null;

        if (!late)
        {
            applyIdentity(working, event, now);
            applyMetrics(working, event, now);
            working.setLastEventAt(now);
            working.setLastActivityAt(now);
            working.setLastConnectedAt(now);
            working.setConnectionState(ConnectionState.CONNECTED);
            working.setConnectionUpdatedAt(now);
            working.setConnectionNote(null);
            applyEventDiscovery(working, event.kind(), now);
            if (event.occurredAt() != null
                    && (working.getLastEventOccurredAt() == null
                    || event.occurredAt().isAfter(working.getLastEventOccurredAt())))
            {
                working.setLastEventOccurredAt(event.occurredAt());
            }
            if (event.sequence() != null)
            {
                working.setLastSequence(Math.max(working.getLastSequence(), event.sequence()));
            }
            PendingOutcome pendingOutcome = applyPending(working, event, now);
            newPending = pendingOutcome.newPending;
            changedPending = pendingOutcome.changed;
            changedPendings.addAll(pendingOutcome.changedList);
            List<PendingRecord> downgraded = new ArrayList<>();
            applyActivity(working, event, now, downgraded);
            changedPendings.addAll(downgraded);
        }
        else
        {
            working.setLateCount(working.getLateCount() + 1);
        }

        EventRecord record = new EventRecord(
                eventKey,
                key,
                event.kind(),
                event.occurredAt(),
                now,
                TextSanitizer.singleLine(event.summary(), TextSanitizer.SUMMARY_LIMIT),
                TextSanitizer.singleLine(event.detail(), TextSanitizer.DETAIL_LIMIT),
                event.toolName(),
                event.outcome(),
                event.sourceEventId(),
                event.requestId(),
                event.deliveryId(),
                late,
                event.sequence(),
                event.model());

        Alert alert = null;
        if (!late && !quiet)
        {
            AlertPlan plan = alertEngine.decide(working, event.kind(), eventKey, newPending,
                    settings, fullscreen, now);
            if (plan.priority() != com.roaderagent.core.alert.AlertPriority.NONE)
            {
                String agentLabel = key.agent().displayName();
                String factLine = factLine(agentLabel, event);
                String roleLine = roleLineService.lineFor(activeCard, event.kind(), eventKey,
                        agentLabel, null);
                alert = new Alert(Ids.random("alert"), plan.priority(), key, event.kind(), eventKey,
                        changedPending == null ? null : changedPending.getRequestKey(), roleLine,
                        factLine, agentLabel, null, now, plan.bubbleAllowed(),
                        plan.suppressionReason(), plan.sourceActionRequired(),
                        new com.roaderagent.core.role.ReplyEventFacts(agentLabel,
                                event.kind().name(),
                                com.roaderagent.core.role.ReplyEventFacts.base(key.agent(),
                                        event.kind()).state(),
                                event.actionCategory(), event.questionCategory(),
                                event.topicCategory(), null),
                        new com.roaderagent.core.role.ReplyEventAnchor(key.connectorId(),
                                event.projectPath(), key.nativeSessionId(), event.turnId(),
                                event.requestId(), eventKey, event.kind(), agentLabel, null));
            }
        }

        IngestCommit commit = new IngestCommit(record, working, changedPendings, eventKey, now);
        store.applyIngest(commit);

        dedupKeys.add(eventKey);
        while (dedupKeys.size() > config.maxDedupKeys())
        {
            java.util.Iterator<String> iterator = dedupKeys.iterator();
            if (iterator.hasNext())
            {
                iterator.next();
                iterator.remove();
            }
        }
        sessions.put(storageKey, working);
        for (PendingRecord pending : changedPendings)
        {
            pendings.put(pending.getRequestKey(), pending);
        }
        Deque<EventRecord> deque = recentEvents.computeIfAbsent(storageKey, ignored -> new ArrayDeque<>());
        deque.addFirst(record);
        while (deque.size() > config.recentEventsPerSession())
        {
            deque.removeLast();
        }
        String diagnostic = null;
        if (created)
        {
            diagnostic = "新会话";
        }
        if (late)
        {
            diagnostic = "迟到事件仅保留历史";
        }
        return new IngestResult(late ? IngestResult.Status.LATE : IngestResult.Status.ACCEPTED,
                record, snapshot(key), alert, changedPending, diagnostic);
    }

    private String eventKey(InboundEvent event, String storageKey)
    {
        if (event.sourceEventId() != null && !event.sourceEventId().isBlank())
        {
            return "src|" + storageKey + "|" + event.sourceEventId();
        }
        return "del|" + storageKey + "|" + event.deliveryId();
    }

    private boolean isLate(SessionRecord existing, InboundEvent event)
    {
        if (existing == null)
        {
            return false;
        }
        if (event.sequence() != null && existing.getLastSequence() > 0)
        {
            return event.sequence() <= existing.getLastSequence();
        }
        return event.occurredAt() != null && existing.getLastEventOccurredAt() != null
                && event.occurredAt().isBefore(existing.getLastEventOccurredAt());
    }

    private void applyIdentity(SessionRecord working, InboundEvent event, Instant now)
    {
        if (event.projectName() != null && !event.projectName().isBlank())
        {
            working.setProjectName(event.projectName());
        }
        if (event.projectPath() != null && !event.projectPath().isBlank())
        {
            working.setProjectPath(event.projectPath());
        }
        if (working.getProjectName() == null || working.getProjectName().isBlank())
        {
            working.setProjectName("未命名项目");
        }
        if (event.model() != null && !event.model().isBlank())
        {
            Instant current = working.getModel() == null ? null : working.getModel().updatedAt();
            Instant observed = event.occurredAt() == null ? now : event.occurredAt();
            if (current == null || !observed.isBefore(current))
            {
                working.setModel(new ModelInfo(event.model(), sourceName(event.agent()),
                        now, "来源在事件中提供"));
            }
        }
    }

    private void applyMetrics(SessionRecord working, InboundEvent event, Instant now)
    {
        if (event.context() != null && event.context().hasAnyValue())
        {
            Instant current = working.getContext() == null ? null : working.getContext().updatedAt();
            Instant observed = event.context().updatedAt() == null ? now : event.context().updatedAt();
            if (current == null || !observed.isBefore(current))
            {
                working.setContext(event.context());
            }
        }
        if (event.quotas() != null && !event.quotas().isEmpty())
        {
            working.setQuotas(mergeQuotas(working.getQuotas(), event.quotas()));
        }
    }

    private List<QuotaWindow> mergeQuotas(List<QuotaWindow> existing, List<QuotaWindow> incoming)
    {
        Map<String, QuotaWindow> merged = new LinkedHashMap<>();
        for (QuotaWindow quota : existing)
        {
            merged.put(quotaKey(quota), quota);
        }
        for (QuotaWindow quota : incoming)
        {
            merged.put(quotaKey(quota), quota);
        }
        List<QuotaWindow> result = new ArrayList<>(merged.values());
        if (result.size() > 16)
        {
            result = new ArrayList<>(result.subList(result.size() - 16, result.size()));
        }
        return result;
    }

    private String quotaKey(QuotaWindow quota)
    {
        return quota.accountWindowKey().orElseGet(() -> "unknown|"
                + quota.source() + "|" + quota.windowLabel() + "|" + quota.unit());
    }

    private PendingOutcome applyPending(SessionRecord working, InboundEvent event, Instant now)
    {
        PendingOutcome outcome = new PendingOutcome();
        if (event.kind().isPendingKind())
        {
            String requestKey = requestKey(working.getKey(), event);
            PendingRecord existing = pendings.get(requestKey);
            if (existing == null)
            {
                PendingRecord pending = new PendingRecord(requestKey, working.getKey(), event.kind(),
                        event.requestId(), safeSummary(event), now, now, PendingStatus.ACTIVE,
                        false, false, null, null);
                outcome.newPending = true;
                outcome.changed = pending;
                outcome.changedList.add(pending);
            }
            else if (existing.getStatus() == PendingStatus.ACTIVE
                    || existing.getStatus() == PendingStatus.UNVERIFIED)
            {
                PendingRecord copy = existing.copy();
                copy.setSummary(safeSummary(event));
                copy.setUpdatedAt(now);
                if (copy.getStatus() == PendingStatus.UNVERIFIED)
                {
                    copy.setStatus(PendingStatus.ACTIVE);
                    copy.setResolutionNote("来源重新发送请求，已重新确认");
                    copy.setBubbleCollapsed(true);
                }
                pendings.put(requestKey, copy);
                outcome.changed = copy;
                outcome.changedList.add(copy);
            }
            else
            {
                // Codex PermissionRequest has no tool_use_id, so the correlation key is
                // turn_id + tool_name. The same tool may ask again later in the same turn
                // after an earlier approval. A source re-request after a resolved/withdrawn/
                // expired record is a new active request and must alert again.
                PendingRecord copy = existing.copy();
                copy.setKind(event.kind());
                copy.setRequestId(event.requestId());
                copy.setSummary(safeSummary(event));
                copy.setCreatedAt(now);
                copy.setUpdatedAt(now);
                copy.setStatus(PendingStatus.ACTIVE);
                copy.setRead(false);
                copy.setBubbleCollapsed(false);
                copy.setResolutionNote("来源再次请求；重新计入待处理");
                pendings.put(requestKey, copy);
                outcome.newPending = true;
                outcome.changed = copy;
                outcome.changedList.add(copy);
            }
            return outcome;
        }

        if (event.kind() == EventKind.REQUEST_RESOLVED && event.requestId() != null)
        {
            String requestKey = "req|" + working.getKey().storageKey() + "|" + event.requestId();
            PendingRecord existing = pendings.get(requestKey);
            if (existing != null && (existing.getStatus().isOpen() || existing.getStatus().isUnverified()))
            {
                PendingRecord copy = existing.copy();
                copy.setStatus(resolveStatus(event.resolution()));
                copy.setResolutionNote(resolutionNote(event.resolution()));
                copy.setUpdatedAt(now);
                pendings.put(requestKey, copy);
                outcome.changed = copy;
                outcome.changedList.add(copy);
            }
        }
        else if (event.kind() == EventKind.TURN_STOPPED && event.turnId() != null)
        {
            // A denied or abandoned Codex permission request produces no PostToolUse. When the
            // turn ends without tool-execution evidence, stop presenting it as an active
            // request; keep it as unverified so the user can see that the result is unknown.
            String marker = "|" + event.turnId() + "|";
            for (PendingRecord pending : new ArrayList<>(pendings.values()))
            {
                if (!pending.getSessionKey().equals(working.getKey())
                        || pending.getStatus() != PendingStatus.ACTIVE
                        || pending.getRequestId() == null
                        || !pending.getRequestId().startsWith("codex|")
                        || !pending.getRequestId().contains(marker))
                {
                    continue;
                }
                PendingRecord copy = pending.copy();
                copy.setStatus(PendingStatus.UNVERIFIED);
                copy.setResolutionNote("本轮已结束，但未收到工具执行证据；审批结果未知");
                copy.setUpdatedAt(now);
                pendings.put(copy.getRequestKey(), copy);
                outcome.changed = copy;
                outcome.changedList.add(copy);
            }
        }
        else if (event.requestId() != null
                && (event.kind() == EventKind.PROGRESS || event.kind() == EventKind.TASK_COMPLETED
                || event.kind() == EventKind.ERROR))
        {
            // Codex PermissionRequest lacks tool_use_id; a later PostToolUse for the same
            // turn and tool proves the approved tool ran. This is source evidence that the
            // request is no longer pending. A denied request normally produces no PostToolUse,
            // so it remains pending until the source reports otherwise.
            String requestKey = "req|" + working.getKey().storageKey() + "|" + event.requestId();
            PendingRecord existing = pendings.get(requestKey);
            if (existing != null && (existing.getStatus().isOpen() || existing.getStatus().isUnverified()))
            {
                PendingRecord copy = existing.copy();
                copy.setStatus(PendingStatus.RESOLVED);
                copy.setResolutionNote(event.kind() == EventKind.ERROR
                        ? "来源报告工具已执行但结果失败；审批结果按来源推断"
                        : "来源报告工具已完成；审批结果按来源推断");
                copy.setUpdatedAt(now);
                pendings.put(requestKey, copy);
                outcome.changed = copy;
                outcome.changedList.add(copy);
            }
        }
        return outcome;
    }

    private PendingStatus resolveStatus(String resolution)
    {
        if (resolution == null)
        {
            return PendingStatus.RESOLVED;
        }
        String normalized = resolution.toLowerCase(java.util.Locale.ROOT);
        if (normalized.contains("withdraw") || normalized.contains("cancel"))
        {
            return PendingStatus.WITHDRAWN;
        }
        if (normalized.contains("expire"))
        {
            return PendingStatus.EXPIRED;
        }
        return PendingStatus.RESOLVED;
    }

    private String resolutionNote(String resolution)
    {
        if (resolution == null)
        {
            return "来源报告请求已结束";
        }
        String normalized = resolution.toLowerCase(java.util.Locale.ROOT);
        if (normalized.contains("withdraw") || normalized.contains("cancel"))
        {
            return "来源撤回请求";
        }
        if (normalized.contains("expire"))
        {
            return "来源报告请求过期";
        }
        if (normalized.contains("deny") || normalized.contains("reject"))
        {
            return "来源报告已拒绝";
        }
        if (normalized.contains("allow") || normalized.contains("approve")
                || normalized.equals("once") || normalized.equals("always"))
        {
            return "来源报告已允许";
        }
        return "来源报告请求已结束";
    }

    private String requestKey(SessionKey key, InboundEvent event)
    {
        if (event.requestId() != null && !event.requestId().isBlank())
        {
            return "req|" + key.storageKey() + "|" + event.requestId();
        }
        return "del|" + key.storageKey() + "|" + event.deliveryId();
    }

    private String safeSummary(InboundEvent event)
    {
        String summary = TextSanitizer.singleLine(event.summary(), TextSanitizer.SUMMARY_LIMIT);
        if (summary.isBlank())
        {
            return kindLabel(event.kind());
        }
        return summary;
    }

    private void applyActivity(SessionRecord working, InboundEvent event, Instant now,
            List<PendingRecord> downgraded)
    {
        EventKind kind = event.kind();
        switch (kind)
        {
            case PERMISSION_REQUEST, USER_QUESTION ->
            {
                // A blocking request immediately removes this session from the execution
                // count. Resolution alone never proves that execution resumed.
                working.setExecutionTrusted(false);
                working.setExecutionEvidenceAt(null);
                working.setActivity(SessionActivity.WAITING_FOR_USER);
            }
            case EXECUTION_STARTED ->
            {
                if (hasOpenPending(working))
                {
                    // Confirmed waiting evidence wins until the request is resolved and a new
                    // trusted execution signal arrives.
                    working.setActivity(SessionActivity.WAITING_FOR_USER);
                }
                else
                {
                    working.setExecutionTrusted(true);
                    working.setExecutionEvidenceAt(now);
                    working.setExecutionGeneration(event.turnId() == null
                            ? (event.sequence() == null ? "" : Long.toString(event.sequence()))
                            : event.turnId());
                    working.setActivity(SessionActivity.RUNNING);
                }
            }
            case TURN_STOPPED ->
            {
                working.setExecutionTrusted(false);
                working.setExecutionEvidenceAt(null);
                working.setLastTurnEndedAt(now);
                if (working.getOutcome() == null || working.getOutcome() == TaskOutcome.UNKNOWN
                        || working.getOutcome() == TaskOutcome.TURN_ENDED
                        || working.getOutcome() == TaskOutcome.INTERRUPTED_BY_SOURCE)
                {
                    working.setOutcome(TaskOutcome.TURN_ENDED);
                    working.setOutcomeNote("来源只报告本轮结束，未提供整体任务结果");
                    working.setOutcomeUpdatedAt(now);
                }
                working.setActivity(hasOpenPending(working) ? SessionActivity.WAITING_FOR_USER
                        : SessionActivity.TURN_ENDED);
            }
            case TASK_COMPLETED ->
            {
                working.setExecutionTrusted(false);
                working.setExecutionEvidenceAt(null);
                working.setOutcome(TaskOutcome.COMPLETED_BY_SOURCE);
                working.setOutcomeNote("来源标记该任务完成");
                working.setOutcomeUpdatedAt(now);
                working.setActivity(hasOpenPending(working) ? SessionActivity.WAITING_FOR_USER
                        : SessionActivity.IDLE);
            }
            case EXECUTION_FAILED ->
            {
                working.setExecutionTrusted(false);
                working.setExecutionEvidenceAt(null);
                working.setLastErrorAt(now);
                working.setOutcome(TaskOutcome.FAILED_BY_SOURCE);
                working.setOutcomeNote("来源标记本次执行失败");
                working.setOutcomeUpdatedAt(now);
                working.setActivity(hasOpenPending(working) ? SessionActivity.WAITING_FOR_USER
                        : SessionActivity.IDLE);
            }
            case ERROR, CONNECTION_LOST ->
            {
                if (kind == EventKind.ERROR)
                {
                    // A tool-level error has no turn terminal semantics. It is not execution
                    // evidence either, so it leaves the current count untouched.
                    working.setLastErrorAt(now);
                }
                else
                {
                    working.setExecutionTrusted(false);
                    working.setExecutionEvidenceAt(null);
                    working.setConnectionState(ConnectionState.DISCONNECTED);
                    working.setConnectionUpdatedAt(now);
                    working.setConnectionNote("来源报告断开；未确认的待处理请求转为待验证");
                    working.setActivity(SessionActivity.UNKNOWN);
                    for (PendingRecord pending : pendings.values())
                    {
                        if (pending.getSessionKey().equals(working.getKey())
                                && pending.getStatus() == PendingStatus.ACTIVE)
                        {
                            PendingRecord copy = pending.copy();
                            copy.setStatus(PendingStatus.UNVERIFIED);
                            copy.setUpdatedAt(now);
                            copy.setResolutionNote("来源断开，未确认结果");
                            pendings.put(copy.getRequestKey(), copy);
                            downgraded.add(copy);
                        }
                    }
                }
            }
            case PROGRESS ->
            {
                // Ordinary progress updates the timeline and the reminder projection. It is
                // not execution evidence and never starts a count.
                if (working.getActivity() == null)
                {
                    working.setActivity(SessionActivity.UNKNOWN);
                }
            }
            case SESSION_STARTED ->
            {
                // Registration proves discoverability only. Activity changes require a
                // separate, source-confirmed activity signal.
                if (working.getActivity() == null)
                {
                    working.setActivity(SessionActivity.UNKNOWN);
                }
            }
            case REQUEST_RESOLVED ->
            {
                // The source confirmed the request ended, but not that execution resumed or
                // that the agent became idle. Keep it unconfirmed until a later trusted signal.
                working.setActivity(hasOpenPending(working) ? SessionActivity.WAITING_FOR_USER
                        : SessionActivity.UNKNOWN);
            }
            case USAGE_SNAPSHOT ->
            {
            }
        }
    }

    private boolean hasOpenPending(SessionRecord working)
    {
        return pendings.values().stream().anyMatch(pending ->
                pending.getSessionKey().equals(working.getKey())
                        && pending.getStatus() == PendingStatus.ACTIVE);
    }

    private void applyEventDiscovery(SessionRecord working, EventKind kind, Instant now)
    {
        DiscoveryInfo info = working.getDiscovery() == null
                ? new DiscoveryInfo() : working.getDiscovery().copy();
        info.lastTrustedAt = now;
        info.freshness = Freshness.FRESH;
        if (kind == EventKind.CONNECTION_LOST)
        {
            info.accessState = AccessState.SOURCE_UNAVAILABLE;
            info.note = "来源报告会话结束或连接断开";
        }
        else
        {
            info.accessState = AccessState.ACTIVE;
            info.note = null;
        }
        working.setDiscovery(info);
    }

    /**
     * Registers a session discovered from a trusted source, for example a bridge registration
     * written while the pet was closed, or an authoritative OpenCode snapshot. Registration
     * never changes activity to RUNNING.
     *
     * @param key session key built from a trusted native id
     * @param projectName project display name
     * @param projectPath project path used for scope checks
     * @param info discovery facts
     * @param now observation time
     * @return snapshot after registration
     */
    public synchronized SessionSnapshot registerDiscovered(
            SessionKey key,
            String projectName,
            String projectPath,
            DiscoveryInfo info,
            Instant now)
    {
        String storageKey = key.storageKey();
        SessionRecord existing = sessions.get(storageKey);
        SessionRecord working = existing == null ? SessionRecord.create(key, now) : existing.copy();
        if (existing == null)
        {
            // Discovery is not activity. Do not pretend the session just worked.
            working.setLastActivityAt(null);
        }
        if (projectName != null && !projectName.isBlank())
        {
            working.setProjectName(projectName);
        }
        if (projectPath != null && !projectPath.isBlank())
        {
            working.setProjectPath(projectPath);
        }
        if (working.getProjectName() == null || working.getProjectName().isBlank())
        {
            working.setProjectName("未命名项目");
        }
        DiscoveryInfo discovery = info == null ? new DiscoveryInfo() : info.copy();
        discovery.lastTrustedAt = now;
        discovery.freshness = Freshness.FRESH;
        if (discovery.processState == ProcessState.NOT_OBSERVED)
        {
            discovery.processState = ProcessState.VERIFIED;
        }
        working.setDiscovery(discovery);
        if (working.getConnectionState() != ConnectionState.CONNECTED)
        {
            working.setConnectionState(ConnectionState.CONNECTED);
            working.setConnectionUpdatedAt(now);
            working.setConnectionNote("已登记；等待来源事件确认活动");
        }
        store.saveSession(working);
        sessions.put(storageKey, working);
        return buildSnapshot(working, Map.of());
    }

    /**
     * Applies an authoritative source snapshot without producing a reminder. It updates only
     * fields the source actually provided; null activity or outcome leaves the previous fact
     * untouched. Historical list entries must not be turned into RUNNING sessions by calling
     * this method with a guessed activity.
     *
     * @param key session key
     * @param projectName project label
     * @param projectPath project path
     * @param model model or null
     * @param context context or null
     * @param quotas quota windows
     * @param activity source activity or null
     * @param outcome source outcome or null
     * @param outcomeNote outcome note
     * @param discovery discovery facts
     * @param now observation time
     * @return snapshot
     */
    public synchronized SessionSnapshot applySourceSnapshot(
            SessionKey key,
            String projectName,
            String projectPath,
            ModelInfo model,
            ContextInfo context,
            List<QuotaWindow> quotas,
            SessionActivity activity,
            TaskOutcome outcome,
            String outcomeNote,
            DiscoveryInfo discovery,
            Instant now)
    {
        SessionRecord existing = sessions.get(key.storageKey());
        SessionRecord working = existing == null ? SessionRecord.create(key, now) : existing.copy();
        if (existing == null)
        {
            working.setActivity(SessionActivity.UNKNOWN);
            working.setLastActivityAt(null);
        }
        if (projectName != null && !projectName.isBlank())
        {
            working.setProjectName(projectName);
        }
        if (projectPath != null && !projectPath.isBlank())
        {
            working.setProjectPath(projectPath);
        }
        if (working.getProjectName() == null || working.getProjectName().isBlank())
        {
            working.setProjectName("未命名项目");
        }
        if (model != null && model.isPresent())
        {
            working.setModel(model);
        }
        if (context != null && context.hasAnyValue())
        {
            working.setContext(context);
        }
        if (quotas != null && !quotas.isEmpty())
        {
            working.setQuotas(mergeQuotas(working.getQuotas(), quotas));
        }
        if (activity != null)
        {
            working.setActivity(activity);
            if (activity == SessionActivity.RUNNING)
            {
                working.setExecutionTrusted(true);
                working.setExecutionEvidenceAt(now);
            }
            else if (activity == SessionActivity.IDLE || activity == SessionActivity.TURN_ENDED)
            {
                working.setExecutionTrusted(false);
                working.setExecutionEvidenceAt(null);
            }
        }
        if (outcome != null)
        {
            working.setOutcome(outcome);
            working.setOutcomeNote(outcomeNote);
            working.setOutcomeUpdatedAt(now);
            if (outcome == TaskOutcome.TURN_ENDED)
            {
                working.setLastTurnEndedAt(now);
            }
        }
        working.setLastConnectedAt(now);
        working.setConnectionState(ConnectionState.CONNECTED);
        working.setConnectionUpdatedAt(now);
        working.setConnectionNote(null);
        DiscoveryInfo info = discovery == null ? new DiscoveryInfo() : discovery.copy();
        info.lastTrustedAt = now;
        info.freshness = Freshness.FRESH;
        if (info.accessState == null || info.accessState == AccessState.AWAITING_VERIFICATION)
        {
            info.accessState = AccessState.ACTIVE;
        }
        working.setDiscovery(info);
        store.saveSession(working);
        sessions.put(key.storageKey(), working);
        return buildSnapshot(working, Map.of());
    }

    /**
     * Updates discovery facts without touching the last trusted time.
     *
     * @param key session key
     * @param info discovery facts
     * @return updated snapshot or null
     */
    public synchronized SessionSnapshot updateDiscovery(SessionKey key, DiscoveryInfo info)
    {
        SessionRecord existing = sessions.get(key.storageKey());
        if (existing == null)
        {
            return null;
        }
        SessionRecord working = existing.copy();
        working.setDiscovery(info == null ? new DiscoveryInfo() : info.copy());
        store.saveSession(working);
        sessions.put(key.storageKey(), working);
        return buildSnapshot(working, Map.of());
    }

    /**
     * Degrades every session of a connector when its source disconnects. Last trusted time is
     * preserved and open requests become unverified rather than disappearing.
     *
     * @param connectorId connector instance
     * @param note reason
     * @param now current time
     * @return number of changed sessions
     */
    public synchronized int markSourceUnavailable(String connectorId, String note, Instant now)
    {
        List<SessionRecord> changedSessions = new ArrayList<>();
        List<PendingRecord> changedPendings = new ArrayList<>();
        for (SessionRecord session : sessions.values())
        {
            if (!session.getKey().connectorId().equals(connectorId))
            {
                continue;
            }
            SessionRecord copy = session.copy();
            copy.setExecutionTrusted(false);
            copy.setExecutionEvidenceAt(null);
            copy.setConnectionState(ConnectionState.DISCONNECTED);
            copy.setConnectionUpdatedAt(now);
            copy.setConnectionNote(note);
            DiscoveryInfo discovery = copy.getDiscovery() == null
                    ? new DiscoveryInfo() : copy.getDiscovery().copy();
            discovery.accessState = AccessState.SOURCE_UNAVAILABLE;
            discovery.freshness = Freshness.STALE;
            discovery.note = note;
            copy.setDiscovery(discovery);
            changedSessions.add(copy);
            for (PendingRecord pending : pendings.values())
            {
                if (pending.getSessionKey().equals(session.getKey())
                        && pending.getStatus() == PendingStatus.ACTIVE)
                {
                    PendingRecord pendingCopy = pending.copy();
                    pendingCopy.setStatus(PendingStatus.UNVERIFIED);
                    pendingCopy.setUpdatedAt(now);
                    pendingCopy.setResolutionNote(note);
                    changedPendings.add(pendingCopy);
                }
            }
        }
        if (!changedSessions.isEmpty())
        {
            changedSessions.forEach(store::saveSession);
            changedSessions.forEach(session -> sessions.put(session.getKey().storageKey(), session));
        }
        if (!changedPendings.isEmpty())
        {
            store.savePendings(changedPendings);
            changedPendings.forEach(pending -> pendings.put(pending.getRequestKey(), pending));
        }
        return changedSessions.size();
    }

    /**
     * Reconciles open requests against a complete authoritative snapshot. Only requests that
     * carry a native id can be confirmed absent; id-less requests keep the first-version
     * deduplication rule.
     *
     * @param key session key
     * @param openRequestIds request ids present in the complete snapshot
     * @param now current time
     * @return number of requests resolved as absent
     */
    public synchronized int reconcilePendings(SessionKey key, Set<String> openRequestIds, Instant now)
    {
        Set<String> authoritative = openRequestIds == null ? Set.of() : openRequestIds;
        List<PendingRecord> changed = new ArrayList<>();
        for (PendingRecord pending : pendings.values())
        {
            if (!pending.getSessionKey().equals(key)
                    || (!pending.getStatus().isOpen() && !pending.getStatus().isUnverified())
                    || pending.getRequestId() == null
                    || pending.getRequestId().isBlank())
            {
                continue;
            }
            if (!authoritative.contains(pending.getRequestId()))
            {
                PendingRecord copy = pending.copy();
                copy.setStatus(PendingStatus.RESOLVED);
                copy.setResolutionNote("完整快照未包含该请求，来源侧已不再待处理");
                copy.setUpdatedAt(now);
                changed.add(copy);
            }
        }
        if (!changed.isEmpty())
        {
            store.savePendings(changed);
            changed.forEach(pending -> pendings.put(pending.getRequestKey(), pending));
        }
        return changed.size();
    }

    /**
     * Builds the Agent-level fact line. It deliberately excludes session ids, project names,
     * paths, tool names, summaries and source error text.
     *
     * @param agentLabel product agent name
     * @param event inbound event
     * @return safe fact line
     */
    private String factLine(String agentLabel, InboundEvent event)
    {
        return agentLabel + " · " + kindLabel(event.kind());
    }

    private String kindLabel(EventKind kind)
    {
        return switch (kind)
        {
            case PERMISSION_REQUEST -> "权限请求";
            case USER_QUESTION -> "等待回答";
            case TURN_STOPPED -> "本轮结束";
            case TASK_COMPLETED -> "任务完成";
            case EXECUTION_STARTED -> "开始执行";
            case EXECUTION_FAILED -> "执行失败";
            case PROGRESS -> "关键进度";
            case ERROR -> "来源报告错误";
            case CONNECTION_LOST -> "来源断开";
            case SESSION_STARTED -> "会话开始";
            case REQUEST_RESOLVED -> "请求已结束";
            case USAGE_SNAPSHOT -> "用量快照";
        };
    }

    private String sourceName(com.roaderagent.core.domain.AgentKind agent)
    {
        return switch (agent)
        {
            case CLAUDE_CODE -> "Claude Code Hook/状态栏";
            case OPENCODE -> "OpenCode 本机服务 API";
            case CODEX_CLI -> "Codex Hook";
            default -> agent.displayName();
        };
    }

    /**
     * Records that an authorized local source (for example the OpenCode service) is currently
     * online. This proves presence only, never execution.
     *
     * @param agent agent type
     * @param now observation time
     */
    public synchronized void recordSourcePresence(AgentKind agent, Instant now)
    {
        if (agent != null && now != null)
        {
            sourcePresence.put(agent, now);
        }
    }

    /**
     * Removes online-source presence for an agent after a disconnect or revocation.
     *
     * @param agent agent type
     */
    public synchronized void clearSourcePresence(AgentKind agent)
    {
        if (agent != null)
        {
            sourcePresence.remove(agent);
            sourceIdle.remove(agent);
        }
    }

    /**
     * Records whether an authorized source with a complete active-session list currently has
     * no executing session. This can confirm "background idle" but never proves execution.
     *
     * @param agent agent type
     * @param idle true only when the source authoritatively reports no active session
     */
    public synchronized void recordSourceIdle(AgentKind agent, boolean idle)
    {
        if (agent == null)
        {
            return;
        }
        if (idle)
        {
            sourceIdle.add(agent);
        }
        else
        {
            sourceIdle.remove(agent);
        }
    }

    /**
     * Records verified current-user processes observed by the periodic scanner. This proves
     * presence only and is cleared on the next scan that no longer sees the agent.
     *
     * @param agents observed agent types
     * @param now observation time
     */
    public synchronized void recordProcessPresence(Set<AgentKind> agents, Instant now)
    {
        if (agents == null || now == null)
        {
            return;
        }
        processPresence.clear();
        for (AgentKind agent : agents)
        {
            if (agent != null)
            {
                processPresence.put(agent, now);
            }
        }
    }

    /**
     * Returns the Agent-level projection. The list contains only agents with trusted presence;
     * absent agents are removed, so an empty list means "no background agents".
     *
     * @return ordered immutable agent snapshots
     */
    public synchronized List<AgentSnapshot> agentSnapshots()
    {
        Instant now = clock.instant();
        List<AgentSnapshot> result = new ArrayList<>();
        for (AgentKind agent : AgentKind.values())
        {
            AgentSnapshot snapshot = aggregate(agent, now);
            if (snapshot != null)
            {
                result.add(snapshot);
            }
        }
        return List.copyOf(result);
    }

    /**
     * Returns one Agent-level projection or null when the agent is not present.
     *
     * @param agent agent type
     * @return agent snapshot or null
     */
    public synchronized AgentSnapshot agentSnapshot(AgentKind agent)
    {
        return agent == null ? null : aggregate(agent, clock.instant());
    }

    private AgentSnapshot aggregate(AgentKind agent, Instant now)
    {
        boolean present = presenceWithin(sourcePresence.get(agent), now)
                || presenceWithin(processPresence.get(agent), now);
        int runningCount = 0;
        int permissionPendingCount = 0;
        boolean hasPending = false;
        boolean hasPresentSession = false;
        boolean idleConfirmed = true;
        for (SessionRecord session : sessions.values())
        {
            if (session.getKey().agent() != agent)
            {
                continue;
            }
            boolean sessionPresent = sessionPresent(session, now);
            if (sessionPresent)
            {
                hasPresentSession = true;
                present = true;
                SessionActivity activity = session.getActivity();
                if (activity != SessionActivity.IDLE && activity != SessionActivity.TURN_ENDED)
                {
                    idleConfirmed = false;
                }
            }
            int activePendings = activePendingCount(session.getKey());
            boolean sessionPermissionPending = hasActivePermissionPending(session.getKey());
            if (activePendings > 0 && sessionPresent)
            {
                hasPending = true;
                idleConfirmed = false;
            }
            if (sessionPermissionPending && sessionPresent)
            {
                permissionPendingCount++;
            }
            if (trustedExecution(session, now))
            {
                runningCount++;
                idleConfirmed = false;
            }
        }
        if (!present)
        {
            return null;
        }
        AgentStatus status;
        if (runningCount > 0)
        {
            status = AgentStatus.EXECUTING;
        }
        else if (permissionPendingCount > 0 || hasPending)
        {
            status = AgentStatus.PENDING;
        }
        else if (sourceIdle.contains(agent))
        {
            status = AgentStatus.IDLE;
        }
        else if (hasPresentSession && idleConfirmed)
        {
            status = AgentStatus.IDLE;
        }
        else
        {
            status = AgentStatus.UNCONFIRMED;
        }
        return new AgentSnapshot(agent, status, hasPending, runningCount, permissionPendingCount);
    }

    private boolean presenceWithin(Instant observedAt, Instant now)
    {
        return observedAt != null
                && observedAt.plus(Duration.ofMinutes(config.staleAfterMinutes())).isAfter(now);
    }

    private boolean sessionPresent(SessionRecord session, Instant now)
    {
        if (session.getConnectionState() == ConnectionState.DISCONNECTED)
        {
            return false;
        }
        DiscoveryInfo discovery = session.getDiscovery();
        if (discovery != null && discovery.accessState == AccessState.SOURCE_UNAVAILABLE)
        {
            return false;
        }
        if (session.getConnectionState() == ConnectionState.CONNECTED)
        {
            return true;
        }
        Instant trusted = discovery == null ? null : discovery.lastTrustedAt;
        if (trusted == null)
        {
            trusted = session.getLastConnectedAt();
        }
        if (!presenceWithin(trusted, now))
        {
            return false;
        }
        return discovery == null || discovery.processState == ProcessState.VERIFIED
                || discovery.accessState == AccessState.ACTIVE;
    }

    private boolean trustedExecution(SessionRecord session, Instant now)
    {
        if (!session.isExecutionTrusted())
        {
            return false;
        }
        Instant evidence = session.getExecutionEvidenceAt();
        if (evidence == null
                || evidence.plus(Duration.ofMinutes(config.staleAfterMinutes())).isBefore(now))
        {
            return false;
        }
        if (session.getConnectionState() != ConnectionState.CONNECTED)
        {
            return false;
        }
        DiscoveryInfo discovery = session.getDiscovery();
        if (discovery != null && discovery.accessState == AccessState.SOURCE_UNAVAILABLE)
        {
            return false;
        }
        return activePendingCount(session.getKey()) == 0;
    }

    private int activePendingCount(SessionKey key)
    {
        int count = 0;
        for (PendingRecord pending : pendings.values())
        {
            if (pending.getSessionKey().equals(key)
                    && pending.getStatus() == PendingStatus.ACTIVE)
            {
                count++;
            }
        }
        return count;
    }

    /**
     * Indicates whether the session still has at least one verified, open permission request.
     * Questions and other blocking input keep their own pending semantics and never contribute
     * to the permission-pending count.
     *
     * @param key session key
     * @return true when a permission request is still open
     */
    private boolean hasActivePermissionPending(SessionKey key)
    {
        for (PendingRecord pending : pendings.values())
        {
            if (pending.getSessionKey().equals(key)
                    && pending.getStatus() == PendingStatus.ACTIVE
                    && pending.getKind() == EventKind.PERMISSION_REQUEST)
            {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns all snapshots sorted for the panel: active requests, running sessions, recency.
     *
     * @return sorted snapshots
     */
    public synchronized List<SessionSnapshot> snapshotAll()
    {
        Map<String, Set<String>> accountSessions = new HashMap<>();
        for (SessionRecord session : sessions.values())
        {
            for (QuotaWindow quota : session.getQuotas())
            {
                quota.accountWindowKey().ifPresent(accountKey ->
                        accountSessions.computeIfAbsent(accountKey, ignored -> new HashSet<>())
                                .add(session.getKey().storageKey()));
            }
        }
        List<SessionSnapshot> snapshots = new ArrayList<>();
        for (SessionRecord session : sessions.values())
        {
            snapshots.add(buildSnapshot(session, accountSessions));
        }
        snapshots.sort(Comparator
                .comparing((SessionSnapshot snapshot) -> snapshot.activePendingCount() > 0 ? 0 : 1)
                .thenComparing(snapshot -> snapshot.activity() == SessionActivity.RUNNING ? 0 : 1)
                .thenComparing(SessionSnapshot::lastActivityAt,
                        Comparator.nullsLast(Comparator.reverseOrder())));
        return snapshots;
    }

    /**
     * Returns one session snapshot.
     *
     * @param key session key
     * @return snapshot or null
     */
    public synchronized SessionSnapshot snapshot(SessionKey key)
    {
        SessionRecord session = sessions.get(key.storageKey());
        return session == null ? null : buildSnapshot(session, Map.of());
    }

    /**
     * Indicates whether a request is still a confirmed active pending item. A resolved,
     * expired or downgraded request no longer justifies a pending bubble.
     *
     * @param requestKey pending request key
     * @return true when still active
     */
    public synchronized boolean hasActivePending(String requestKey)
    {
        if (requestKey == null || requestKey.isBlank())
        {
            return false;
        }
        PendingRecord pending = pendings.get(requestKey);
        return pending != null && pending.getStatus() == PendingStatus.ACTIVE;
    }

    private SessionSnapshot buildSnapshot(SessionRecord session, Map<String, Set<String>> accountSessions)
    {
        String storageKey = session.getKey().storageKey();
        List<PendingRecord> sessionPendings = new ArrayList<>();
        int activeCount = 0;
        int unverifiedCount = 0;
        for (PendingRecord pending : pendings.values())
        {
            if (!pending.getSessionKey().equals(session.getKey()))
            {
                continue;
            }
            sessionPendings.add(pending.copy());
            if (pending.getStatus() == PendingStatus.ACTIVE)
            {
                activeCount++;
            }
            if (pending.getStatus() == PendingStatus.UNVERIFIED)
            {
                unverifiedCount++;
            }
        }
        sessionPendings.sort(Comparator
                .comparing((PendingRecord pending) -> pending.getStatus() == PendingStatus.ACTIVE ? 0 : 1)
                .thenComparing(PendingRecord::getUpdatedAt, Comparator.reverseOrder()));

        List<QuotaWindow> quotas = new ArrayList<>();
        for (QuotaWindow quota : session.getQuotas())
        {
            Optional<String> accountKey = quota.accountWindowKey();
            boolean shared = accountKey.isPresent()
                    && accountSessions.getOrDefault(accountKey.get(), Set.of()).size() > 1;
            quotas.add(shared ? quota.asShared() : quota);
        }

        Deque<EventRecord> events = recentEvents.get(storageKey);
        List<EventRecord> recent = events == null ? List.of() : new ArrayList<>(events);

        return new SessionSnapshot(
                session.getKey(),
                session.getProjectName(),
                session.getProjectPath(),
                session.getActivity(),
                session.getOutcome(),
                session.getOutcomeNote(),
                session.getConnectionState(),
                session.getConnectionUpdatedAt(),
                session.getConnectionNote(),
                session.getLastActivityAt(),
                session.getLastEventAt(),
                session.getModel(),
                session.getContext(),
                quotas,
                sessionPendings,
                recent,
                activeCount,
                unverifiedCount,
                session.getDiscovery() == null
                        ? new com.roaderagent.core.domain.DiscoveryInfo()
                        : session.getDiscovery().copy());
    }

    /**
     * Marks a request as read without changing its pending status.
     *
     * @param requestKey pending key
     * @return updated pending or null
     */
    public synchronized PendingRecord markRead(String requestKey)
    {
        PendingRecord pending = pendings.get(requestKey);
        if (pending == null)
        {
            return null;
        }
        PendingRecord copy = pending.copy();
        copy.setRead(true);
        copy.setUpdatedAt(clock.instant());
        store.savePendings(List.of(copy));
        pendings.put(requestKey, copy);
        return copy;
    }

    /**
     * Locally confirms that the user already denied or handled the request in the native tool.
     * This is not presented as source evidence; the note records that the source did not send
     * a separate approval result.
     *
     * @param requestKey pending key
     * @return updated pending or null
     */
    public synchronized PendingRecord confirmHandled(String requestKey)
    {
        PendingRecord pending = pendings.get(requestKey);
        if (pending == null)
        {
            return null;
        }
        PendingRecord copy = pending.copy();
        copy.setStatus(PendingStatus.CONFIRMED);
        copy.setRead(true);
        copy.setBubbleCollapsed(true);
        copy.setResolutionNote("本地确认：已在原工具拒绝或处理；来源未单独回传审批结果");
        copy.setUpdatedAt(clock.instant());
        store.savePendings(List.of(copy));
        pendings.put(requestKey, copy);
        SessionRecord session = sessions.get(copy.getSessionKey().storageKey());
        if (session != null && !hasOpenPending(session)
                && session.getActivity() == SessionActivity.WAITING_FOR_USER)
        {
            SessionRecord sessionCopy = session.copy();
            sessionCopy.setActivity(SessionActivity.IDLE);
            store.saveSession(sessionCopy);
            sessions.put(sessionCopy.getKey().storageKey(), sessionCopy);
        }
        return copy;
    }

    /**
     * Collapses the bubble without resolving the request.
     *
     * @param requestKey pending key
     * @return updated pending or null
     */
    public synchronized PendingRecord setBubbleCollapsed(String requestKey, boolean collapsed)
    {
        PendingRecord pending = pendings.get(requestKey);
        if (pending == null)
        {
            return null;
        }
        PendingRecord copy = pending.copy();
        copy.setBubbleCollapsed(collapsed);
        copy.setUpdatedAt(clock.instant());
        store.savePendings(List.of(copy));
        pendings.put(requestKey, copy);
        return copy;
    }

    /**
     * Marks every pending request of a session as read.
     *
     * @param key session key
     * @return number of changed requests
     */
    public synchronized int markAllRead(SessionKey key)
    {
        List<PendingRecord> changed = new ArrayList<>();
        for (PendingRecord pending : pendings.values())
        {
            if (pending.getSessionKey().equals(key) && !pending.isRead()
                    && (pending.getStatus().isOpen() || pending.getStatus().isUnverified()))
            {
                PendingRecord copy = pending.copy();
                copy.setRead(true);
                copy.setUpdatedAt(clock.instant());
                changed.add(copy);
            }
        }
        if (!changed.isEmpty())
        {
            store.savePendings(changed);
            changed.forEach(pending -> pendings.put(pending.getRequestKey(), pending));
        }
        return changed.size();
    }

    /**
     * Expires locally retained requests past the configured window.
     *
     * @param now current time
     * @return number of expired requests
     */
    public synchronized int expireStale(Instant now)
    {
        Duration window = Duration.ofMinutes(config.pendingExpiryMinutes());
        List<PendingRecord> changed = new ArrayList<>();
        for (PendingRecord pending : pendings.values())
        {
            if (pending.getStatus().isOpen() && pending.getCreatedAt().plus(window).isBefore(now))
            {
                PendingRecord copy = pending.copy();
                copy.setStatus(PendingStatus.EXPIRED);
                copy.setResolutionNote("超过本地保留窗口，未获来源结论");
                copy.setUpdatedAt(now);
                changed.add(copy);
            }
        }
        if (!changed.isEmpty())
        {
            store.savePendings(changed);
            changed.forEach(pending -> pendings.put(pending.getRequestKey(), pending));
        }
        return changed.size();
    }

    /**
     * Marks connected sessions as stale after the freshness threshold. This never changes
     * pending status or asserts a disconnect.
     *
     * @param now current time
     * @return number of updated sessions
     */
    public synchronized int refreshFreshness(Instant now)
    {
        List<SessionRecord> changed = new ArrayList<>();
        for (SessionRecord session : sessions.values())
        {
            DiscoveryInfo discovery = session.getDiscovery() == null
                    ? new DiscoveryInfo() : session.getDiscovery().copy();
            Instant trusted = discovery.lastTrustedAt != null
                    ? discovery.lastTrustedAt : session.getLastConnectedAt();
            Freshness freshness = freshnessFor(trusted, now);
            boolean freshnessChanged = discovery.freshness != freshness;
            if (freshnessChanged)
            {
                discovery.freshness = freshness;
            }
            boolean stale = session.getConnectionState() == ConnectionState.CONNECTED
                    && trusted != null
                    && trusted.plus(Duration.ofMinutes(config.staleAfterMinutes())).isBefore(now);
            if (stale || freshnessChanged)
            {
                SessionRecord copy = session.copy();
                if (stale)
                {
                    copy.setConnectionState(ConnectionState.STALE);
                    copy.setConnectionUpdatedAt(now);
                    copy.setConnectionNote("超过 " + config.staleAfterMinutes()
                            + " 分钟未收到来源事件；静默不代表断开或任务结束");
                }
                copy.setDiscovery(discovery);
                changed.add(copy);
            }
        }
        if (!changed.isEmpty())
        {
            changed.forEach(session -> store.saveSession(session));
            changed.forEach(session -> sessions.put(session.getKey().storageKey(), session));
        }
        return changed.size();
    }

    private Freshness freshnessFor(Instant trustedAt, Instant now)
    {
        if (trustedAt == null)
        {
            return Freshness.UNKNOWN;
        }
        long minutes = Duration.between(trustedAt, now).toMinutes();
        if (minutes < 2)
        {
            return Freshness.FRESH;
        }
        if (minutes < Math.max(3, config.staleAfterMinutes()))
        {
            return Freshness.AGING;
        }
        return Freshness.STALE;
    }

    /**
     * Clears recent event history. Deduplication keys and open requests are retained.
     *
     * @param keepOpenPendings true to retain open and unverified requests
     */
    public synchronized void clearHistory(boolean keepOpenPendings)
    {
        store.clearHistory(keepOpenPendings);
        recentEvents.clear();
        if (keepOpenPendings)
        {
            pendings.entrySet().removeIf(entry ->
            {
                PendingStatus status = entry.getValue().getStatus();
                return !status.isOpen() && !status.isUnverified();
            });
        }
        else
        {
            pendings.clear();
        }
    }

    /**
     * Trims storage history.
     *
     * @param before cutoff
     * @param maxEvents maximum events
     */
    public synchronized void trim(Instant before, int maxEvents)
    {
        store.trim(before, maxEvents);
    }

    /**
     * Sets the active role card. It can only affect wording.
     *
     * @param card role card
     */
    public synchronized void setActiveRoleCard(RoleCard card)
    {
        this.activeCard = card == null ? RoleCard.neutral() : card.copy();
    }

    /**
     * Returns the active role card.
     *
     * @return role card
     */
    public synchronized RoleCard activeRoleCard()
    {
        return activeCard.copy();
    }

    /**
     * Returns a session key by storage key, for diagnostics.
     *
     * @param storageKey storage key
     * @return session key or empty
     */
    public synchronized Optional<SessionKey> findSession(String storageKey)
    {
        SessionRecord session = sessions.get(storageKey);
        return session == null ? Optional.empty() : Optional.of(session.getKey());
    }

    /**
     * Returns the store used by this engine.
     *
     * @return store
     */
    public RoaderStore store()
    {
        return store;
    }

    private static final class PendingOutcome
    {
        private boolean newPending;
        private PendingRecord changed;
        private final List<PendingRecord> changedList = new ArrayList<>();
    }
}
