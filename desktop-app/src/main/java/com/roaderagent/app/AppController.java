package com.roaderagent.app;

import com.roaderagent.connectors.ClaudeCodeIntegration;
import com.roaderagent.connectors.CodexIntegration;
import com.roaderagent.connectors.IntegrationResult;
import com.roaderagent.core.alert.Alert;
import com.roaderagent.core.alert.LatencyRecorder;
import com.roaderagent.core.alert.ThresholdMonitor;
import com.roaderagent.core.alert.ThresholdSettings;
import com.roaderagent.connectors.opencode.OpenCodeSessionView;
import com.roaderagent.core.discovery.ProcessCandidate;
import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.AgentSnapshot;
import com.roaderagent.core.domain.ContextInfo;
import com.roaderagent.core.domain.DiscoveryInfo;
import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.domain.InboundEvent;
import com.roaderagent.core.domain.ModelInfo;
import com.roaderagent.core.domain.PendingRecord;
import com.roaderagent.core.domain.SessionActivity;
import com.roaderagent.core.domain.SessionKey;
import com.roaderagent.core.settings.ModelReplySettings;
import com.roaderagent.core.domain.SessionSnapshot;
import com.roaderagent.core.engine.EngineConfig;
import com.roaderagent.core.engine.IngestResult;
import com.roaderagent.core.engine.SessionEngine;
import com.roaderagent.core.locate.LocateResult;
import com.roaderagent.core.locate.SessionLocator;
import com.roaderagent.core.locate.WindowBinding;
import com.roaderagent.core.locate.WindowSnapshot;
import com.roaderagent.core.model.ArkModelLibrary;
import com.roaderagent.core.model.ModelEntry;
import com.roaderagent.core.model.ModelImportReport;
import com.roaderagent.core.render.RenderTrigger;
import com.roaderagent.core.render.RendererStateResolver;
import com.roaderagent.core.render.RendererVisualState;
import com.roaderagent.core.role.ReplyFilterRules;
import com.roaderagent.core.role.ReplyLimits;
import com.roaderagent.core.role.ReplyMarkdown;
import com.roaderagent.core.role.RoleCard;
import com.roaderagent.core.role.RoleCardParseResult;
import com.roaderagent.core.role.RoleCardParser;
import com.roaderagent.core.role.RoleEventCategory;
import com.roaderagent.core.role.RoleLineService;
import com.roaderagent.core.settings.AppSettings;
import com.roaderagent.core.settings.ConnectorConfig;
import com.roaderagent.core.settings.StoredWindowBinding;
import com.roaderagent.core.store.InMemoryStore;
import com.roaderagent.core.store.RoaderStore;
import com.roaderagent.core.store.StoreSnapshot;
import com.roaderagent.core.util.Ids;
import com.roaderagent.ipc.NamedPipeServer;
import com.roaderagent.storage.SqliteStore;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.control.ButtonType;
import javafx.scene.control.TextArea;
import javafx.stage.Screen;
import javafx.util.Duration;

import java.awt.Desktop;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Composition root for the desktop main process. It owns the only SQLite writer, the hook
 * ingest gate, UI, tray, locator and renderer supervisor.
 */
public final class AppController
{
    private final AppPaths paths;
    private final String hookJarArgument;
    private final String rendererJarArgument;
    private final boolean noRenderer;
    private final boolean smokeTest;
    private boolean silentStartup;
    private final List<String> diagnostics = java.util.Collections.synchronizedList(new ArrayList<>());
    private final LatencyRecorder latency = new LatencyRecorder();
    private final RendererStateResolver stateResolver = new RendererStateResolver();
    private final RoleLineService roleLineService = new RoleLineService();
    private final AtomicBoolean shuttingDown = new AtomicBoolean();
    private final AtomicBoolean initialized = new AtomicBoolean();
    private final AtomicBoolean thresholdEvaluating = new AtomicBoolean();
    private final ThresholdMonitor thresholdMonitor = new ThresholdMonitor();
    private java.util.concurrent.ExecutorService backgroundIo;
    private volatile long roleVersion = 1;
    private volatile long modelConfigGeneration = 1;
    private volatile long modelGeneration = 1;
    private volatile RenderTrigger lastTrigger;
    private final com.roaderagent.core.render.TemporaryElevationWindow temporaryElevation =
            new com.roaderagent.core.render.TemporaryElevationWindow();
    private long pendingElevationGeneration;
    private java.util.function.Consumer<Boolean> pendingElevationCallback;
    private javafx.animation.PauseTransition elevationAckTimer;
    private javafx.animation.PauseTransition temporaryEndTimer;
    private volatile AvatarBounds avatarBounds;

    private RoaderStore store;
    private AppSettings settings;
    private SessionEngine engine;
    private List<ModelEntry> modelEntries = new ArrayList<>();
    private WindowsDesktop windows;
    private ArkModelLibrary modelLibrary;
    private ConnectorService connectorService;
    private HookIngestService hookIngest;
    private RendererSupervisor renderer;
    private InfoWindow infoWindow;
    private SettingsWindow settingsWindow;
    private BubbleWindow bubble;
    private TrayController tray;
    private NamedPipeServer pipeServer;
    private ScheduledExecutorService scheduler;
    private String pipeName;
    private CredentialStore credentials;
    private AsyncRoleLineService roleLineModel;
    private ReplyDisplayCoordinator replyDisplay;
    private OriginalConversationNavigator conversationNavigator;
    private StartupShortcutService startupShortcuts;
    private OpenCodeService openCode;
    private RegistrationDiscovery registrationDiscovery;
    private volatile boolean trayAvailable;
    private volatile boolean openCodeSourcePresent;
    private volatile java.util.Set<AgentKind> lastProcessPresence = java.util.Set.of();
    private volatile boolean acceptanceView;
    private volatile int acceptanceViewForeground;
    private volatile int acceptanceViewPermissions;

    public AppController(
            AppPaths paths,
            String hookJarArgument,
            String rendererJarArgument,
            boolean noRenderer,
            boolean smokeTest)
    {
        this.paths = paths;
        this.hookJarArgument = hookJarArgument;
        this.rendererJarArgument = rendererJarArgument;
        this.noRenderer = noRenderer;
        this.smokeTest = smokeTest;
    }

    /**
     * Marks this process as a login launch. A login launch never opens the panel or a dialog as
     * a side effect of a missing tray or renderer.
     *
     * @param silent true for --startup
     */
    public void setSilentStartup(boolean silent)
    {
        this.silentStartup = silent;
    }

    /**
     * Initializes storage and desktop services. Must run on the JavaFX thread.
     *
     * @throws Exception when startup fails
     */
    public void initialize() throws Exception
    {
        if (!initialized.compareAndSet(false, true))
        {
            return;
        }
        // The tray keeps the app reachable after the last window is hidden. Without this, hiding
        // the summary while a locator dialog closes can stop the JavaFX toolkit and the renderer.
        Platform.setImplicitExit(false);
        store = openStore();
        StoreSnapshot snapshot = store.loadSnapshot(50);
        settings = snapshot.settings() == null ? AppSettings.defaults() : snapshot.settings();
        if (settings.connectors == null)
        {
            settings.connectors = new ArrayList<>();
        }
        if (settings.windowBindings == null)
        {
            settings.windowBindings = new ArrayList<>();
        }
        if (settings.modelReply == null)
        {
            settings.modelReply = new ModelReplySettings();
        }
        if (settings.dndAllowedEventClasses == null)
        {
            settings.dndAllowedEventClasses = new ArrayList<>();
        }
        if (settings.dndMutedProjectKeys == null)
        {
            settings.dndMutedProjectKeys = new ArrayList<>();
        }
        if (settings.thresholdDedupKeys == null)
        {
            settings.thresholdDedupKeys = new ArrayList<>();
        }
        if (!ReplyLimits.isValid(settings.maxCharsPerLine, settings.maxLines))
        {
            diagnostics.add("输出上限配置无效，已回退默认 10 字 × 2 行");
            settings.maxCharsPerLine = ReplyLimits.DEFAULT_CHARS_PER_LINE;
            settings.maxLines = ReplyLimits.DEFAULT_LINES;
        }
        backgroundIo = Executors.newSingleThreadExecutor(runnable ->
        {
            Thread thread = new Thread(runnable, "roaderagent-background-io");
            thread.setDaemon(true);
            return thread;
        });
        modelEntries = new ArrayList<>(snapshot.modelEntries());
        windows = new WindowsDesktop();
        modelLibrary = new ArkModelLibrary(paths.modelsDirectory());
        loadBuiltinModels();
        loadLocalDevelopmentAvatar();
        engine = new SessionEngine(store, Clock.systemUTC(), new EngineConfig(50, 50000,
                Math.max(5, settings.pendingExpiryMinutes), 15, 500));
        RoleCard activeCard = snapshot.roleCards().stream()
                .filter(card -> card.id.equals(settings.activeRoleCardId))
                .findFirst()
                .orElse(RoleCard.neutral());
        engine.setActiveRoleCard(activeCard);
        conversationNavigator = OriginalConversationNavigator.production(engine);
        startupShortcuts = StartupShortcutService.forCurrentInstall(paths);
        credentials = new CredentialStore(paths.credentialsDirectory());
        roleLineModel = new AsyncRoleLineService(credentials);
        if (settings.testMode && !canEnableTestMode())
        {
            settings.testMode = false;
            saveSettingsQuietly();
        }
        registrationDiscovery = new RegistrationDiscovery(paths.registrationDirectory(), engine,
                () -> settings, diagnostics::add);
        openCode = new OpenCodeService(() -> settings, credentials, null,
                new OpenCodeService.Bridge()
                {
                    @Override
                    public void applyOpenCodeSnapshot(OpenCodeSessionView view, DiscoveryInfo info,
                            boolean createIfMissing)
                    {
                        AppController.this.applyOpenCodeSnapshot(view, info, createIfMissing);
                    }

                    @Override
                    public void ingestOpenCode(com.roaderagent.core.domain.InboundEvent event, boolean quiet)
                    {
                        AppController.this.ingestOpenCode(event, quiet);
                    }

                    @Override
                    public void reconcileOpenCode(SessionKey key, java.util.Set<String> requestIds)
                    {
                        if (engine.snapshot(key) != null)
                        {
                            engine.reconcilePendings(key, requestIds, Instant.now());
                        }
                    }

                    @Override
                    public void touchOpenCode(SessionKey key)
                    {
                        SessionSnapshot snapshot = engine.snapshot(key);
                        if (snapshot == null)
                        {
                            return;
                        }
                        Instant now = Instant.now();
                        if (snapshot.discovery().lastTrustedAt != null
                                && snapshot.discovery().lastTrustedAt.plusSeconds(10).isAfter(now))
                        {
                            return;
                        }
                        DiscoveryInfo info = snapshot.discovery().copy();
                        info.lastTrustedAt = now;
                        info.freshness = com.roaderagent.core.domain.Freshness.FRESH;
                        engine.updateDiscovery(key, info);
                    }

                    @Override
                    public void openCodeSourceUnavailable(String connectorId, String note)
                    {
                        boolean changed = openCodeSourcePresent;
                        openCodeSourcePresent = false;
                        engine.clearSourcePresence(AgentKind.OPENCODE);
                        if (connectorId != null && !connectorId.isBlank())
                        {
                            engine.markSourceUnavailable(connectorId, note, Instant.now());
                        }
                        if (changed)
                        {
                            Platform.runLater(AppController.this::refresh);
                        }
                    }

                    @Override
                    public void openCodeAlive(String connectorId)
                    {
                        engine.recordSourcePresence(AgentKind.OPENCODE, Instant.now());
                        if (!openCodeSourcePresent)
                        {
                            openCodeSourcePresent = true;
                            Platform.runLater(AppController.this::refresh);
                        }
                    }

                    @Override
                    public void openCodeIdle(String connectorId, boolean idle)
                    {
                        engine.recordSourceIdle(AgentKind.OPENCODE, idle);
                        Platform.runLater(AppController.this::refresh);
                    }

                    @Override
                    public void onOpenCodeStatus(OpenCodeService.Status status)
                    {
                        Platform.runLater(() -> onOpenCodeStatus(status));
                    }
                }, diagnostics::add);

        pipeName = settings.pipeName;
        if (pipeName == null || pipeName.isBlank())
        {
            pipeName = Ids.random("roaderagent");
            settings.pipeName = pipeName;
            saveSettings();
        }
        Path hookJar = paths.hookBridgeJar(hookJarArgument);
        try
        {
            hookJar = ManagedHookBridge.install(hookJar, paths.hookBridgeDirectory());
        }
        catch (java.io.IOException exception)
        {
            diagnostics.add("Hook 桥托管副本准备失败，沿用成品内路径："
                    + exception.getClass().getSimpleName());
            hookJar = paths.hookBridgeJar(hookJarArgument);
        }
        connectorService = new ConnectorService(settings, store, pipeName, hookJar,
                paths.registrationDirectory().toString(), null, null);
        hookIngest = new HookIngestService(engine, () -> settings, windows::isFullscreen);
        upgradeAuthorizedCodexHooks();

        infoWindow = new InfoWindow(this);
        infoWindow.setOnHidden(() ->
        {
            if (replyDisplay != null)
            {
                replyDisplay.onPanelClosed();
            }
        });
        settingsWindow = new SettingsWindow(this);
        bubble = new BubbleWindow(windows, new BubbleWindow.Actions()
        {
            @Override
            public void openPanel(ReplyDisplayContent content)
            {
                Platform.runLater(() ->
                {
                    showInfo();
                    infoWindow.refresh();
                });
            }

            @Override
            public void view(ReplyDisplayContent content)
            {
                replyDisplay.viewOriginal(content);
            }

            @Override
            public void markRead(ReplyDisplayContent content)
            {
                Alert alert = alertFor(content);
                if (alert != null && alert.pendingKey() != null)
                {
                    AppController.this.markRead(alert.pendingKey());
                }
            }

            @Override
            public void collapse(ReplyDisplayContent content)
            {
                Alert alert = alertFor(content);
                if (alert != null && alert.pendingKey() != null)
                {
                    AppController.this.collapse(alert.pendingKey());
                }
            }

            @Override
            public void hidden(long token)
            {
                if (replyDisplay != null)
                {
                    replyDisplay.onBubbleHidden(token);
                }
            }
        });
        replyDisplay = new ReplyDisplayCoordinator(this, bubble);
        tray = new TrayController(this);
        boolean trayInstalled = tray.install();
        diagnostics.add("托盘：" + (trayInstalled ? "可用" : "不可用"));
        trayAvailable = trayInstalled;
        startPipe();
        if (noRenderer)
        {
            diagnostics.add("渲染进程：已通过 --no-renderer 禁用，使用图标降级");
        }
        else
        {
            startRenderer();
        }
        startScheduler();
        openCode.start();
        scheduleRegistrationRefresh();
        refresh();
        if (smokeTest)
        {
            runSmokeTest();
        }
        else if (!trayInstalled && !silentStartup)
        {
            showInfo();
        }
    }

