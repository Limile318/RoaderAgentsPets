package com.roaderagent.app;

import com.roaderagent.core.alert.Alert;
import com.roaderagent.core.domain.SessionSnapshot;
import com.roaderagent.core.role.ModelReplyClient;
import com.roaderagent.core.role.ReplyComposer;
import com.roaderagent.core.role.ReplyDiagnosis;
import com.roaderagent.core.role.ReplyDisplayArbiter;
import com.roaderagent.core.role.ReplyFilterRules;
import com.roaderagent.core.role.ReplyLimits;
import com.roaderagent.core.role.ReplyLinePolicy;
import com.roaderagent.core.role.ReplyReason;
import com.roaderagent.core.role.ReplyStatus;
import com.roaderagent.core.role.RoleCard;
import com.roaderagent.core.role.RoleEventCategory;
import com.roaderagent.core.settings.AppSettings;
import com.roaderagent.core.settings.ModelReplySettings;
import javafx.application.Platform;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Owns the v3.4 reply lifecycle on the FX thread. Facts, counts, the tray and the panel are
 * updated by {@link AppController} before this class is called. This class decides whether a
 * bubble may be shown, keeps it hidden while the model is waiting, commits exactly one complete
 * wording after validation, enforces the 60-second budget and projects safe diagnostics.
 */
final class ReplyDisplayCoordinator implements AutoCloseable
{
    private static final String TIMEOUT_BASE = "模型回复超时（60 秒）";
    private static final String TIMEOUT_PROBING = TIMEOUT_BASE + "，正在检测连接";

    private final AppController app;
    private final BubbleWindow bubble;
    private final ReplyDisplayArbiter arbiter = new ReplyDisplayArbiter();
    private final ScheduledExecutorService deadlines =
            Executors.newScheduledThreadPool(2, runnable ->
            {
                Thread thread = new Thread(runnable, "roaderagent-reply-deadline");
                thread.setDaemon(true);
                return thread;
            });
    private final Map<Long, ScheduledFuture<?>> deadlineTasks = new ConcurrentHashMap<>();
    private final Map<Long, ReplyComposer.Selection> localSelections = new ConcurrentHashMap<>();
    private final Map<Long, Alert> alertsByToken = new ConcurrentHashMap<>();

    private long currentToken;
    private ReplyDisplayContent currentContent;
    private Alert currentAlert;
    private long waitingToken;
    private String waitingAgent;
    private ReplyDiagnosis testDiagnosis;
    private String testAgent;
    private boolean panelShowing;
    private volatile String connectionDiagnostic = "";
    private volatile long lastProbeGeneration = -1;
    private volatile ModelReplyClient.ProbeStatus lastProbeStatus;
    private int probeRetries;
    private long probeRetryGeneration = -1;
    private boolean joiningTemporaryWindow;
    private volatile boolean closed;
    private long viewToken;
    private boolean viewInFlight;
    private final java.util.Set<Long> acceptanceTriggered = new java.util.HashSet<>();

    ReplyDisplayCoordinator(AppController app, BubbleWindow bubble)
    {
        this.app = app;
        this.bubble = bubble;
    }