    /**
     * Imports the repository-local Ray sample when it is present. This keeps the ignored
     * development-test atlas available in the avatar picker on this machine without shipping it
     * in the public package. The very first launch with no explicit avatar choice binds it so the
     * user sees Ray instead of the built-in default; a later explicit built-in selection is kept.
     */
    /**
     * Upgrades only RoaderAgent's own Codex hook entries when the connector is already
     * authorized. Existing user hooks and approval policy are preserved. Adding the
     * PreModelRequest observation changes native trust, so the status explicitly asks the
     * user to confirm it in Codex's interactive /hooks screen.
     */
    private void upgradeAuthorizedCodexHooks()
    {
        ConnectorConfig codex = settings.findConnectorForAgent(AgentKind.CODEX_CLI.wireName())
                .orElse(null);
        if (codex == null || !codex.hookEnabled)
        {
            return;
        }
        try
        {
            IntegrationResult result = connectorService.enable(AgentKind.CODEX_CLI, false);
            if (result.status() == IntegrationResult.Status.ENABLED)
            {
                diagnostics.add("Codex Hook 已升级到 v3.0 观察项；请在 Codex /hooks 重新信任"
                        + " PreModelRequest 后执行计数才会生效");
                codex.lastStatus = "已升级观察项；等待 /hooks 重新信任 PreModelRequest";
                saveSettingsQuietly();
            }
            else if (result.status() == IntegrationResult.Status.FAILED
                    || result.status() == IntegrationResult.Status.INVALID_CONFIG)
            {
                diagnostics.add("Codex Hook 升级未写入：" + result.message());
            }
        }
        catch (RuntimeException exception)
        {
            diagnostics.add("Codex Hook 升级异常：" + exception.getClass().getSimpleName());
        }
    }

    /**
     * Prepares the four bundled animations through the existing atlas importer and managed
     * cache, then merges them with stored and local entries by normalized played frames.
     */
    private void loadBuiltinModels()
    {
        try
        {
            List<ModelEntry> builtins = com.roaderagent.core.model.BuiltinModelProvisioner.prepare(
                    getClass().getClassLoader(), paths.modelsDirectory(),
                    new com.roaderagent.core.model.FrameModelLibrary());
            List<ModelEntry> merged = new ArrayList<>();
            for (ModelEntry builtin : builtins)
            {
                ModelEntry stored = modelEntries.stream()
                        .filter(entry -> entry.key.equals(builtin.key) && entry.loadable)
                        .findFirst()
                        .orElse(null);
                merged.add(!builtin.loadable && stored != null ? stored : builtin);
            }
            merged.addAll(modelEntries);
            applyModelEntries(merged, "内置动态头像");
        }
        catch (RuntimeException exception)
        {
            diagnostics.add("内置动态头像准备失败：" + exception.getClass().getSimpleName());
        }
    }

    /**
     * Stores an ordered model list after de-duplicating by normalized played frames and migrates
     * a saved selection through the alias map.
     *
     * @param entries ordered entries, bundled or canonical entries first
     * @param label diagnostic label
     */
    private void applyModelEntries(List<ModelEntry> entries, String label)
    {
        com.roaderagent.core.model.ModelLibraryDeduplicator.Result result =
                com.roaderagent.core.model.ModelLibraryDeduplicator.dedupe(entries);
        modelEntries = new ArrayList<>(result.entries());
        String canonical = result.canonicalKey(settings.activeModelKey);
        boolean selectionChanged = canonical != null
                && !canonical.equals(settings.activeModelKey);
        if (selectionChanged)
        {
            settings.activeModelKey = canonical;
        }
        store.saveModelEntries(modelEntries);
        if (selectionChanged)
        {
            saveSettings();
        }
        if (result.removed() > 0)
        {
            diagnostics.add(label + "去重：" + result.removed() + " 条重复画面与时序已合并");
        }
    }

    private void loadLocalDevelopmentAvatar()
    {
        Path sample = findLocalDevelopmentAvatar();
        if (sample == null)
        {
            return;
        }
        try
        {
            ModelImportReport report = modelLibrary.importPath(sample);
            if (report.entries.isEmpty())
            {
                diagnostics.add("本地莱伊头像未导入：" + String.join("；", report.failures));
                return;
            }
            for (ModelEntry entry : report.entries)
            {
                modelEntries.removeIf(existing -> existing.key.equals(entry.key));
                modelEntries.add(entry);
            }
            modelGeneration++;
            applyModelEntries(modelEntries, "莱伊样例");
            if (settings.activeModelKey != null && !settings.activeModelKey.isBlank())
            {
                if (!settings.avatarChoiceInitialized)
                {
                    settings.avatarChoiceInitialized = true;
                    saveSettings();
                }
            }
            else if (!settings.avatarChoiceInitialized)
            {
                ModelEntry ray = report.entries.stream()
                        .filter(ModelEntry::isAnimationCapable)
                        .findFirst()
                        .orElse(report.entries.get(0));
                String rayFingerprint = com.roaderagent.core.model.FrameFingerprint
                        .compute(ray).orElse(null);
                ModelEntry kept = modelEntries.stream()
                        .filter(entry -> entry.key.equals(ray.key)
                                || (rayFingerprint != null && rayFingerprint.equals(
                                entry.frameFingerprint)))
                        .findFirst()
                        .orElse(null);
                if (kept != null && kept.loadable)
                {
                    settings.activeModelKey = kept.key;
                    settings.avatarChoiceInitialized = true;
                    saveSettings();
                }
            }
            diagnostics.add("本地莱伊头像已加入可选列表：" + report.summary());
        }
        catch (Exception exception)
        {
            diagnostics.add("本地莱伊头像导入失败：" + exception.getClass().getSimpleName());
        }
    }

    private Path findLocalDevelopmentAvatar()
    {
        List<Path> candidates = new ArrayList<>();
        candidates.add(Path.of("characters", "models", "ray", "animations"));
        candidates.add(paths.applicationDirectory()
                .resolve("characters/models/ray/animations"));
        candidates.add(paths.applicationDirectory()
                .resolve("../../characters/models/ray/animations"));
        for (Path candidate : candidates)
        {
            Path normalized = candidate.toAbsolutePath().normalize();
            if (Files.isRegularFile(normalized.resolve("idle-floating-blink.json")))
            {
                return normalized;
            }
        }
        return null;
    }

    private RoaderStore openStore()
    {
        try
        {
            SqliteStore sqlite = new SqliteStore(paths.databaseFile());
            sqlite.initialize();
            diagnostics.add("存储：SQLite " + paths.databaseFile());
            return sqlite;
        }
        catch (RuntimeException exception)
        {
            diagnostics.add("存储：SQLite 不可写，降级为内存（重启不恢复）："
                    + exception.getClass().getSimpleName());
            InMemoryStore memory = new InMemoryStore();
            memory.initialize();
            return memory;
        }
    }

    private void startPipe()
    {
        if (pipeServer != null)
        {
            return;
        }
        try
        {
            pipeServer = new NamedPipeServer(pipeName, this::onPipePayload,
                    message ->
                    {
                        diagnostics.add("pipe: " + message);
                        System.err.println("[roaderagent] pipe: " + message);
                    });
            pipeServer.start();
            diagnostics.add("命名管道：" + pipeServer.fullName() + "（仅当前用户）");
        }
        catch (Exception exception)
        {
            diagnostics.add("命名管道启动失败：" + exception.getMessage());
        }
    }

    private void onPipePayload(byte[] payload)
    {
        long startNanos = System.nanoTime();
        HookIngestService.Result result;
        try
        {
            result = hookIngest.ingest(payload);
        }
        catch (RuntimeException exception)
        {
            latency.recordLost();
            diagnostics.add("事件处理异常：" + exception.getClass().getSimpleName());
            return;
        }
        if (result.result() == null)
        {
            diagnostics.add("事件被拒绝：" + result.diagnostic());
            if (result.highPriority())
            {
                latency.recordLost();
            }
            return;
        }
        markConnectorEffective(result.result());
        publish(result.result(), result.highPriority(), startNanos);
    }