    /**
     * Handles one freshly committed alert after facts were published. Must run on the FX thread.
     *
     * @param alert committed alert
     * @param panelShowing whether the Agent panel is open
     * @param petVisible whether the pet window is visible
     * @return true when the event was accepted into the display slot (including a protected
     *         permission holder); false when it was counted or rejected only
     */
    boolean handleAlert(Alert alert, boolean panelShowing, boolean petVisible)
    {
        if (!Platform.isFxApplicationThread() || alert == null)
        {
            return false;
        }
        this.panelShowing = panelShowing;
        AppSettings settings = app.settings();
        ModelReplySettings model = settings.modelReply;
        boolean modelEnabled = model != null && model.enabled && model.credentialRef != null
                && !model.credentialRef.isBlank();
        boolean testMode = settings.testMode;
        RoleCard card = currentCard();
        ReplyLimits limits = settings.replyLimits();
        ReplyFilterRules rules = settings.effectiveFilterRules();
        boolean canDisplay = alert.bubbleAllowed() && petVisible
                && pendingStillValid(alert);
        boolean permissionRequest = alert.kind()
                == com.roaderagent.core.domain.EventKind.PERMISSION_REQUEST;
        ReplyComposer.Selection local = ReplyComposer.fallback(
                RoleEventCategory.fromEventKind(alert.kind()), card, rules, limits,
                alert.eventKey(), alert.agentLabel());
        ReplyDisplayArbiter.Decision decision = arbiter.begin(alert.eventKey(), alert.priority(),
                canDisplay, modelEnabled, System.nanoTime(), permissionRequest);
        if (decision.action() == ReplyDisplayArbiter.Begin.IGNORE_DUPLICATE
                || decision.action() == ReplyDisplayArbiter.Begin.IGNORE_LOWER
                || decision.action() == ReplyDisplayArbiter.Begin.IGNORE_PERMISSION_BUSY
                || decision.action() == ReplyDisplayArbiter.Begin.IGNORE_PERMISSION_HOLD
                || decision.action() == ReplyDisplayArbiter.Begin.IGNORE_NO_DISPLAY)
        {
            return false;
        }
        long token = decision.slot().token();
        alertsByToken.put(token, alert);
        localSelections.put(token, local);
        if (decision.replacedToken() != 0)
        {
            joiningTemporaryWindow = true;
            try
            {
                cancelSlot(decision.replacedToken());
            }
            finally
            {
                joiningTemporaryWindow = false;
            }
        }
        if (decision.action() == ReplyDisplayArbiter.Begin.SHOW_NOW)
        {
            arbiter.markCommitted(token);
            ReplyDiagnosis diagnosis = new ReplyDiagnosis(ReplyStatus.SKIPPED,
                    modelEnabled ? ReplyReason.NONE : ReplyReason.DISABLED);
            commit(token, alert, local, diagnosis, "");
            return true;
        }

        waitingToken = token;
        waitingAgent = alert.agentLabel();
        testDiagnosis = testMode ? ReplyDiagnosis.of(ReplyStatus.REQUESTING) : null;
        testAgent = testMode ? alert.agentLabel() : null;
        boolean enhancement = model.enhancementEnabled
                && model.enhancementEndpoint != null
                && model.enhancementEndpoint.equals(model.endpoint);
        AsyncRoleLineService.RequestConfig config = new AsyncRoleLineService.RequestConfig(
                app.modelConfigGeneration(), app.roleGeneration(), true,
                model.endpoint, model.model, model.credentialRef, model.credentialEndpoint,
                limits, rules, card, alert.kind().name(), alert.anchor(), alert.facts(),
                enhancement);
        long delay = Math.max(0, decision.slot().deadlineNanos() - System.nanoTime());
        ScheduledFuture<?> task = deadlines.schedule(
                () -> Platform.runLater(() -> onDeadline(token)), delay, TimeUnit.NANOSECONDS);
        deadlineTasks.put(token, task);
        app.roleLineModel().request(token, alert.eventKey(), alert.kind(), config,
                outcome -> Platform.runLater(() -> onOutcome(outcome)));
        app.onReplyStatusChanged();
        return true;
    }

    private void onOutcome(AsyncRoleLineService.Outcome outcome)
    {
        if (closed || outcome == null || !Platform.isFxApplicationThread())
        {
            return;
        }
        long token = outcome.token();
        ReplyDisplayArbiter.Slot slot = arbiter.current();
        if (slot == null || slot.token() != token)
        {
            return;
        }
        if (!arbiter.complete(token, outcome.completedAtNanos()))
        {
            if (arbiter.isWaiting(token)
                    && outcome.completedAtNanos() - slot.startNanos()
                    >= ReplyDisplayArbiter.MODEL_BUDGET_NANOS)
            {
                resolveTimeout(token);
            }
            return;
        }
        cancelDeadline(token);
        Alert alert = alertsByToken.get(token);
        if (alert == null)
        {
            return;
        }
        ReplyComposer.Selection selection;
        ReplyDiagnosis diagnosis;
        if (outcome.status() == ReplyStatus.ACCEPTED && outcome.selection() != null)
        {
            selection = outcome.selection();
            diagnosis = ReplyDiagnosis.of(ReplyStatus.ACCEPTED);
        }
        else
        {
            selection = localFallback(alert);
            localSelections.put(token, selection);
            diagnosis = new ReplyDiagnosis(outcome.status(), outcome.reason());
        }
        clearWaiting(token);
        boolean testMode = app.settings().testMode;
        testDiagnosis = testMode ? diagnosis : null;
        testAgent = testMode ? alert.agentLabel() : null;
        connectionDiagnostic = "";
        lastProbeGeneration = -1;
        lastProbeStatus = null;
        probeRetries = 0;
        probeRetryGeneration = -1;
        commit(token, alert, selection, diagnosis, testMode
                ? diagnosis.displayText() + " · " + outcome.detailLabel() : "");
    }