    private void publish(IngestResult ingestResult, boolean highPriority, long startNanos)
    {
        Alert alert = ingestResult.alert();
        try
        {
            Platform.runLater(() ->
            {
                try
                {
                    // Facts and counts are committed by the engine before this task runs. Publish
                    // the Agent projection first, then decide whether this event may own a
                    // visible reminder. A counted-only permission request therefore never
                    // triggers the one-shot pet action or a temporary elevation.
                    refresh();
                    if (alert != null)
                    {
                        if (!alert.bubbleAllowed())
                        {
                            diagnostics.add("气泡未弹出：" + (alert.suppressionReason() == null
                                    ? "提醒规则抑制" : alert.suppressionReason()));
                        }
                        else if (infoWindow != null && infoWindow.isShowing())
                        {
                            diagnostics.add("Agent 面板已展开：回复气泡仍按事件显示");
                        }
                        boolean accepted = false;
                        try
                        {
                            accepted = replyDisplay.handleAlert(alert,
                                    infoWindow != null && infoWindow.isShowing(),
                                    settings.petVisible);
                        }
                        catch (RuntimeException exception)
                        {
                            diagnostics.add("回复显示失败："
                                    + exception.getClass().getSimpleName());
                        }
                        if (accepted)
                        {
                            applyReminderPresentation(alert);
                            updateRenderer(engine.agentSnapshots());
                        }
                        replyDisplay.revalidatePending();
                    }
                    else
                    {
                        replyDisplay.revalidatePending();
                    }
                    if (highPriority)
                    {
                        latency.record(startNanos, System.nanoTime());
                    }
                }
                catch (RuntimeException exception)
                {
                    if (highPriority)
                    {
                        latency.recordLost();
                    }
                    diagnostics.add("UI 更新失败：" + exception.getClass().getSimpleName());
                }
            });
        }
        catch (IllegalStateException exception)
        {
            if (highPriority)
            {
                latency.recordLost();
            }
        }
    }

    /**
     * Turns a committed alert into at most one one-shot pet action and a short, non-activating
     * elevation. Suppressed reminders (full-screen or DND) stay in history and the badge only.
     *
     * @param alert committed alert
     */
    private void applyReminderPresentation(Alert alert)
    {
        if (!alert.bubbleAllowed())
        {
            lastTrigger = null;
            return;
        }
        long now = System.currentTimeMillis();
        RenderTrigger trigger = RenderTrigger.fromEvent(alert.eventKey(), alert.kind(), now);
        if (trigger != null)
        {
            lastTrigger = trigger;
        }
    }

    private void markConnectorEffective(IngestResult result)
    {
        if (result == null || result.event() == null)
        {
            return;
        }
        String connectorId = result.event().sessionKey().connectorId();
        settings.findConnector(connectorId).ifPresent(config ->
        {
            if (!"已生效".equals(config.lastStatus))
            {
                config.lastStatus = "已生效（收到可信事件）";
                saveSettingsQuietly();
            }
        });
    }

    private void saveSettingsQuietly()
    {
        try
        {
            saveSettings();
        }
        catch (RuntimeException exception)
        {
            diagnostics.add("设置保存失败：" + exception.getClass().getSimpleName());
        }
    }

    private void ingestOpenCode(com.roaderagent.core.domain.InboundEvent event, boolean quiet)
    {
        long startNanos = System.nanoTime();
        try
        {
            IngestResult result = engine.ingest(event,
                    com.roaderagent.core.alert.AlertSettings.from(settings),
                    windows.isFullscreen(), quiet);
            boolean high = result.alert() != null
                    && result.alert().priority() == com.roaderagent.core.alert.AlertPriority.HIGH;
            markConnectorEffective(result);
            publish(result, high, startNanos);
        }
        catch (RuntimeException exception)
        {
            diagnostics.add("OpenCode 事件写入失败：" + exception.getClass().getSimpleName());
        }
    }

    private void applyOpenCodeSnapshot(OpenCodeSessionView view, DiscoveryInfo info,
            boolean createIfMissing)
    {
        SessionKey key = new SessionKey(AgentKind.OPENCODE, connectorIdFor(AgentKind.OPENCODE),
                view.id());
        if (!createIfMissing && engine.snapshot(key) == null)
        {
            return;
        }
        ModelInfo model = view.model() == null ? null
                : new ModelInfo(view.model(), "OpenCode 本机服务", view.updatedAt(),
                "来源会话快照");
        ContextInfo context = view.context();
        // The active-session list proves that the source knows this session, not that it is
        // executing. Execution requires a trusted current event. Inactive snapshot entries are
        // authoritatively idle; they must not keep a stale RUNNING state alive.
        engine.recordSourcePresence(AgentKind.OPENCODE, Instant.now());
        SessionActivity activity = view.activeSession() ? null : SessionActivity.IDLE;
        engine.applySourceSnapshot(key, view.projectName(), view.directory(), model, context,
                view.quotas(), activity, view.outcome(),
                view.outcome() == null ? null : view.outcome().displayName(), info, Instant.now());
    }

    private String connectorIdFor(AgentKind agent)
    {
        return settings.findConnectorForAgent(agent.wireName())
                .map(config -> config.connectorId).orElse("");
    }

    private void onOpenCodeStatus(OpenCodeService.Status status)
    {
        ConnectorConfig connector = settings.findConnectorForAgent(AgentKind.OPENCODE.wireName())
                .orElse(null);
        if (connector != null)
        {
            connector.lastStatus = status.state().name() + " · " + status.detail();
            connector.serviceVersion = status.version();
            connector.serviceCapabilities = openCode == null ? null : openCode.capabilities();
            if (status.state() == OpenCodeService.State.CONNECTED)
            {
                connector.authStatus = "已认证";
            }
            else if (status.state() == OpenCodeService.State.AUTH_REQUIRED)
            {
                connector.authStatus = "需要口令";
            }
            saveSettingsQuietly();
        }
        diagnostics.add("OpenCode 状态：" + status.state() + " · " + status.detail());
        refreshTrayOnly();
    }

    private void startRenderer()
    {
        javafx.geometry.Rectangle2D bounds = Screen.getPrimary().getVisualBounds();
        double x = settings.petX >= 0 ? settings.petX : bounds.getMaxX() - 300;
        double y = settings.petY >= 0 ? settings.petY : bounds.getMaxY() - 380;
        renderer = new RendererSupervisor(
                RendererSupervisor.javaExecutable(true),
                paths.rendererJar(rendererJarArgument),
                x,
                y,
                RendererVisualState.normalizeSize(settings.petSizeDip),
                new RendererSupervisor.Listener()
                {
                    @Override
                    public void onState(RendererSupervisor.State state, String detail)
                    {
                        diagnostics.add("渲染状态：" + state + " · " + detail);
                        Platform.runLater(() ->
                        {
                            if (state == RendererSupervisor.State.RUNNING)
                            {
                                refresh();
                            }
                            else
                            {
                                endTemporaryElevation();
                                refreshTrayOnly();
                            }
                        });
                    }

                    @Override
                    public void onElevationAck(long generation)
                    {
                        AppController.this.onElevationAck(generation);
                    }

                    @Override
                    public void onClick()
                    {
                        Platform.runLater(AppController.this::toggleInfo);
                    }

                    @Override
                    public void onMove(double moveX, double moveY)
                    {
                        Platform.runLater(() ->
                        {
                            settings.petX = moveX;
                            settings.petY = moveY;
                            updateAvatarBoundsFromSettings();
                            if (infoWindow != null)
                            {
                                infoWindow.onPetMoved(moveX, moveY);
                            }
                            syncBubbleToAvatar();
                        });
                    }

                    @Override
                    public void onDrag(double dragX, double dragY)
                    {
                        Platform.runLater(() ->
                        {
                            settings.petX = dragX;
                            settings.petY = dragY;
                            updateAvatarBoundsFromSettings();
                            if (infoWindow != null)
                            {
                                infoWindow.onPetMoved(dragX, dragY);
                            }
                            syncBubbleToAvatar();
                            saveSettings();
                        });
                    }

                    @Override
                    public void onEscape()
                    {
                        Platform.runLater(() ->
                        {
                            if (infoWindow != null)
                            {
                                infoWindow.hide();
                            }
                        });
                    }

                    @Override
                    public void onSettings()
                    {
                        Platform.runLater(AppController.this::showSettings);
                    }

                    @Override
                    public void onBounds(double boundsX, double boundsY, double width,
                            double height, double windowWidth, double windowHeight,
                            double scale, int size)
                    {
                        Platform.runLater(() ->
                        {
                            avatarBounds = new AvatarBounds(boundsX, boundsY, width, height,
                                    windowWidth, windowHeight, scale, size);
                            if (infoWindow != null && infoWindow.isShowing())
                            {
                                infoWindow.onPetMoved(boundsX, boundsY);
                            }
                            syncBubbleToAvatar();
                        });
                    }
                },
                message ->
                {
                    diagnostics.add(message);
                    System.err.println("[roaderagent] " + message);
                });
        renderer.start();
    }

    private void startScheduler()
    {
        scheduler = Executors.newSingleThreadScheduledExecutor(runnable ->
        {
            Thread thread = new Thread(runnable, "roaderagent-maintenance");
            thread.setDaemon(true);
            return thread;
        });
        scheduler.scheduleAtFixedRate(() ->
        {
            try
            {
                engine.refreshFreshness(Instant.now());
                engine.expireStale(Instant.now());
                Platform.runLater(this::refresh);
            }
            catch (RuntimeException exception)
            {
                diagnostics.add("维护任务异常：" + exception.getClass().getSimpleName());
            }
        }, 60, 60, TimeUnit.SECONDS);
        scheduler.scheduleWithFixedDelay(() ->
        {
            try
            {
                if (settings.dndEnabled && replyDisplay != null)
                {
                    Platform.runLater(() -> replyDisplay.invalidateCurrent("suppressed"));
                }
            }
            catch (RuntimeException exception)
            {
                diagnostics.add("抑制检查异常：" + exception.getClass().getSimpleName());
            }
        }, 2, 2, TimeUnit.SECONDS);
        scheduler.scheduleAtFixedRate(() ->
        {
            try
            {
                Instant cutoff = Instant.now().minus(java.time.Duration.ofDays(Math.max(1, settings.retentionDays)));
                engine.trim(cutoff, 5000);
            }
            catch (RuntimeException exception)
            {
                diagnostics.add("清理任务异常：" + exception.getClass().getSimpleName());
            }
        }, 6, 6, TimeUnit.HOURS);
    }

    private void scheduleRegistrationRefresh()
    {
        scheduler.scheduleWithFixedDelay(() ->
        {
            try
            {
                RegistrationDiscovery.Result result = registrationDiscovery.refresh();
                java.util.Set<AgentKind> present = new java.util.HashSet<>();
                for (ProcessCandidate candidate : result.candidates())
                {
                    AgentKind.fromWire(candidate.agentName()).ifPresent(present::add);
                }
                engine.recordProcessPresence(present, Instant.now());
                boolean presenceChanged = !present.equals(lastProcessPresence);
                lastProcessPresence = present;
                if (result.registered() > 0 || presenceChanged || result.rejected() > 0)
                {
                    Platform.runLater(this::refresh);
                }
            }
            catch (RuntimeException exception)
            {
                diagnostics.add("登记复查异常：" + exception.getClass().getSimpleName());
            }
        }, 2, 10, TimeUnit.SECONDS);
    }

    private void runSmokeTest()
    {
        Platform.runLater(() ->
        {
            showInfo();
            String line = "SMOKE_OK agents=" + engine.agentSnapshots().size()
                    + " data=" + paths.dataDirectory();
            System.out.println(line);
            try
            {
                Files.writeString(paths.dataDirectory().resolve("smoke-result.txt"),
                        line + System.lineSeparator());
            }
            catch (java.io.IOException exception)
            {
                diagnostics.add("烟测结果写入失败：" + exception.getClass().getSimpleName());
            }
            PauseTransition pause = new PauseTransition(Duration.seconds(2));
            pause.setOnFinished(event -> exit());
            pause.play();
        });
    }