    private void onDeadline(long token)
    {
        if (closed)
        {
            return;
        }
        resolveTimeout(token);
    }

    private void resolveTimeout(long token)
    {
        ReplyDisplayArbiter.Slot slot = arbiter.current();
        if (slot == null || slot.token() != token)
        {
            return;
        }
        if (!arbiter.timeout(token, System.nanoTime()))
        {
            return;
        }
        Alert alert = alertsByToken.get(token);
        if (alert == null)
        {
            return;
        }
        cancelDeadline(token);
        app.roleLineModel().cancel(token);
        ReplyComposer.Selection local = localFallback(alert);
        localSelections.put(token, local);
        clearWaiting(token);
        boolean testMode = app.settings().testMode;
        ReplyDiagnosis diagnosis = ReplyDiagnosis.of(ReplyStatus.TIMEOUT, ReplyReason.TIMEOUT);
        testDiagnosis = testMode ? diagnosis : null;
        testAgent = testMode ? alert.agentLabel() : null;
        connectionDiagnostic = TIMEOUT_PROBING;
        lastProbeGeneration = -1;
        lastProbeStatus = null;
        probeRetries = 0;
        probeRetryGeneration = -1;
        commit(token, alert, local, diagnosis, TIMEOUT_PROBING);
        startProbe();
    }

    private void commit(long token, Alert alert, ReplyComposer.Selection selection,
            ReplyDiagnosis diagnosis, String diagnosticText)
    {
        AppController.AvatarBounds avatar = app.avatarBounds();
        double belowReserve = Math.max(0, avatar.windowHeight() - avatar.height());
        ReplyDisplayContent content = new ReplyDisplayContent(token, alert.eventKey(),
                alert.priority(), alert.agentLabel(), selection.lines(), alert.factLine(),
                sourceLine(alert), diagnosticText, alert.createdAt(),
                alert.sessionKey() != null);
        app.requestTemporaryElevation(alert.eventKey(), applied ->
        {
            if (closed || !applied || !isCurrentSlot(token))
            {
                if (!applied)
                {
                    arbiter.invalidate();
                    alertsByToken.remove(token);
                    localSelections.remove(token);
                    clearWaiting(token);
                    app.onReplyStatusChanged();
                }
                return;
            }
            if (!app.settings().petVisible || !pendingStillValid(alert))
            {
                arbiter.invalidate();
                alertsByToken.remove(token);
                localSelections.remove(token);
                clearWaiting(token);
                app.endTemporaryElevation();
                app.onReplyStatusChanged();
                return;
            }
            bubble.show(content, avatar.x(), avatar.y(), avatar.width(), avatar.height(),
                    belowReserve);
            app.syncBubbleLevel();
            currentToken = token;
            currentContent = content;
            currentAlert = alert;
            if (app.settings().testMode)
            {
                testDiagnosis = diagnosis;
                testAgent = alert.agentLabel();
            }
            if (app.isAcceptanceView() && acceptanceTriggered.add(token))
            {
                javafx.animation.PauseTransition pause = new javafx.animation.PauseTransition(
                        javafx.util.Duration.millis(700));
                pause.setOnFinished(event ->
                {
                    if (isCurrentSlot(token) && currentToken == token)
                    {
                        viewOriginal(content);
                    }
                });
                pause.play();
            }
            app.onReplyStatusChanged();
        });
    }

    private void startProbe()
    {
        if (connectionDiagnostic == null || !connectionDiagnostic.startsWith(TIMEOUT_BASE))
        {
            return;
        }
        AppSettings settings = app.settings();
        ModelReplySettings model = settings.modelReply;
        long generation = app.modelConfigGeneration();
        if (model == null || !model.enabled || model.credentialRef == null
                || model.credentialRef.isBlank())
        {
            updateTimeoutDiagnostic(TIMEOUT_BASE + "，连接检测超时／当前配置不可用");
            return;
        }
        if (lastProbeGeneration == generation && lastProbeStatus != null)
        {
            updateTimeoutDiagnostic(TIMEOUT_BASE + "，" + probeSuffix(lastProbeStatus));
            return;
        }
        boolean started = app.roleLineModel().probe(generation, model, model.credentialRef,
                outcome -> Platform.runLater(() -> onProbe(outcome)));
        if (!started)
        {
            if (probeRetryGeneration != generation)
            {
                probeRetryGeneration = generation;
                probeRetries = 0;
            }
            if (probeRetries < 4)
            {
                probeRetries++;
                deadlines.schedule(() -> Platform.runLater(this::startProbe), 600,
                        TimeUnit.MILLISECONDS);
            }
        }
    }

    private void onProbe(AsyncRoleLineService.ProbeOutcome outcome)
    {
        if (outcome == null || outcome.generation() != app.modelConfigGeneration())
        {
            return;
        }
        lastProbeGeneration = outcome.generation();
        lastProbeStatus = outcome.status();
        probeRetries = 0;
        probeRetryGeneration = -1;
        if (!connectionDiagnostic.startsWith(TIMEOUT_BASE))
        {
            return;
        }
        updateTimeoutDiagnostic(TIMEOUT_BASE + "，" + probeSuffix(outcome.status()));
    }

    private void updateTimeoutDiagnostic(String text)
    {
        connectionDiagnostic = text;
        if (currentContent != null && currentToken != 0
                && currentContent.diagnostic() != null
                && currentContent.diagnostic().startsWith(TIMEOUT_BASE)
                && bubble.updateDiagnostic(currentToken, text))
        {
            currentContent = currentContent.withDiagnostic(text);
        }
        app.onReplyStatusChanged();
    }

    private String probeSuffix(ModelReplyClient.ProbeStatus status)
    {
        return switch (status)
        {
            case SUCCESS -> "连接检测通过";
            case NETWORK -> "网络或 TLS 连接失败";
            case AUTH, RATE_LIMIT -> "鉴权失败／服务限流";
            case SERVICE -> "服务返回异常／响应格式无效";
            case TIMEOUT, CONFIG -> "连接检测超时／当前配置不可用";
        };
    }

    /**
     * Applies a settings, role-card, credential or test-mode change. Waiting events commit one
     * local fallback with the new rules and never call the model again. Committed wording stays
     * only when it still passes the new rules and limits.
     *
     * @param clearTestDiagnostics true when test mode was turned off or credentials were removed
     */
    void onConfigurationChanged(boolean clearTestDiagnostics)
    {
        if (!Platform.isFxApplicationThread())
        {
            Platform.runLater(() -> onConfigurationChanged(clearTestDiagnostics));
            return;
        }
        // Any related configuration change invalidates the previous test result. Waiting
        // events may immediately publish a new local-fallback diagnosis below.
        testDiagnosis = null;
        testAgent = null;
        connectionDiagnostic = "";
        lastProbeGeneration = -1;
        lastProbeStatus = null;
        probeRetries = 0;
        probeRetryGeneration = -1;
        ReplyDisplayArbiter.Slot slot = arbiter.current();
        if (slot == null)
        {
            app.onReplyStatusChanged();
            return;
        }
        long token = slot.token();
        Alert alert = alertsByToken.get(token);
        if (!slot.committed())
        {
            cancelDeadline(token);
            app.roleLineModel().cancel(token);
            clearWaiting(token);
            if (alert != null && alert.bubbleAllowed()
                    && app.settings().petVisible && pendingStillValid(alert))
            {
                ReplyComposer.Selection local = localFallback(alert);
                localSelections.put(token, local);
                arbiter.markCommitted(token);
                boolean testMode = app.settings().testMode;
                ReplyDiagnosis diagnosis = ReplyDiagnosis.of(ReplyStatus.FALLBACK,
                        ReplyReason.CONFIG);
                commit(token, alert, local, diagnosis,
                        testMode ? diagnosis.displayText() : "");
            }
            else
            {
                arbiter.invalidate();
                alertsByToken.remove(token);
                localSelections.remove(token);
                if (currentToken == token)
                {
                    bubble.hide();
                }
            }
            app.onReplyStatusChanged();
            return;
        }
        if (alert == null || currentContent == null || currentToken != token)
        {
            app.onReplyStatusChanged();
            return;
        }
        AppSettings settings = app.settings();
        RoleCard card = currentCard();
        ReplyLinePolicy.Result result = ReplyLinePolicy.evaluate(
                String.join("\n", currentContent.roleLines()),
                RoleEventCategory.fromEventKind(alert.kind()), card,
                settings.effectiveFilterRules(), settings.replyLimits());
        if (!result.accepted())
        {
            arbiter.invalidate();
            alertsByToken.remove(token);
            localSelections.remove(token);
            bubble.hide();
            currentContent = null;
            currentAlert = null;
            currentToken = 0;
            app.onReplyStatusChanged();
            return;
        }
        if (currentContent.diagnostic() != null && !currentContent.diagnostic().isBlank())
        {
            if (bubble.updateDiagnostic(token, ""))
            {
                currentContent = currentContent.withDiagnostic("");
            }
        }
        app.onReplyStatusChanged();
    }