    /**
     * Refreshes the panel, renderer and tray from one engine snapshot set.
     */
    public void refresh()
    {
        if (!Platform.isFxApplicationThread())
        {
            Platform.runLater(this::refresh);
            return;
        }
        List<AgentSnapshot> agents = engine.agentSnapshots();
        List<SessionSnapshot> snapshots = engine.snapshotAll();
        if (Boolean.getBoolean("roaderagent.renderer.diagnostics"))
        {
            StringBuilder summary = new StringBuilder("[roaderagent] agents=");
            for (AgentSnapshot agent : agents)
            {
                summary.append(agent.displayName()).append(':').append(agent.status())
                        .append(':').append(agent.runningCount()).append('/')
                        .append(agent.permissionPendingCount()).append(";");
            }
            System.out.println(summary);
        }
        updateRenderer(agents);
        refreshTrayOnly();
        if (infoWindow != null && infoWindow.isShowing())
        {
            infoWindow.refresh();
        }
        if (settingsWindow != null && settingsWindow.isShowing())
        {
            settingsWindow.refresh();
        }
        if (replyDisplay != null)
        {
            replyDisplay.revalidatePending();
        }
        evaluateThresholds(snapshots);
    }

    private void refreshTrayOnly()
    {
        if (tray == null)
        {
            return;
        }
        List<AgentSnapshot> agents = engine.agentSnapshots();
        String rendererLabel = renderer == null ? "未启用"
                : renderer.state() + (renderer.detail() == null ? "" : "：" + renderer.detail());
        tray.refresh(settings, agents, rendererLabel,
                replyDisplay == null ? "" : replyDisplay.trayStatusText());
    }

    private void updateRenderer(List<AgentSnapshot> agents)
    {
        if (renderer != null)
        {
            ModelEntry model = modelEntries.stream()
                    .filter(entry -> entry.key.equals(settings.activeModelKey))
                    .findFirst()
                    .orElse(null);
            long nowMillis = System.currentTimeMillis();
            RenderTrigger trigger = lastTrigger;
            if (trigger != null && nowMillis - trigger.atMillis() > 15000)
            {
                lastTrigger = null;
                trigger = null;
            }
            String elevationId = temporaryElevation.active(nowMillis)
                    ? "temporary-reminder" : null;
            long until = elevationId == null ? 0 : temporaryElevation.deadlineMillis();
            RendererVisualState visual = stateResolver.resolveAgents(agents, model,
                    renderer.isAvailable(), Instant.now(), trigger, modelGeneration,
                    elevationId, until, settings.petAlwaysOnTop,
                    temporaryElevation.generation())
                    .withSizeDip(settings.petSizeDip);
            renderer.send(visual);
            renderer.setVisible(settings.petVisible);
        }
    }

    /**
     * Marks the Agent panel as a Windows tool window so it does not create a separate taskbar
     * entry or behave like another application.
     *
     * @param stage panel stage
     */
    public void applyToolWindow(javafx.stage.Stage stage)
    {
        if (windows != null && stage != null)
        {
            windows.applyToolWindow(stage);
        }
    }

    /**
     * Shows the single Agent monitoring panel. Legacy callers open the same instance.
     */
    public void showPanel()
    {
        showInfo();
    }

    /**
     * Shows the compact Agent monitoring panel.
     */
    public void showInfo()
    {
        if (infoWindow != null)
        {
            if (replyDisplay != null)
            {
                replyDisplay.onPanelOpened();
            }
            infoWindow.show();
        }
    }

    /**
     * Toggles the compact card from an avatar click. One avatar click opens it and a second click
     * closes it without starting another alert.
     */
    public void toggleInfo()
    {
        if (infoWindow == null)
        {
            return;
        }
        if (infoWindow.isShowing() && infoWindow.isFocused())
        {
            infoWindow.hide();
        }
        else
        {
            showInfo();
        }
    }

    /**
     * Returns the latest avatar rectangle reported by the renderer, or a settings-derived
     * rectangle when the renderer has not reported one yet.
     *
     * @return avatar bounds in JavaFX DIP coordinates
     */
    public AvatarBounds avatarBounds()
    {
        AvatarBounds current = avatarBounds;
        if (current != null)
        {
            return current;
        }
        int size = RendererVisualState.normalizeSize(settings.petSizeDip);
        double x = settings.petX;
        double y = settings.petY;
        if (x < 0 || y < 0)
        {
            javafx.geometry.Rectangle2D bounds = Screen.getPrimary().getVisualBounds();
            x = bounds.getMaxX() - size - 16;
            y = bounds.getMaxY() - size - 16;
        }
        return new AvatarBounds(x, y, size, size, size, size, 1.0, size);
    }

    private void updateAvatarBoundsFromSettings()
    {
        int size = RendererVisualState.normalizeSize(settings.petSizeDip);
        double windowX = settings.petX;
        double windowY = settings.petY;
        if (windowX >= 0 && windowY >= 0)
        {
            AvatarBounds current = avatarBounds;
            double windowWidth = current == null ? size : current.windowWidth();
            double windowHeight = current == null ? size : current.windowHeight();
            // settings.petX/petY are the native renderer window origin. The visible avatar is
            // centred when count text makes the window wider, so keep the avatar anchor at the
            // same screen position while the panel and bubble follow a drag.
            double avatarX = windowX + (windowWidth - size) / 2.0;
            avatarBounds = new AvatarBounds(avatarX, windowY, size, size, windowWidth,
                    windowHeight, current == null ? 1.0 : current.scale(), size);
        }
    }

    private void syncBubbleToAvatar()
    {
        if (bubble == null || !bubble.isVisible())
        {
            return;
        }
        AvatarBounds current = avatarBounds();
        bubble.onAvatarMoved(current.x(), current.y(), current.width(), current.height(),
                Math.max(0, current.windowHeight() - current.height()));
    }

    /**
     * Applies a discrete avatar size immediately and persists it.
     *
     * @param sizeDip 40, 48, 56 or 72
     */
    public void setPetSizeDip(int sizeDip)
    {
        int normalized = RendererVisualState.normalizeSize(sizeDip);
        if (settings.petSizeDip == normalized)
        {
            return;
        }
        settings.petSizeDip = normalized;
        saveSettings();
        if (renderer != null)
        {
            renderer.setSizeDip(normalized);
        }
        updateAvatarBoundsFromSettings();
        if (infoWindow != null && infoWindow.isShowing())
        {
            infoWindow.onPetMoved(settings.petX, settings.petY);
        }
        syncBubbleToAvatar();
        refresh();
    }

    /**
     * Shows the independent settings window. Repeated calls focus the same instance.
     */
    public void showSettings()
    {
        if (infoWindow != null && infoWindow.isShowing())
        {
            infoWindow.hide();
        }
        if (settingsWindow != null)
        {
            settingsWindow.show();
        }
    }

    /**
     * Toggles the pet window.
     *
     * @param visible visibility
     */
    public void setPetVisible(boolean visible)
    {
        settings.petVisible = visible;
        saveSettings();
        if (visible)
        {
            if (renderer == null || renderer.state() == RendererSupervisor.State.UNAVAILABLE)
            {
                if (renderer != null)
                {
                    renderer.close();
                    renderer = null;
                }
                startRenderer();
            }
            else
            {
                renderer.setVisible(true);
                renderer.reveal();
            }
        }
        else if (renderer != null)
        {
            renderer.setVisible(false);
        }
        if (!visible && replyDisplay != null)
        {
            replyDisplay.onPetHidden();
        }
        if (!visible)
        {
            endTemporaryElevation();
        }
        refresh();
    }

    /**
     * Saves settings.
     */
    public void saveSettings()
    {
        settings.updatedAt = Instant.now();
        store.saveSettings(settings);
    }

    public void markRead(String pendingKey)
    {
        engine.markRead(pendingKey);
        refresh();
    }

    public void markAllRead(SessionKey key)
    {
        engine.markAllRead(key);
        refresh();
    }

    public void collapse(String pendingKey)
    {
        engine.setBubbleCollapsed(pendingKey, true);
        refresh();
    }

    /**
     * Records the user's explicit confirmation that a request was denied or handled in the
     * native tool. This is local confirmation, not source-reported approval evidence.
     *
     * @param pendingKey pending key
     */
    public void confirmHandled(String pendingKey)
    {
        engine.confirmHandled(pendingKey);
        refresh();
    }

    /**
     * Enables a connector after UI confirmation.
     *
     * @param agent agent kind
     * @param installStatusLine install a status line if none exists
     */
    public void enableConnector(AgentKind agent, boolean installStatusLine)
    {
        IntegrationResult result = connectorService.enable(agent, installStatusLine);
        showMessage("接入设置", result.fullMessage());
        refresh();
    }

    /**
     * Disables a connector.
     *
     * @param connectorId connector id
     */
    public void disableConnector(String connectorId)
    {
        IntegrationResult result = connectorService.disable(connectorId);
        settings.findConnector(connectorId).ifPresent(config ->
        {
            engine.markSourceUnavailable(connectorId, "授权已撤销", Instant.now());
            AgentKind.fromWire(config.agent).ifPresent(engine::clearSourcePresence);
        });
        if (replyDisplay != null)
        {
            replyDisplay.revalidatePending();
        }
        clearEnhancementWhenNoAuthorizedSource();
        showMessage("撤销接入", result.fullMessage());
        refresh();
    }

    private void clearEnhancementWhenNoAuthorizedSource()
    {
        if (settings.modelReply != null && settings.modelReply.enhancementEnabled)
        {
            settings.modelReply.enhancementEnabled = false;
            settings.modelReply.enhancementEndpoint = null;
            modelConfigGeneration++;
            saveSettingsQuietly();
            if (replyDisplay != null)
            {
                replyDisplay.onConfigurationChanged(false);
            }
            diagnostics.add("接入授权变化，事件上下文增强同步停用");
        }
    }

    /**
     * Disables the event-context consent after the user changes an authorized workspace scope.
     * The user may explicitly re-confirm on the current configuration.
     */
    public void onAuthorizationScopeChanged()
    {
        clearEnhancementWhenNoAuthorizedSource();
        refresh();
    }

    /**
     * Re-checks installed hook markers in the user's configuration files.
     */
    public void refreshConnectorStatus()
    {
        for (ConnectorConfig config : settings.connectors)
        {
            AgentKind agent = AgentKind.fromWire(config.agent).orElse(null);
            if (agent == AgentKind.OPENCODE)
            {
                OpenCodeService.Status status = openCode == null ? null : openCode.status();
                config.lastStatus = status == null ? "未启动"
                        : status.state() + " · " + status.detail();
                continue;
            }
            if (!config.hookEnabled || agent == null || config.settingsPath == null)
            {
                continue;
            }
            boolean installed;
            if (agent == AgentKind.CLAUDE_CODE)
            {
                installed = new ClaudeCodeIntegration().isInstalled(
                        Path.of(config.settingsPath), config.connectorId);
            }
            else
            {
                installed = new CodexIntegration().isInstalled(
                        Path.of(config.settingsPath), config.connectorId);
            }
            if (!installed)
            {
                config.lastStatus = "条目缺失（可能被外部修改）";
            }
            else if (config.lastStatus == null || config.lastStatus.isBlank()
                    || config.lastStatus.startsWith("条目"))
            {
                config.lastStatus = agent == AgentKind.CODEX_CLI
                        ? "条目已安装；等待 /hooks 原生信任或可信事件"
                        : "条目已安装；等待受支持会话产生可信事件";
            }
        }
        saveSettings();
        refresh();
    }

    /**
     * Parses a role card text.
     *
     * @param text card text
     * @param format format hint or null
     * @return parse result
     */
    public RoleCardParseResult parseRoleCard(String text, String format)
    {
        return RoleCardParser.parse(text, format, null);
    }

    /**
     * Saves and activates a role card.
     *
     * @param card card
     */
    public void saveRoleCard(RoleCard card)
    {
        store.saveRoleCard(card);
        settings.activeRoleCardId = card.id;
        engine.setActiveRoleCard(card);
        roleVersion++;
        saveSettings();
        if (replyDisplay != null)
        {
            replyDisplay.onConfigurationChanged(false);
        }
        refresh();
    }