    /**
     * Invalidates the current display without committing a replacement.
     *
     * @param reason safe internal reason, used for diagnostics only
     */
    void invalidateCurrent(String reason)
    {
        if (!Platform.isFxApplicationThread())
        {
            Platform.runLater(() -> invalidateCurrent(reason));
            return;
        }
        if (currentToken == 0 && arbiter.current() == null)
        {
            return;
        }
        long token = currentToken != 0 ? currentToken : arbiter.current() == null
                ? 0 : arbiter.current().token();
        if (token != 0)
        {
            cancelSlot(token);
        }
        arbiter.invalidate();
        currentToken = 0;
        currentContent = null;
        currentAlert = null;
        testDiagnosis = null;
        testAgent = null;
        viewInFlight = false;
        viewToken = 0;
        bubble.hide();
        app.endTemporaryElevation();
        app.onReplyStatusChanged();
    }

    /**
     * Marks the Agent panel as open. Existing bubbles are invalidated; the panel consumes the
     * same facts and never shows a reply bubble while open.
     */
    void onPanelOpened()
    {
        panelShowing = true;
        invalidateCurrent("panel-opened");
    }

    /**
     * Marks the Agent panel as closed.
     */
    void onPanelClosed()
    {
        panelShowing = false;
    }

    /**
     * Hides the current bubble when the pet becomes invisible.
     */
    void onPetHidden()
    {
        invalidateCurrent("pet-hidden");
    }

    /**
     * Called after each ingest to retract a pending bubble whose request is no longer active.
     */
    void revalidatePending()
    {
        if (!Platform.isFxApplicationThread())
        {
            Platform.runLater(this::revalidatePending);
            return;
        }
        if (currentAlert != null && (currentAlert.pendingKey() != null
                && !pendingStillValid(currentAlert)
                || (!isTerminalEvent(currentAlert) && !sourceStillValid(currentAlert))))
        {
            invalidateCurrent("pending-resolved");
            return;
        }
        long waiting = waitingToken;
        if (waiting != 0)
        {
            Alert alert = alertsByToken.get(waiting);
            if (alert != null && ((alert.pendingKey() != null && !pendingStillValid(alert))
                    || (!isTerminalEvent(alert) && !sourceStillValid(alert))))
            {
                cancelSlot(waiting);
                arbiter.invalidate();
                clearWaiting(waiting);
            }
        }
    }

    /**
     * Releases the slot after the bubble hides. The event stays de-duplicated.
     *
     * @param token hidden token
     */
    void onBubbleHidden(long token)
    {
        if (!Platform.isFxApplicationThread())
        {
            Platform.runLater(() -> onBubbleHidden(token));
            return;
        }
        if (viewToken == token)
        {
            viewInFlight = false;
            viewToken = 0;
        }
        cancelDeadline(token);
        alertsByToken.remove(token);
        localSelections.remove(token);
        if (waitingToken == token)
        {
            clearWaiting(token);
        }
        arbiter.release(token);
        if (currentToken == token)
        {
            currentToken = 0;
            currentContent = null;
            currentAlert = null;
            if (!joiningTemporaryWindow)
            {
                app.endTemporaryElevation();
            }
        }
        app.onReplyStatusChanged();
    }

    /**
     * Returns the alert that owns a display token.
     *
     * @param token display token
     * @return alert or null
     */
    Alert alertForToken(long token)
    {
        return alertsByToken.get(token);
    }