    /**
     * Saves pet model settings. Replacing the endpoint requires a new key so the old key is
     * never sent to a different host.
     *
     * @param enabled whether model replies are enabled
     * @param endpoint explicit HTTPS Chat Completions endpoint
     * @param model model id
     * @param apiKey new key, null or blank to keep the current key
     * @return safe status message
     */
    public String saveModelReply(boolean enabled, String endpoint, String model, String apiKey)
    {
        if (settings.modelReply == null)
        {
            settings.modelReply = new ModelReplySettings();
        }
        ModelReplySettings current = settings.modelReply;
        String normalizedEndpoint = endpoint == null ? null : endpoint.strip();
        String oldEndpoint = current.endpoint;
        boolean endpointChanged = normalizedEndpoint != null && oldEndpoint != null
                && !normalizedEndpoint.isBlank() && !normalizedEndpoint.equals(oldEndpoint);
        boolean hasNewKey = apiKey != null && !apiKey.isBlank();
        if (normalizedEndpoint != null && !normalizedEndpoint.isBlank())
        {
            try
            {
                java.net.URI uri = java.net.URI.create(normalizedEndpoint);
                String path = uri.getPath();
                if (path == null || !path.endsWith("/chat/completions"))
                {
                    return "端点必须是完整的 .../chat/completions URL，不能只填服务根地址";
                }
            }
            catch (IllegalArgumentException exception)
            {
                return "端点格式无效";
            }
        }
        if (enabled)
        {
            if (normalizedEndpoint == null || !normalizedEndpoint.startsWith("https://"))
            {
                return "启用模型回复时必须使用明确的 HTTPS Chat Completions 端点";
            }
            if (model == null || model.isBlank())
            {
                return "启用模型回复前请填写模型标识";
            }
        }
        boolean credentialTargetMismatch = current.credentialRef != null
                && !current.credentialRef.isBlank()
                && normalizedEndpoint != null
                && !normalizedEndpoint.equals(current.credentialEndpoint);
        if (enabled && !hasNewKey && (endpointChanged || credentialTargetMismatch))
        {
            return "端点与已绑定 Key 的目标不一致；请重新输入 Key，避免把旧凭据发送到新目标";
        }
        if (hasNewKey)
        {
            String reference = current.credentialRef;
            if (endpointChanged || reference == null || reference.isBlank())
            {
                reference = "petmodel-" + Ids.random("cred");
            }
            try
            {
                credentials.save(reference, apiKey);
            }
            catch (Exception exception)
            {
                return "无法通过 DPAPI 保存 Key：" + exception.getClass().getSimpleName();
            }
            if (current.credentialRef != null && !current.credentialRef.equals(reference))
            {
                credentials.delete(current.credentialRef);
            }
            current.credentialRef = reference;
            current.credentialEndpoint = normalizedEndpoint;
        }
        current.enabled = enabled;
        current.endpoint = normalizedEndpoint;
        current.model = model == null ? null : model.strip();
        if (!enabled || endpointChanged)
        {
            current.enhancementEnabled = false;
            current.enhancementEndpoint = null;
        }
        current.configGeneration++;
        current.updatedAt = Instant.now();
        current.lastError = null;
        current.status = enabled
                ? (current.credentialRef == null ? "已启用但未绑定 Key——不会发起请求"
                : "已启用，等待连接测试")
                : "已关闭";
        modelConfigGeneration++;
        boolean testModeCleared = false;
        if (!enabled && settings.testMode)
        {
            settings.testMode = false;
            testModeCleared = true;
        }
        saveSettings();
        if (replyDisplay != null)
        {
            replyDisplay.onConfigurationChanged(testModeCleared);
        }
        return current.describe();
    }

    /**
     * Deletes the pet model key and disables model replies.
     *
     * @return safe status message
     */
    public String deleteModelReplyKey()
    {
        if (settings.modelReply == null)
        {
            return "没有模型配置";
        }
        if (settings.modelReply.credentialRef != null)
        {
            credentials.delete(settings.modelReply.credentialRef);
        }
        settings.modelReply.credentialRef = null;
        settings.modelReply.credentialEndpoint = null;
        settings.modelReply.enabled = false;
        settings.modelReply.enhancementEnabled = false;
        settings.modelReply.enhancementEndpoint = null;
        settings.modelReply.status = "已删除凭据并关闭";
        settings.modelReply.configGeneration++;
        settings.modelReply.updatedAt = Instant.now();
        boolean testModeCleared = settings.testMode;
        settings.testMode = false;
        modelConfigGeneration++;
        saveSettings();
        if (replyDisplay != null)
        {
            replyDisplay.onConfigurationChanged(testModeCleared);
        }
        return settings.modelReply.status;
    }

    /**
     * Tests the model service asynchronously with the values currently shown in the settings
     * form. The DPAPI read, HTTPS request and parsing run on the background I/O executor. The
     * callback receives a safe status and runs on the JavaFX thread. Testing is allowed while
     * model replies are disabled and never persists a newly typed key.
     *
     * @param endpoint endpoint from the form, null or blank to use saved settings
     * @param modelId model id from the form, null or blank to use saved settings
     * @param apiKey key from the form, null or blank to use the stored DPAPI key
     * @param callback safe status callback, invoked on the FX thread
     */
    public void testModelReplyAsync(String endpoint, String modelId, String apiKey,
            java.util.function.Consumer<String> callback)
    {
        ModelReplySettings model = settings.modelReply;
        if (model == null)
        {
            model = new ModelReplySettings();
            settings.modelReply = model;
        }
        String targetEndpoint = endpoint == null || endpoint.isBlank()
                ? model.endpoint : endpoint.strip();
        String targetModel = modelId == null || modelId.isBlank()
                ? model.model : modelId.strip();
        String targetKey = apiKey;
        String credentialRef = model.credentialRef;
        String credentialEndpoint = model.credentialEndpoint;
        if (targetEndpoint == null || targetEndpoint.isBlank())
        {
            callback.accept("请先填写 HTTPS Chat Completions 端点");
            return;
        }
        if (targetModel == null || targetModel.isBlank())
        {
            callback.accept("请先填写模型标识");
            return;
        }
        submitBackground(() ->
        {
            String key = targetKey;
            if (key == null || key.isBlank())
            {
                if (credentialRef == null)
                {
                    finishTest(null, "请先输入 Key 或保存凭据", callback);
                    return;
                }
                if (credentialEndpoint != null && !credentialEndpoint.equals(targetEndpoint))
                {
                    finishTest(null, "Key 绑定的目标已变化；请重新输入 Key 后再测试", callback);
                    return;
                }
                key = credentials.load(credentialRef);
                if (key == null)
                {
                    finishTest(null, "Key 无法解密或已删除", callback);
                    return;
                }
            }
            ModelReplySettings probe = new ModelReplySettings();
            probe.enabled = true;
            probe.endpoint = targetEndpoint;
            probe.model = targetModel;
            com.roaderagent.core.role.ModelReplyClient.ProbeResult result =
                    new com.roaderagent.core.role.ModelReplyClient().probe(probe, key);
            String suffix = switch (result.status())
            {
                case SUCCESS -> "连接测试成功（" + result.latencyMillis() + " ms）";
                case NETWORK -> "连接测试失败：网络或 TLS 连接失败";
                case AUTH -> "连接测试失败：鉴权失败";
                case RATE_LIMIT -> "连接测试失败：服务限流";
                case SERVICE -> "连接测试失败：服务返回异常／响应格式无效";
                case TIMEOUT -> "连接测试失败：连接检测超时";
                case CONFIG -> "连接测试失败：当前配置不可用";
            };
            finishTest(result, suffix, callback);
        });
    }

    private void finishTest(com.roaderagent.core.role.ModelReplyClient.ProbeResult result,
            String status, java.util.function.Consumer<String> callback)
    {
        Platform.runLater(() ->
        {
            ModelReplySettings model = settings.modelReply;
            model.status = status;
            model.lastError = result == null
                    || result.status() != com.roaderagent.core.role.ModelReplyClient.ProbeStatus.SUCCESS
                    ? status : null;
            model.updatedAt = Instant.now();
            saveSettingsQuietly();
            callback.accept(status);
        });
    }

    /**
     * Enables OpenCode with an explicitly bound loopback endpoint and user-granted password.
     *
     * @param endpoint loopback endpoint
     * @param password user-granted server password
     * @return safe status
     */
    public String enableOpenCode(String endpoint, String password)
    {
        if (!store.isPersistent())
        {
            return "存储为内存降级，无法可靠保存 OpenCode 授权";
        }
        com.roaderagent.connectors.opencode.OpenCodeEndpoint parsed;
        try
        {
            if (endpoint == null || endpoint.isBlank())
            {
                com.roaderagent.connectors.opencode.OpenCodeDiscovery.Result discovery =
                        new com.roaderagent.connectors.opencode.OpenCodeDiscovery().discover();
                if (!discovery.isRunning())
                {
                    return "未发现正在运行的 OpenCode 服务：" + discovery.detail();
                }
                parsed = discovery.endpoint();
            }
            else
            {
                parsed = com.roaderagent.connectors.opencode.OpenCodeEndpoint.parse(endpoint);
            }
        }
        catch (IllegalArgumentException exception)
        {
            return "端点无效：" + exception.getMessage();
        }
        if (password == null || password.isBlank())
        {
            return "请先输入用户授予的 OpenCode 服务口令";
        }
        ConnectorConfig config = settings.findConnectorForAgent(AgentKind.OPENCODE.wireName())
                .orElseGet(() ->
                {
                    ConnectorConfig created = new ConnectorConfig();
                    created.connectorId = Ids.random("conn");
                    created.agent = AgentKind.OPENCODE.wireName();
                    created.workspaceScopes = new ArrayList<>();
                    settings.connectors.add(created);
                    return created;
                });
        String reference = config.credentialRef;
        if (reference == null || reference.isBlank())
        {
            reference = "opencode-" + Ids.random("cred");
        }
        try
        {
            credentials.save(reference, password);
        }
        catch (Exception exception)
        {
            return "无法通过 DPAPI 保存口令：" + exception.getClass().getSimpleName();
        }
        config.credentialRef = reference;
        config.endpoint = parsed.displayText();
        config.hookEnabled = true;
        config.enabledAt = Instant.now().toString();
        config.authStatus = "待握手";
        config.lastStatus = "等待验证";
        saveSettings();
        openCode.refreshNow();
        return "已保存 OpenCode 端点与 DPAPI 口令，等待握手";
    }

    /**
     * Removes the OpenCode authorization and credential.
     *
     * @return safe status
     */
    public String disableOpenCode()
    {
        ConnectorConfig config = settings.findConnectorForAgent(AgentKind.OPENCODE.wireName())
                .orElse(null);
        if (config == null)
        {
            return "没有 OpenCode 配置";
        }
        if (config.credentialRef != null)
        {
            credentials.delete(config.credentialRef);
        }
        config.hookEnabled = false;
        config.credentialRef = null;
        config.authStatus = "已撤销";
        config.lastStatus = "已停用";
        saveSettings();
        clearEnhancementWhenNoAuthorizedSource();
        openCode.refreshNow();
        return "已撤销 RoaderAgent 管理的 OpenCode 授权和口令";
    }

    public OpenCodeService openCode()
    {
        return openCode;
    }

    public AsyncRoleLineService roleLineModel()
    {
        return roleLineModel;
    }

    /**
     * Invalidates model role-line responses without changing the active role card. Used when
     * the user switches to another session or closes the bubble.
     */
    public void invalidateRoleResponses()
    {
        roleVersion++;
        if (replyDisplay != null)
        {
            replyDisplay.invalidateCurrent("role-responses-invalidated");
        }
    }

    /**
     * Binds the bundled pixel avatar (the implicit default).
     */
    public void bindBuiltinAvatar()
    {
        settings.activeModelKey = null;
        settings.avatarChoiceInitialized = true;
        modelGeneration++;
        saveSettings();
        refresh();
    }