    /**
     * Opens the original conversation bound to the current bubble. Only the display token is
     * taken from the UI content; the local target stays in the main process. A stale or replaced
     * bubble never performs a late switch, and a failure keeps the current foreground
     * application and shows a short hint.
     *
     * @param content current bubble content
     */
    void viewOriginal(ReplyDisplayContent content)
    {
        if (!Platform.isFxApplicationThread())
        {
            Platform.runLater(() -> viewOriginal(content));
            return;
        }
        if (content == null)
        {
            return;
        }
        long token = content.token();
        Alert alert = alertsByToken.get(token);
        if (alert == null || currentToken != token || !isCurrentSlot(token)
                || currentAlert == null || !currentAlert.eventKey().equals(alert.eventKey()))
        {
            return;
        }
        if (viewInFlight)
        {
            // One in-flight location attempt per bubble token.
            return;
        }
        if (!pendingStillValid(alert))
        {
            revalidatePending();
            return;
        }
        viewInFlight = true;
        viewToken = token;
        app.noteAcceptanceViewStart(alert.sessionKey().agent());
        app.submitBackground(() ->
        {
            OriginalConversationNavigator.Result result = app.conversationNavigator()
                    .open(targetOf(alert));
            Platform.runLater(() -> onViewResult(token, result));
        });
    }

    private void onViewResult(long token, OriginalConversationNavigator.Result result)
    {
        if (!Platform.isFxApplicationThread())
        {
            Platform.runLater(() -> onViewResult(token, result));
            return;
        }
        if (viewToken == token)
        {
            viewInFlight = false;
            viewToken = 0;
        }
        if (closed || result == null || currentToken != token || !isCurrentSlot(token))
        {
            return;
        }
        Alert alert = alertsByToken.get(token);
        if (alert == null || !pendingStillValid(alert))
        {
            revalidatePending();
            return;
        }
        if (result.isOpened())
        {
            // Success only closes this bubble and its temporary elevation. It never approves,
            // answers or changes the pending counts.
            if (app.isAcceptanceView())
            {
                app.noteAcceptanceViewResult(result.status().name(), "",
                        alert.sessionKey().agent());
                scheduleAcceptanceExit();
            }
            bubble.hide();
            return;
        }
        String hint = result.message() == null || result.message().isBlank()
                ? "暂时无法打开原对话" : result.message();
        if (bubble.showViewHint(token, hint))
        {
            app.onReplyStatusChanged();
        }
        if (app.isAcceptanceView())
        {
            app.noteAcceptanceViewResult(result.status().name(), hint,
                    alert.sessionKey().agent());
            scheduleAcceptanceExit();
        }
    }

    private void scheduleAcceptanceExit()
    {
        javafx.animation.PauseTransition pause = new javafx.animation.PauseTransition(
                javafx.util.Duration.millis(1200));
        pause.setOnFinished(event -> app.exit());
        pause.play();
    }

    private OriginalConversationNavigator.Target targetOf(Alert alert)
    {
        String projectPath = null;
        SessionSnapshot snapshot = app.engine().snapshot(alert.sessionKey());
        if (snapshot != null)
        {
            projectPath = snapshot.projectPath();
        }
        return new OriginalConversationNavigator.Target(alert.sessionKey(), projectPath,
                alert.anchor() == null ? null : alert.anchor().turnId(),
                alert.anchor() == null ? null : alert.anchor().requestId(),
                alert.eventKey(), alert.kind());
    }

    /**
     * Returns the test-mode tray status, for example "模型请求中（Codex）".
     *
     * @return status text or an empty string
     */
    String trayStatusText()
    {
        AppSettings settings = app.settings();
        if (settings == null || !settings.testMode)
        {
            return "";
        }
        if (waitingToken != 0 && arbiter.isWaiting(waitingToken))
        {
            return ReplyStatus.REQUESTING.label()
                    + (waitingAgent == null ? "" : "（" + waitingAgent + "）");
        }
        return "";
    }