    /**
     * Binds a model entry.
     *
     * @param key model key
     */
    public void bindModel(String key)
    {
        ModelEntry entry = modelEntries.stream()
                .filter(item -> item.key.equals(key))
                .findFirst()
                .orElse(null);
        if (entry == null || !entry.loadable)
        {
            diagnostics.add("头像切换未生效：条目不可用，保留当前头像");
            return;
        }
        settings.activeModelKey = key;
        settings.avatarChoiceInitialized = true;
        modelGeneration++;
        saveSettings();
        refresh();
    }

    /**
     * Binds a model by its display label.
     *
     * @param label display label
     */
    public void bindModelByLabel(String label)
    {
        modelEntries.stream()
                .filter(entry -> entry.displayLabel().equals(label))
                .findFirst()
                .ifPresent(entry -> bindModel(entry.key));
    }

    /**
     * Imports a model library directory or zip.
     *
     * @param path source
     * @return report
     * @throws Exception when import fails
     */
    public ModelImportReport importModels(Path path) throws Exception
    {
        ModelImportReport report = modelLibrary.importPath(path);
        for (ModelEntry entry : report.entries)
        {
            // A stable package key replaces the previous import instead of duplicating the same
            // skin. A failed re-import therefore leaves the previous binding entry untouched
            // unless a valid entry with the same key was produced.
            modelEntries.removeIf(existing -> existing.key.equals(entry.key));
            modelEntries.add(entry);
        }
        modelGeneration++;
        applyModelEntries(modelEntries, "模型导入");
        diagnostics.add("模型导入：" + report.summary());
        refresh();
        return report;
    }

    /**
     * Imports one v2.8 atlas manifest (JSON) and its PNG.
     *
     * @param manifest manifest file
     * @return report
     * @throws Exception when import fails
     */
    public ModelImportReport importModelManifest(Path manifest) throws Exception
    {
        return importModels(manifest);
    }

    /**
     * Returns model entries.
     *
     * @return entries
     */
    public List<ModelEntry> modelEntries()
    {
        return List.copyOf(modelEntries);
    }

    /**
     * Returns a preview line for the role card editor.
     *
     * @param card card
     * @param category category
     * @return line
     */
    public String previewRoleLine(RoleCard card, RoleEventCategory category)
    {
        EventKind kind = switch (category)
        {
            case PERMISSION -> EventKind.PERMISSION_REQUEST;
            case TURN_END -> EventKind.TURN_STOPPED;
            case PROGRESS -> EventKind.PROGRESS;
            case FAILURE -> EventKind.ERROR;
        };
        return roleLineService.lineFor(card, kind, "preview:" + category.name(),
                "示例 Agent", null);
    }

    /**
     * Returns a role-card template.
     *
     * @return sample text
     */
    public String roleSampleText()
    {
        return """
                {
                  "name": "路路",
                  "address": "你",
                  "tone": "平静、简短、只陈述来源可见的事实",
                  "commonPhrases": [
                    "有个状态更新，先看看来源怎么说。",
                    "抽空看一眼这个会话。"
                  ],
                  "bannedPhrases": ["保证成功", "已经批准"],
                  "examples": {
                    "申请权限": [
                      "有个请求等你确认，先看看它要访问哪里。",
                      "这边有个权限请求，等你来点个头！"
                    ],
                    "本轮结束": ["这一轮结束了，结果以来源为准。"],
                    "关键进度": ["有新进度，来源没有报告终态。"],
                    "失败": ["来源报告了一个错误，别急着下结论。"]
                  }
                }
                """;
    }

    /**
     * Returns the effective, validated output limits.
     *
     * @return limits
     */
    public ReplyLimits replyLimits()
    {
        return settings.replyLimits();
    }

    /**
     * Returns the effective editable filter rules.
     *
     * @return normalized rules
     */
    public ReplyFilterRules replyFilterRules()
    {
        return settings.effectiveFilterRules();
    }

    /**
     * Returns the editable Markdown document for the current rules.
     *
     * @return Markdown text
     */
    public String replyFilterDocument()
    {
        return ReplyMarkdown.render(settings.effectiveFilterRules());
    }

    /**
     * Returns the built-in Markdown template.
     *
     * @return Markdown text with defaults
     */
    public String replyFilterDefaultDocument()
    {
        return ReplyMarkdown.sample();
    }

    /**
     * Parses a Markdown draft without changing the active rules.
     *
     * @param text document text
     * @return parse result with line-numbered errors
     */
    public ReplyMarkdown.Result previewReplyFilter(String text)
    {
        return ReplyMarkdown.parse(text);
    }

    /**
     * Saves a parsed, already validated filter draft and publishes the new generation.
     *
     * @param rules normalized rules
     * @return safe status
     */
    public String saveReplyFilter(ReplyFilterRules rules)
    {
        if (rules == null)
        {
            return "过滤器为空，保留上一次有效配置";
        }
        ReplyFilterRules normalized = rules.normalized();
        settings.filterRules = normalized;
        modelConfigGeneration++;
        saveSettings();
        if (replyDisplay != null)
        {
            replyDisplay.onConfigurationChanged(false);
        }
        return "已保存过滤器：通用 " + normalized.commonBanned.size() + " 条，"
                + "事件 " + normalized.eventBanned.values().stream()
                .mapToInt(java.util.List::size).sum() + " 条，预设 "
                + normalized.presets.size() + " 组";
    }

    /**
     * Saves the output limits after validating the supported 1-20 by 1-10 range.
     *
     * @param charsPerLine visible characters per line
     * @param maxLines maximum logical lines
     * @return safe status
     */
    public String saveReplyLimits(int charsPerLine, int maxLines)
    {
        if (!ReplyLimits.isValid(charsPerLine, maxLines))
        {
            return "输出上限无效：每行 1–20 字，最多 1–10 行；保留上一次有效值";
        }
        if (settings.maxCharsPerLine == charsPerLine && settings.maxLines == maxLines)
        {
            return "输出上限未变化：" + charsPerLine + " 字 × " + maxLines + " 行";
        }
        settings.maxCharsPerLine = charsPerLine;
        settings.maxLines = maxLines;
        modelConfigGeneration++;
        saveSettings();
        if (replyDisplay != null)
        {
            replyDisplay.onConfigurationChanged(false);
        }
        return "输出上限已生效：" + charsPerLine + " 字 × " + maxLines + " 行";
    }

    /**
     * Indicates whether event-context enhancement may be enabled with the saved configuration.
     * Enabling needs an enabled model, an explicit HTTPS endpoint, a stored credential and the
     * same endpoint still bound to the consent.
     *
     * @return true when the consent can be granted
     */
    public boolean canEnableEnhancement()
    {
        ModelReplySettings model = settings.modelReply;
        return model != null && model.enabled && model.endpoint != null
                && model.endpoint.strip().startsWith("https://")
                && model.model != null && !model.model.isBlank()
                && model.credentialRef != null && !model.credentialRef.isBlank()
                && (model.credentialEndpoint == null
                || model.credentialEndpoint.equals(model.endpoint));
    }

    /**
     * Saves the event-context enhancement consent. Disabling is always allowed. Enabling
     * records the exact endpoint that may receive the whitelisted facts; a later endpoint
     * change clears this consent in the same settings commit.
     *
     * @param enabled requested state
     * @return safe status
     */
    public String saveEnhancement(boolean enabled)
    {
        ModelReplySettings model = settings.modelReply;
        if (model == null)
        {
            return "没有模型配置；增强保持关闭";
        }
        if (!enabled)
        {
            model.enhancementEnabled = false;
            model.enhancementEndpoint = null;
            model.configGeneration++;
            modelConfigGeneration++;
            saveSettings();
            if (replyDisplay != null)
            {
                replyDisplay.onConfigurationChanged(false);
            }
            return "事件上下文增强已关闭；仍使用基础事件与本地台词";
        }
        if (!canEnableEnhancement())
        {
            return "无法开启增强：需已启用并保存 HTTPS 端点、模型与可用凭据";
        }
        model.enhancementEnabled = true;
        model.enhancementEndpoint = model.endpoint;
        model.enhancementAgreedAt = Instant.now();
        model.configGeneration++;
        modelConfigGeneration++;
        saveSettings();
        if (replyDisplay != null)
        {
            replyDisplay.onConfigurationChanged(false);
        }
        return "事件上下文增强已开启；只会发送白名单事件事实到 " + model.endpoint;
    }

    /**
     * Returns the enhancement state and endpoint binding for the settings page.
     *
     * @return safe status
     */
    public String enhancementStatusText()
    {
        ModelReplySettings model = settings.modelReply;
        if (model == null || !model.enhancementEnabled)
        {
            return "增强关闭：只使用基础事件事实与本地台词";
        }
        boolean valid = model.enhancementEndpoint != null
                && model.enhancementEndpoint.equals(model.endpoint) && canEnableEnhancement();
        return valid ? "增强开启，绑定 " + model.enhancementEndpoint
                : "增强已失效：配置或端点变化后需重新确认";
    }

    /**
     * Indicates whether test mode may be enabled with the saved configuration.
     *
     * @return true when model replies, endpoint, model, DPAPI credential and filter are valid
     */
    public boolean canEnableTestMode()
    {
        ModelReplySettings model = settings.modelReply;
        if (model == null || !model.enabled || model.endpoint == null
                || !model.endpoint.strip().startsWith("https://")
                || model.model == null || model.model.isBlank()
                || model.credentialRef == null || model.credentialRef.isBlank())
        {
            return false;
        }
        if (model.credentialEndpoint != null
                && !model.credentialEndpoint.equals(model.endpoint))
        {
            return false;
        }
        if (credentials == null || credentials.load(model.credentialRef) == null)
        {
            return false;
        }
        return ReplyMarkdown.parse(ReplyMarkdown.render(settings.effectiveFilterRules())).valid();
    }

    /**
     * Saves and applies the test-mode flag. Enabling requires an eligible saved model
     * configuration. Disabling clears diagnostics immediately and persists the preference.
     *
     * @param enabled requested state
     * @return safe status
     */
    public String setTestMode(boolean enabled)
    {
        if (enabled && !canEnableTestMode())
        {
            if (settings.testMode)
            {
                settings.testMode = false;
                saveSettings();
                if (replyDisplay != null)
                {
                    replyDisplay.onConfigurationChanged(true);
                }
            }
            return "无法开启测试模式：需已保存有效端点、模型与可用 DPAPI 凭据，且过滤器有效";
        }
        if (settings.testMode == enabled)
        {
            return enabled ? "测试模式已开启" : "测试模式已关闭";
        }
        settings.testMode = enabled;
        saveSettings();
        if (replyDisplay != null)
        {
            replyDisplay.onConfigurationChanged(!enabled);
        }
        return enabled ? "测试模式已开启；只显示固定的安全处理类别" : "测试模式已关闭；诊断已清除";
    }

    /**
     * Returns the safe test-mode diagnostic for the settings page.
     *
     * @return status text or empty
     */
    public String replyTestStatusText()
    {
        return replyDisplay == null ? "" : replyDisplay.settingsStatusText();
    }

    /**
     * Returns the last 60-second connection diagnostic for the settings page.
     *
     * @return safe diagnostic text or empty
     */
    public String replyConnectionDiagnosticText()
    {
        return replyDisplay == null ? "" : replyDisplay.connectionDiagnosticText();
    }