    /**
     * Returns the safe test-mode diagnostic shown in the open settings area.
     *
     * @return status text or an empty string
     */
    String settingsStatusText()
    {
        AppSettings settings = app.settings();
        if (settings == null || !settings.testMode)
        {
            return "";
        }
        if (testDiagnosis != null)
        {
            return testDiagnosis.displayText()
                    + (testAgent == null || testAgent.isBlank() ? "" : "（" + testAgent + "）");
        }
        if (waitingToken != 0 && arbiter.isWaiting(waitingToken))
        {
            return ReplyStatus.REQUESTING.label()
                    + (waitingAgent == null ? "" : "（" + waitingAgent + "）");
        }
        return "";
    }

    /**
     * Returns the last 60-second connection diagnostic. It remains available after the bubble
     * auto-hides and is cleared by a new response or a related configuration change.
     *
     * @return safe diagnostic text
     */
    String connectionDiagnosticText()
    {
        return connectionDiagnostic;
    }

    private ReplyComposer.Selection localFallback(Alert alert)
    {
        AppSettings settings = app.settings();
        return ReplyComposer.fallback(RoleEventCategory.fromEventKind(alert.kind()),
                currentCard(), settings.effectiveFilterRules(), settings.replyLimits(),
                alert.eventKey(), alert.agentLabel());
    }

    private RoleCard currentCard()
    {
        RoleCard card = app.engine().activeRoleCard();
        return card == null ? RoleCard.neutral() : card.copy();
    }

    private boolean isCurrentSlot(long token)
    {
        ReplyDisplayArbiter.Slot slot = arbiter.current();
        return slot != null && slot.token() == token;
    }

    private boolean pendingStillValid(Alert alert)
    {
        return alert.pendingKey() == null || app.engine().hasActivePending(alert.pendingKey());
    }

    private boolean sourceStillValid(Alert alert)
    {
        SessionSnapshot snapshot = app.engine().snapshot(alert.sessionKey());
        if (snapshot == null)
        {
            return false;
        }
        if (snapshot.discovery() != null)
        {
            com.roaderagent.core.domain.AccessState state = snapshot.discovery().accessState;
            if (state == com.roaderagent.core.domain.AccessState.SOURCE_UNAVAILABLE
                    || state == com.roaderagent.core.domain.AccessState.DISABLED)
            {
                return false;
            }
        }
        return true;
    }

    /**
     * Terminal turn events remain displayable even when the one-shot source session disconnects
     * immediately after sending Stop. Pending requests still use source validity to retract.
     *
     * @param alert alert
     * @return true for a completed, failed or ended turn
     */
    private boolean isTerminalEvent(Alert alert)
    {
        return alert.kind() == com.roaderagent.core.domain.EventKind.TURN_STOPPED
                || alert.kind() == com.roaderagent.core.domain.EventKind.TASK_COMPLETED
                || alert.kind() == com.roaderagent.core.domain.EventKind.ERROR
                || alert.kind() == com.roaderagent.core.domain.EventKind.EXECUTION_FAILED;
    }

    private String sourceLine(Alert alert)
    {
        String agent = alert.agentLabel() == null || alert.agentLabel().isBlank()
                ? "" : alert.agentLabel();
        String time = BubbleWindow.timeText(alert.createdAt());
        return agent.isBlank() ? time : agent + " · " + time;
    }

    private void cancelSlot(long token)
    {
        if (viewToken == token)
        {
            viewInFlight = false;
            viewToken = 0;
        }
        cancelDeadline(token);
        app.roleLineModel().cancel(token);
        alertsByToken.remove(token);
        localSelections.remove(token);
        if (waitingToken == token)
        {
            clearWaiting(token);
        }
        if (currentToken == token)
        {
            bubble.hide();
            currentToken = 0;
            currentContent = null;
            currentAlert = null;
            if (!joiningTemporaryWindow)
            {
                app.endTemporaryElevation();
            }
        }
    }

    private void cancelDeadline(long token)
    {
        ScheduledFuture<?> task = deadlineTasks.remove(token);
        if (task != null)
        {
            task.cancel(false);
        }
    }

    private void clearWaiting(long token)
    {
        if (waitingToken == token)
        {
            waitingToken = 0;
            waitingAgent = null;
        }
    }

    @Override
    public void close()
    {
        closed = true;
        deadlines.shutdownNow();
        for (ScheduledFuture<?> task : deadlineTasks.values())
        {
            task.cancel(false);
        }
        deadlineTasks.clear();
        if (bubble != null)
        {
            bubble.hide();
        }
    }
}