    /**
     * Begins or joins the shared temporary-elevation window and asks the renderer to apply the
     * native no-activate topmost flag. The callback receives true when the avatar/count window
     * acknowledged the same visual generation, or when no renderer is available and the bubble
     * must degrade to the normal level. False means the acknowledgement timed out or the channel
     * failed, so the caller keeps tray feedback instead of opening a bubble that might be hidden
     * behind a full-screen application.
     *
     * @param eventKey trusted event key
     * @param callback FX-thread callback
     */
    public void requestTemporaryElevation(String eventKey,
            java.util.function.Consumer<Boolean> callback)
    {
        if (!Platform.isFxApplicationThread())
        {
            Platform.runLater(() -> requestTemporaryElevation(eventKey, callback));
            return;
        }
        long now = System.currentTimeMillis();
        long generation = temporaryElevation.begin(eventKey, now);
        long deadline = temporaryElevation.deadlineMillis();
        scheduleTemporaryEnd(deadline);
        if (renderer == null)
        {
            callback.accept(true);
            return;
        }
        if (!renderer.isAvailable())
        {
            diagnostics.add("临时置顶：渲染进程不可用，保留托盘反馈");
            temporaryElevation.end();
            callback.accept(false);
            return;
        }
        pendingElevationGeneration = generation;
        pendingElevationCallback = callback;
        stopElevationAckTimer();
        boolean sent = renderer.elevate(generation, eventKey, deadline);
        if (!sent)
        {
            finishElevation(generation, false);
            return;
        }
        elevationAckTimer = new javafx.animation.PauseTransition(
                javafx.util.Duration.millis(250));
        elevationAckTimer.setOnFinished(event ->
        {
            elevationAckTimer = null;
            if (pendingElevationGeneration == generation)
            {
                finishElevation(generation, false);
            }
        });
        elevationAckTimer.play();
    }

    /**
     * Handles the renderer's generation acknowledgement.
     *
     * @param generation acknowledged visual generation
     */
    public void onElevationAck(long generation)
    {
        if (!Platform.isFxApplicationThread())
        {
            Platform.runLater(() -> onElevationAck(generation));
            return;
        }
        if (pendingElevationCallback != null && generation == pendingElevationGeneration)
        {
            finishElevation(generation, true);
        }
    }

    private void finishElevation(long generation, boolean applied)
    {
        if (generation != pendingElevationGeneration)
        {
            return;
        }
        stopElevationAckTimer();
        java.util.function.Consumer<Boolean> callback = pendingElevationCallback;
        pendingElevationCallback = null;
        if (!applied)
        {
            temporaryElevation.end();
            diagnostics.add("临时置顶未获渲染确认：保留托盘反馈，本次气泡不显示");
            refresh();
        }
        if (callback != null)
        {
            callback.accept(applied);
        }
    }

    /**
     * Ends the current temporary elevation and restores the user's current continuous preference.
     * Duplicate calls are harmless.
     */
    public void endTemporaryElevation()
    {
        if (!Platform.isFxApplicationThread())
        {
            Platform.runLater(this::endTemporaryElevation);
            return;
        }
        stopElevationAckTimer();
        stopTemporaryEndTimer();
        pendingElevationCallback = null;
        pendingElevationGeneration = 0;
        boolean wasActive = temporaryElevation.active(System.currentTimeMillis());
        temporaryElevation.end();
        syncBubbleLevel();
        if (wasActive)
        {
            refresh();
        }
    }

    /**
     * Applies the same effective level to the reply bubble and the avatar/count window. The
     * bubble must not stay topmost after the shared temporary window ends; while the user keeps
     * continuous always-on-top enabled, both stay elevated.
     */
    public void syncBubbleLevel()
    {
        if (!Platform.isFxApplicationThread())
        {
            Platform.runLater(this::syncBubbleLevel);
            return;
        }
        if (bubble == null || !bubble.isVisible())
        {
            return;
        }
        boolean topmost = settings.petVisible && (settings.petAlwaysOnTop
                || temporaryElevation.active(System.currentTimeMillis()));
        bubble.setTopmost(topmost);
    }

    private void scheduleTemporaryEnd(long deadlineMillis)
    {
        stopTemporaryEndTimer();
        long delay = Math.max(1, deadlineMillis - System.currentTimeMillis());
        temporaryEndTimer = new javafx.animation.PauseTransition(
                javafx.util.Duration.millis(delay));
        temporaryEndTimer.setOnFinished(event ->
        {
            temporaryEndTimer = null;
            if (!temporaryElevation.active(System.currentTimeMillis()))
            {
                syncBubbleLevel();
                refresh();
            }
        });
        temporaryEndTimer.play();
    }

    private void stopTemporaryEndTimer()
    {
        if (temporaryEndTimer != null)
        {
            temporaryEndTimer.stop();
            temporaryEndTimer = null;
        }
    }

    private void stopElevationAckTimer()
    {
        if (elevationAckTimer != null)
        {
            elevationAckTimer.stop();
            elevationAckTimer = null;
        }
    }

    /**
     * Indicates whether the shared temporary elevation is still active.
     *
     * @return true when active
     */
    public boolean isTemporaryElevationActive()
    {
        return temporaryElevation.active(System.currentTimeMillis());
    }

    /**
     * Saves the continuous always-on-top preference and publishes it immediately. Tray and
     * settings share this single entry.
     *
     * @param enabled true to keep the avatar and counts above normal windows
     */
    public void setPetAlwaysOnTop(boolean enabled)
    {
        settings.petAlwaysOnTop = enabled;
        if (infoWindow != null)
        {
            infoWindow.setAlwaysOnTop(enabled);
        }
        saveSettings();
        syncBubbleLevel();
        refresh();
    }

    /**
     * Enables the acceptance driver. It only automates the existing view action on the first
     * displayed bubble and writes a safe result line; it never approves, answers or broadens a
     * target. Used by the release acceptance run, not by normal startup.
     */
    public void enableAcceptanceView()
    {
        acceptanceView = true;
    }

    /**
     * Indicates whether the acceptance view driver is enabled.
     *
     * @return true when enabled
     */
    public boolean isAcceptanceView()
    {
        return acceptanceView;
    }

    /**
     * Returns the current permission-pending count for one Agent type.
     *
     * @param agent Agent type
     * @return count, 0 when unknown
     */
    public int agentPermissionCount(AgentKind agent)
    {
        if (engine == null || agent == null)
        {
            return 0;
        }
        AgentSnapshot snapshot = engine.agentSnapshot(agent);
        return snapshot == null ? 0 : snapshot.permissionPendingCount();
    }

    /**
     * Captures the foreground process and pending count before an acceptance view attempt.
     *
     * @param agent target Agent type
     */
    public void noteAcceptanceViewStart(AgentKind agent)
    {
        if (!acceptanceView)
        {
            return;
        }
        acceptanceViewForeground = windows == null ? 0 : windows.foregroundProcessId();
        acceptanceViewPermissions = agentPermissionCount(agent);
    }

    /**
     * Appends one safe acceptance result line. It contains the local outcome, the foreground
     * process change and the permission count change only, never a session or window identity.
     *
     * @param status view status
     * @param hint short hint shown to the user
     * @param agent target Agent type
     */
    public void noteAcceptanceViewResult(String status, String hint, AgentKind agent)
    {
        if (!acceptanceView)
        {
            return;
        }
        int after = windows == null ? 0 : windows.foregroundProcessId();
        int permissionAfter = agentPermissionCount(agent);
        String line = "VIEW_ACCEPTANCE status=" + status
                + " agent=" + (agent == null ? "unknown" : agent.wireName())
                + " foregroundBefore=" + acceptanceViewForeground
                + " foregroundAfter=" + after
                + " foregroundUnchanged=" + (acceptanceViewForeground == after)
                + " permissionBefore=" + acceptanceViewPermissions
                + " permissionAfter=" + permissionAfter
                + " permissionUnchanged=" + (acceptanceViewPermissions == permissionAfter)
                + " hint=" + (hint == null ? "" : hint);
        diagnostics.add(line);
        try
        {
            Files.writeString(paths.dataDirectory().resolve("view-acceptance.log"),
                    line + System.lineSeparator(), java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.APPEND);
        }
        catch (java.io.IOException exception)
        {
            diagnostics.add("查看验收日志写入失败：" + exception.getClass().getSimpleName());
        }
    }

    /**
     * Runs a short background task on the dedicated I/O executor.
     *
     * @param task task
     */
    public void submitBackground(Runnable task)
    {
        if (backgroundIo == null)
        {
            task.run();
            return;
        }
        try
        {
            backgroundIo.execute(task);
        }
        catch (java.util.concurrent.RejectedExecutionException exception)
        {
            diagnostics.add("后台任务已拒绝：应用正在退出");
        }
    }

    /**
     * Publishes a safe reply status change to the tray and an open settings window. Test-mode
     * text only appears while test mode is enabled.
     */
    public void onReplyStatusChanged()
    {
        if (!Platform.isFxApplicationThread())
        {
            Platform.runLater(this::onReplyStatusChanged);
            return;
        }
        refreshTrayOnly();
        if (settingsWindow != null && settingsWindow.isShowing())
        {
            settingsWindow.refreshReplyStatus();
        }
    }

    /**
     * Returns the current model configuration generation.
     *
     * @return generation
     */
    public long modelConfigGeneration()
    {
        return modelConfigGeneration;
    }

    /**
     * Returns the current role-card generation.
     *
     * @return generation
     */
    public long roleGeneration()
    {
        return roleVersion;
    }

    /**
     * Returns the credential store for eligibility checks. Secrets are never exposed.
     *
     * @return credential store
     */
    public CredentialStore credentials()
    {
        return credentials;
    }

    private Alert alertFor(ReplyDisplayContent content)
    {
        return replyDisplay == null || content == null
                ? null : replyDisplay.alertForToken(content.token());
    }

    /**
     * Clears recent event history while retaining open requests.
     */
    public void clearHistory()
    {
        engine.clearHistory(true);
        refresh();
    }

    /**
     * Opens the data directory.
     */
    public void openDataDirectory()
    {
        try
        {
            Desktop.getDesktop().open(paths.dataDirectory().toFile());
        }
        catch (Exception exception)
        {
            showMessage("无法打开目录", paths.dataDirectory().toString());
        }
    }

    /**
     * Copies text to the clipboard.
     *
     * @param text text
     */
    public void copy(String text)
    {
        javafx.scene.input.Clipboard clipboard = javafx.scene.input.Clipboard.getSystemClipboard();
        javafx.scene.input.ClipboardContent content = new javafx.scene.input.ClipboardContent();
        content.putString(text == null ? "" : text);
        clipboard.setContent(content);
    }

    /**
     * Shows a small message dialog.
     *
     * @param title title
     * @param message message
     */
    public void showMessage(String title, String message)
    {
        javafx.scene.control.Alert alert = new javafx.scene.control.Alert(
                javafx.scene.control.Alert.AlertType.INFORMATION);
        alert.setTitle(title);
        alert.setHeaderText(title);
        alert.setContentText(message == null || message.isBlank() ? "完成" : message);
        alert.showAndWait();
    }

    /**
     * Returns process-only discovery candidates for diagnostics. They never create sessions.
     *
     * @return candidates
     */
    public List<com.roaderagent.core.discovery.ProcessCandidate> processCandidates()
    {
        return registrationDiscovery == null
                ? List.of() : registrationDiscovery.candidates();
    }

    /**
     * Clears threshold baselines after the user changes settings.
     */
    public void resetThresholdBaselines()
    {
        thresholdMonitor.reset();
        settings.thresholdDedupKeys.clear();
        saveSettingsQuietly();
    }

    /**
     * Evaluates enabled context/quota thresholds and ingests each crossing once. This runs on
     * the JavaFX thread and is guarded so a refresh cannot recurse.
     *
     * @param snapshots current session snapshots
     */
    private void evaluateThresholds(List<SessionSnapshot> snapshots)
    {
        if (!thresholdEvaluating.compareAndSet(false, true))
        {
            return;
        }
        try
        {
            ThresholdSettings thresholds = new ThresholdSettings(
                    settings.contextThresholdEnabled, settings.contextThresholdPercent,
                    settings.quotaThresholdEnabled, settings.quotaThresholdPercent);
            if (!settings.contextThresholdEnabled && !settings.quotaThresholdEnabled)
            {
                return;
            }
            if (settings.thresholdDedupKeys != null
                    && !settings.thresholdDedupKeys.isEmpty())
            {
                thresholdMonitor.seedQuotaFired(settings.thresholdDedupKeys);
            }
            ThresholdMonitor.ThresholdReport report = thresholdMonitor.evaluate(
                    snapshots, thresholds, Instant.now());
            for (String note : report.notes())
            {
                if (!diagnostics.contains(note))
                {
                    diagnostics.add(note);
                }
            }
            for (ThresholdMonitor.ThresholdHit hit : report.hits())
            {
                SessionSnapshot snapshot = snapshots.stream()
                        .filter(item -> item.key().equals(hit.sessionKey()))
                        .findFirst()
                        .orElse(null);
                if (snapshot == null)
                {
                    continue;
                }
                InboundEvent event = new InboundEvent(1, snapshot.key().agent(),
                        snapshot.key().connectorId(), snapshot.key().nativeSessionId(),
                        EventKind.PROGRESS, hit.dedupKey(), null,
                        "threshold-" + Integer.toHexString(hit.dedupKey().hashCode()),
                        Instant.now(), null, null, null, snapshot.projectName(),
                        snapshot.projectPath(), hit.summary(), hit.detail(), null, null, null,
                        snapshot.context(), snapshot.quotas());
                long startNanos = System.nanoTime();
                try
                {
                    IngestResult result = engine.ingest(event,
                            com.roaderagent.core.alert.AlertSettings.from(settings),
                            windows.isFullscreen(), false);
                    boolean high = result.alert() != null
                            && result.alert().priority()
                            == com.roaderagent.core.alert.AlertPriority.HIGH;
                    publish(result, high, startNanos);
                    diagnostics.add("阈值提醒：" + hit.summary());
                }
                catch (RuntimeException exception)
                {
                    diagnostics.add("阈值事件写入失败：" + exception.getClass().getSimpleName());
                }
            }
            List<String> fired = thresholdMonitor.quotaFiredKeys();
            if (!fired.equals(settings.thresholdDedupKeys))
            {
                settings.thresholdDedupKeys = new ArrayList<>(fired);
                saveSettingsQuietly();
            }
        }
        finally
        {
            thresholdEvaluating.set(false);
        }
    }

    /**
     * Returns diagnostics text with no prompts, commands or tokens.
     *
     * @return text
     */
    public String diagnosticsText()
    {
        StringBuilder builder = new StringBuilder();
        builder.append("RoaderAgent 诊断摘要\n");
        builder.append("数据目录：").append(paths.dataDirectory()).append('\n');
        builder.append("存储：").append(store == null ? "未初始化"
                : (store.isPersistent() ? "SQLite（主进程单写）" : "内存降级（未保存）")).append('\n');
        builder.append("命名管道：").append(pipeName == null ? "未启动" : pipeName)
                .append("（仅当前用户 DACL，拒绝远程客户端）\n");
        builder.append("渲染进程：").append(renderer == null ? "未启用"
                : renderer.state() + " · " + renderer.detail()).append('\n');
        builder.append("桌宠层级：").append(settings.petAlwaysOnTop
                ? "用户持续置顶；合格提醒首帧临时置顶最多 8 秒"
                : "普通窗口；合格提醒首帧临时置顶最多 8 秒").append('\n');
        builder.append("回复过滤：").append(settings.effectiveFilterRules().commonBanned.size())
                .append(" 条通用禁用，上限 ").append(settings.replyLimits())
                .append("；测试模式 ").append(settings.testMode ? "开" : "关").append('\n');
        if (replyDisplay != null)
        {
            String testStatus = replyDisplay.settingsStatusText();
            if (!testStatus.isBlank())
            {
                builder.append("回复诊断：").append(testStatus).append('\n');
            }
            String connection = replyDisplay.connectionDiagnosticText();
            if (!connection.isBlank())
            {
                builder.append("连接诊断：").append(connection).append('\n');
            }
        }
        List<AgentSnapshot> agentRows = engine == null ? List.of() : engine.agentSnapshots();
        builder.append("后台 Agent：").append(agentRows.size()).append(" 类");
        for (AgentSnapshot agent : agentRows)
        {
            builder.append(" · ").append(agent.displayName()).append(' ')
                    .append(agent.status().displayName());
            if (agent.runningCount() > 0)
            {
                builder.append(" 执行数：").append(agent.runningCount());
            }
        }
        builder.append('\n');
        builder.append("模型：").append(modelEntries.size()).append(" 条，动画可播放 ")
                .append(modelEntries.stream().filter(ModelEntry::isAnimationCapable).count())
                .append("，静态贴图预览 ")
                .append(modelEntries.stream().filter(ModelEntry::isStaticPreview).count())
                .append("；内置动态头像 ")
                .append(modelEntries.stream().filter(entry -> entry.key != null
                        && entry.key.startsWith("builtin/")).count())
                .append(" 条\n");
        builder.append("延迟：").append(latencySummary()).append('\n');
        builder.append("OpenCode：").append(openCode == null ? "未启动"
                : openCode.status().state() + " · " + openCode.status().detail()
                + " · " + (openCode.status().endpoint() == null ? "无端点" : openCode.status().endpoint()))
                .append('\n');
        builder.append("桌宠模型：").append(settings.modelReply == null ? "无配置"
                : settings.modelReply.describe()).append('\n');
        builder.append("进程候选：").append(registrationDiscovery == null ? 0
                : registrationDiscovery.candidates().size()).append("（仅 Agent 级诊断）\n");
        builder.append("连接器：\n");
        for (ConnectorConfig config : settings.connectors)
        {
            builder.append("  ").append(config.agent).append(" · ").append(config.connectorId)
                    .append(" · ").append(config.hookEnabled ? "已启用" : "已撤销")
                    .append(" · ").append(config.lastStatus == null ? "无状态" : config.lastStatus)
                    .append('\n');
        }
        builder.append("预留适配器：\n");
        for (com.roaderagent.core.adapter.ManagedAdapter adapter
                : com.roaderagent.core.adapter.ManagedAdapterRegistry.adapters())
        {
            builder.append("  ").append(adapter.adapterId())
                    .append(" · 未实现 · ").append(adapter.limitation()).append('\n');
        }
        builder.append("口径：核心与集成测试为模拟；本机真实 CLI 配置未被测试修改；"
                + "实机延迟与模型动画兼容性需在目标机器人工复测。\n");
        if (!diagnostics.isEmpty())
        {
            builder.append("最近诊断：\n");
            java.util.List<String> copy;
            synchronized (diagnostics)
            {
                copy = new java.util.ArrayList<>(diagnostics);
            }
            int start = Math.max(0, copy.size() - 30);
            for (int index = start; index < copy.size(); index++)
            {
                builder.append("  ").append(copy.get(index)).append('\n');
            }
        }
        return builder.toString();
    }

    /**
     * Returns the latency summary.
     *
     * @return summary
     */
    public String latencySummary()
    {
        LatencyRecorder.LatencyReport report = latency.report();
        String threshold = report.samples() < 20 ? "（样本不足 20，不满足 PRD 统计门槛）" : "";
        return report.summary() + threshold + "，本地模拟/联调口径";
    }

    public AppSettings settings()
    {
        return settings;
    }

    public SessionEngine engine()
    {
        return engine;
    }

    /**
     * Returns the original-conversation navigator used by the bubble view action.
     *
     * @return navigator
     */
    public OriginalConversationNavigator conversationNavigator()
    {
        return conversationNavigator;
    }

    /**
     * Returns the current-user login shortcut service.
     *
     * @return shortcut service
     */
    public StartupShortcutService startupShortcuts()
    {
        return startupShortcuts;
    }

    /**
     * Result of a background login-startup operation.
     *
     * @param status freshly read actual state
     * @param detail safe action detail
     */
    public record StartupOutcome(StartupShortcutService.Status status, String detail)
    {
    }

    /**
     * Reads the actual startup state off the FX thread.
     *
     * @param callback FX-thread callback
     */
    public void refreshStartupStatusAsync(
            java.util.function.Consumer<StartupOutcome> callback)
    {
        if (callback == null)
        {
            return;
        }
        submitBackground(() ->
        {
            StartupShortcutService.Status status;
            try
            {
                status = startupShortcuts == null
                        ? new StartupShortcutService.Status(
                        StartupShortcutService.State.UNKNOWN, "服务未初始化")
                        : startupShortcuts.inspect();
            }
            catch (RuntimeException exception)
            {
                status = new StartupShortcutService.Status(
                        StartupShortcutService.State.UNKNOWN,
                        exception.getClass().getSimpleName());
            }
            StartupOutcome outcome = new StartupOutcome(status, "");
            Platform.runLater(() -> callback.accept(outcome));
        });
    }

    /**
     * Enables, repairs or removes the login entry off the FX thread, then re-reads the state.
     *
     * @param enabled true to create or repair, false to remove
     * @param callback FX-thread callback
     */
    public void setStartupEnabledAsync(boolean enabled,
            java.util.function.Consumer<StartupOutcome> callback)
    {
        if (callback == null)
        {
            return;
        }
        submitBackground(() ->
        {
            String detail;
            StartupShortcutService.Status status;
            try
            {
                detail = startupShortcuts == null
                        ? "服务未初始化" : startupShortcuts.setEnabled(enabled);
                status = startupShortcuts == null
                        ? new StartupShortcutService.Status(
                        StartupShortcutService.State.UNKNOWN, "服务未初始化")
                        : startupShortcuts.inspect();
            }
            catch (RuntimeException exception)
            {
                detail = exception.getClass().getSimpleName();
                status = new StartupShortcutService.Status(
                        StartupShortcutService.State.UNKNOWN, "操作失败");
            }
            diagnostics.add("登录启动：" + detail);
            StartupOutcome outcome = new StartupOutcome(status, detail);
            Platform.runLater(() -> callback.accept(outcome));
        });
    }

    /**
     * Returns the Agent-level projection shared by the panel, tray and renderer.
     *
     * @return ordered agent snapshots
     */
    public List<AgentSnapshot> agentSnapshots()
    {
        return engine == null ? List.of() : engine.agentSnapshots();
    }

    public ConnectorService connectors()
    {
        return connectorService;
    }

    public Path dataDirectory()
    {
        return paths.dataDirectory();
    }

    public String pipeName()
    {
        return pipeName;
    }

    public RendererSupervisor renderer()
    {
        return renderer;
    }

    /**
     * Indicates whether a desktop tray entry is available.
     *
     * @return true when the tray was installed
     */
    public boolean trayAvailable()
    {
        return trayAvailable;
    }

    /**
     * Shuts down all resources without writing agent configuration.
     */
    public void shutdown()
    {
        if (!shuttingDown.compareAndSet(false, true))
        {
            return;
        }
        if (scheduler != null)
        {
            scheduler.shutdownNow();
        }
        if (backgroundIo != null)
        {
            backgroundIo.shutdownNow();
        }
        if (replyDisplay != null)
        {
            replyDisplay.close();
        }
        if (openCode != null)
        {
            openCode.close();
        }
        if (roleLineModel != null)
        {
            roleLineModel.close();
        }
        if (pipeServer != null)
        {
            pipeServer.close();
        }
        if (renderer != null)
        {
            renderer.close();
        }
        if (tray != null)
        {
            tray.dispose();
        }
        if (bubble != null)
        {
            bubble.hide();
        }
        if (store != null)
        {
            try
            {
                store.close();
            }
            catch (Exception ignored)
            {
                // Best effort.
            }
        }
    }

    /**
     * Exits the application.
     */
    public void exit()
    {
        shutdown();
        Platform.exit();
        System.exit(0);
    }

    /**
     * Renderer-reported avatar rectangle in JavaFX DIP coordinates.
     *
     * @param x window x
     * @param y window y
     * @param width avatar width
     * @param height avatar height
     * @param windowWidth whole renderer window width including text
     * @param windowHeight whole renderer window height including text
     * @param scale current monitor output scale
     * @param sizeDip discrete size
     */
    public record AvatarBounds(double x, double y, double width, double height,
            double windowWidth, double windowHeight, double scale, int sizeDip)
    {
        public double centerX()
        {
            return x + width / 2.0;
        }

        public double centerY()
        {
            return y + height / 2.0;
        }
    }
}
