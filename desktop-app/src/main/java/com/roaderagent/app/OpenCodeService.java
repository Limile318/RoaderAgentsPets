package com.roaderagent.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.roaderagent.connectors.opencode.OpenCodeClient;
import com.roaderagent.connectors.opencode.OpenCodeDiscovery;
import com.roaderagent.connectors.opencode.OpenCodeEndpoint;
import com.roaderagent.connectors.opencode.OpenCodeException;
import com.roaderagent.connectors.opencode.OpenCodeMapper;
import com.roaderagent.connectors.opencode.OpenCodeSessionView;
import com.roaderagent.core.domain.AccessState;
import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.DiscoveryInfo;
import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.domain.Freshness;
import com.roaderagent.core.domain.InboundEvent;
import com.roaderagent.core.domain.ModelInfo;
import com.roaderagent.core.domain.ProcessState;
import com.roaderagent.core.domain.SessionKey;
import com.roaderagent.core.protocol.EnvelopeCodec;
import com.roaderagent.core.protocol.EnvelopeValidator;
import com.roaderagent.core.protocol.EventEnvelope;
import com.roaderagent.core.settings.AppSettings;
import com.roaderagent.core.settings.ConnectorConfig;
import com.roaderagent.core.util.PathScope;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Main-process OpenCode discovery, authentication and reconnect loop. Authentication happens in
 * this process; the connector only exposes normalized events. Every connection gets a new
 * generation, a fresh authoritative snapshot is pulled before incremental events are applied,
 * and stale callbacks are discarded.
 */
public final class OpenCodeService implements AutoCloseable
{
    public enum State
    {
        DISABLED,
        DISCOVERING,
        AUTH_REQUIRED,
        CONNECTING,
        CONNECTED,
        WAITING_RETRY,
        SOURCE_UNAVAILABLE,
        STOPPED
    }

    /**
     * Safe status for the panel and diagnostics.
     *
     * @param state state
     * @param detail detail with no credential
     * @param endpoint loopback endpoint
     * @param version server version
     * @param at observation time
     */
    public record Status(State state, String detail, String endpoint, String version, Instant at)
    {
    }

    /**
     * Shared main-process sink. The OpenCode service never writes SQLite or touches UI directly.
     */
    public interface Bridge
    {
        void applyOpenCodeSnapshot(OpenCodeSessionView view, DiscoveryInfo info,
                boolean createIfMissing);

        void ingestOpenCode(InboundEvent event, boolean quiet);

        void reconcileOpenCode(SessionKey key, Set<String> requestIds);

        void touchOpenCode(SessionKey key);

        void openCodeSourceUnavailable(String connectorId, String note);

        /**
         * Repeated liveness beacon for an authenticated source. It proves presence only.
         *
         * @param connectorId authorized connector instance
         */
        void openCodeAlive(String connectorId);

        /**
         * Authoritative idle summary from a complete active-session snapshot.
         *
         * @param connectorId authorized connector instance
         * @param idle true when the source reports no active session
         */
        void openCodeIdle(String connectorId, boolean idle);

        void onOpenCodeStatus(Status status);
    }

    private static final int MAX_EVENT_BUFFER = 512;
    private static final Duration RECENT_SESSION_WINDOW = Duration.ofMinutes(10);

    private final Supplier<AppSettings> settingsSupplier;
    private final CredentialStore credentials;
    private final OpenCodeDiscovery discovery;
    private final OpenCodeMapper mapper = new OpenCodeMapper();
    private final Bridge bridge;
    private final Consumer<String> diagnostics;
    private final ScheduledExecutorService scheduler;
    private final AtomicLong generation = new AtomicLong();
    private final AtomicBoolean connecting = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Map<String, OpenCodeSessionView> views = new ConcurrentHashMap<>();

    private volatile Status status = new Status(State.DISABLED, "未启用", null, null, Instant.now());
    private volatile String configSignature = "";
    private volatile int attempts;
    private volatile String capabilities;
    private volatile java.io.InputStream streamInput;

    public OpenCodeService(
            Supplier<AppSettings> settingsSupplier,
            CredentialStore credentials,
            OpenCodeDiscovery discovery,
            Bridge bridge,
            Consumer<String> diagnostics)
    {
        this.settingsSupplier = settingsSupplier;
        this.credentials = credentials;
        this.discovery = discovery == null ? new OpenCodeDiscovery() : discovery;
        this.bridge = bridge;
        this.diagnostics = diagnostics == null ? ignored ->
        {
        } : diagnostics;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(runnable ->
        {
            Thread thread = new Thread(runnable, "roaderagent-opencode");
            thread.setDaemon(true);
            return thread;
        });
    }

    public Status status()
    {
        return status;
    }

    /**
     * Returns the capabilities reported by the last successful handshake, or null.
     *
     * @return safe capability text
     */
    public String capabilities()
    {
        return capabilities;
    }

    /**
     * Starts periodic discovery and reconnection.
     */
    public void start()
    {
        scheduler.scheduleWithFixedDelay(this::tick, 0, 5, TimeUnit.SECONDS);
    }

    /**
     * Re-evaluates settings immediately, for example after a user enables OpenCode or replaces
     * its credential.
     */
    public void refreshNow()
    {
        if (status.state() == State.AUTH_REQUIRED || status.state() == State.SOURCE_UNAVAILABLE)
        {
            setStatus(State.WAITING_RETRY, "设置已更新，重新握手", status.endpoint(),
                    status.version());
        }
        scheduler.execute(this::tick);
    }

    private void tick()
    {
        if (closed.get())
        {
            return;
        }
        try
        {
            ConnectorConfig connector = connector();
            boolean enabled = connector != null && connector.hookEnabled;
            String endpointText = connector == null ? null : connector.endpoint;
            String credentialRef = connector == null ? null : connector.credentialRef;
            String signature = enabled + "|" + nullSafe(endpointText) + "|" + nullSafe(credentialRef);
            if (!signature.equals(configSignature))
            {
                configSignature = signature;
                attempts = 0;
                invalidate();
                if (status.state() == State.CONNECTED || status.state() == State.AUTH_REQUIRED)
                {
                    setStatus(State.WAITING_RETRY, "接入设置已修改，重新握手", endpointText, null);
                }
            }
            if (!enabled)
            {
                bridge.openCodeSourceUnavailable(connectorId(),
                        "OpenCode 接入已停用；撤销本来源的实时贡献");
                setStatus(State.DISABLED, "未启用 OpenCode 接入", null, null);
                return;
            }
            if (status.state() == State.CONNECTED)
            {
                // A verified authenticated handshake keeps the source present. This never
                // proves execution; it only keeps one Agent row visible.
                bridge.openCodeAlive(connectorId());
                return;
            }
            if (status.state() == State.AUTH_REQUIRED || connecting.get())
            {
                // Authentication is retried only after the user replaces the credential or
                // endpoint, never by the periodic tick.
                return;
            }
            if (credentialRef == null || credentialRef.isBlank())
            {
                bridge.openCodeSourceUnavailable(connectorId(),
                        "OpenCode 缺少可用口令；在线来源不可确认");
                setStatus(State.AUTH_REQUIRED, "已授权端点但尚未保存桌宠端 OpenCode 口令",
                        endpointText, null);
                return;
            }
            String password = credentials.load(credentialRef);
            if (password == null)
            {
                setStatus(State.AUTH_REQUIRED, "缺少可解密的 OpenCode 口令；请重新绑定",
                        endpointText, null);
                return;
            }
            OpenCodeEndpoint endpoint;
            String discoverDetail = null;
            if (endpointText != null && !endpointText.isBlank())
            {
                try
                {
                    endpoint = OpenCodeEndpoint.parse(endpointText);
                }
                catch (IllegalArgumentException exception)
                {
                    setStatus(State.SOURCE_UNAVAILABLE, "已绑定端点无效：" + exception.getMessage(),
                            endpointText, null);
                    return;
                }
            }
            else
            {
                setStatus(State.DISCOVERING, "正在通过 opencode service status 发现本机服务",
                        null, null);
                OpenCodeDiscovery.Result result = discovery.discover();
                if (!result.isRunning())
                {
                    setStatus(State.SOURCE_UNAVAILABLE,
                            result.detail() == null ? "未发现正在运行的 OpenCode 服务" : result.detail(),
                            null, null);
                    return;
                }
                endpoint = result.endpoint();
                discoverDetail = "通过官方服务状态发现";
            }
            connect(endpoint, password, discoverDetail);
        }
        catch (RuntimeException exception)
        {
            setStatus(State.SOURCE_UNAVAILABLE,
                    "OpenCode 服务异常：" + exception.getClass().getSimpleName(), null, null);
        }
    }

    private void connect(OpenCodeEndpoint endpoint, String password, String discoverDetail)
    {
        if (!connecting.compareAndSet(false, true))
        {
            return;
        }
        long gen = generation.incrementAndGet();
        setStatus(State.CONNECTING, "正在握手 " + endpoint.displayText()
                + (discoverDetail == null ? "" : "（" + discoverDetail + "）"),
                endpoint.displayText(), null);
        OpenCodeClient client = new OpenCodeClient(endpoint, password);
        AtomicBoolean snapshotReady = new AtomicBoolean();
        ArrayDeque<JsonNode> buffer = new ArrayDeque<>();
        AtomicBoolean overflow = new AtomicBoolean();
        Thread stream = new Thread(() ->
        {
            try
            {
                client.subscribe(event ->
                {
                    if (gen != generation.get() || closed.get())
                    {
                        return;
                    }
                    if (!snapshotReady.get())
                    {
                        synchronized (buffer)
                        {
                            if (buffer.size() >= MAX_EVENT_BUFFER)
                            {
                                overflow.set(true);
                            }
                            else
                            {
                                buffer.add(event);
                            }
                        }
                        if (overflow.get())
                        {
                            throw new IllegalStateException("event buffer overflow");
                        }
                        return;
                    }
                    processStreamEvent(gen, event);
                }, () -> closed.get() || gen != generation.get() || overflow.get(),
                        input ->
                        {
                            if (gen == generation.get())
                            {
                                streamInput = input;
                            }
                        });
            }
            catch (Exception exception)
            {
                if (gen == generation.get() && !closed.get())
                {
                    streamFailed(gen, exception);
                }
            }
            if (gen == generation.get() && !closed.get() && overflow.get())
            {
                streamFailed(gen, new IllegalStateException("event buffer overflow"));
            }
        }, "roaderagent-opencode-stream");
        stream.setDaemon(true);
        stream.start();
        try
        {
            long snapshotStartedAt = System.currentTimeMillis();
            JsonNode info = client.info();
            capabilities = info.path("capabilities").toString();
            String version = info.path("version").asText("");
            if (!version.startsWith("2."))
            {
                throw new OpenCodeException(OpenCodeException.Category.PROTOCOL,
                        "OpenCode 版本不受支持：" + version);
            }
            snapshot(client, gen);
            if (gen != generation.get())
            {
                throw new OpenCodeException(OpenCodeException.Category.CANCELLED,
                        "连接代次已失效");
            }
            snapshotReady.set(true);
            drainBuffer(gen, buffer, snapshotStartedAt);
            attempts = 0;
            bridge.openCodeAlive(connectorId());
            setStatus(State.CONNECTED, "已连接 OpenCode " + version,
                    endpoint.displayText(), version);
            diagnostics.accept("OpenCode：握手成功，版本 " + version + "，快照已应用");
        }
        catch (OpenCodeException exception)
        {
            if (gen == generation.get())
            {
                invalidate();
                closeStream(stream);
                if (exception.category() == OpenCodeException.Category.AUTH)
                {
                    setStatus(State.AUTH_REQUIRED,
                            "OpenCode 认证失败；请核对用户授予的口令或重新绑定", endpoint.displayText(),
                            null);
                }
                else
                {
                    markUnavailable("OpenCode 握手失败：" + exception.getMessage());
                    scheduleRetry();
                }
            }
        }
        catch (RuntimeException exception)
        {
            if (gen == generation.get())
            {
                invalidate();
                closeStream(stream);
                markUnavailable("OpenCode 接入异常：" + exception.getClass().getSimpleName());
                scheduleRetry();
            }
        }
        finally
        {
            connecting.set(false);
        }
    }

    private void snapshot(OpenCodeClient client, long gen) throws OpenCodeException
    {
        ConnectorConfig connector = connector();
        if (connector == null)
        {
            throw new OpenCodeException(OpenCodeException.Category.CANCELLED, "连接实例不存在");
        }
        JsonNode active = client.active();
        JsonNode sessions = client.sessions(80);
        List<OpenCodeSessionView> fresh = mapper.sessions(sessions, active);
        // The verified 2.4.2 active list is a complete execution membership snapshot. An empty
        // list can confirm background idle; a non-empty list only prevents claiming idle.
        bridge.openCodeIdle(connector.connectorId, active.isEmpty());
        views.clear();
        int pendingQueries = 0;
        for (OpenCodeSessionView view : fresh)
        {
            if (gen != generation.get())
            {
                return;
            }
            if (!PathScope.withinScope(view.directory(), connector.workspaceScopes))
            {
                continue;
            }
            // Keep recent known sessions in the event-attribution map even when they are not
            // active now. Otherwise the next turn of an existing session is treated as an
            // unknown session, the resync drops its execution.started event, and the count
            // never appears.
            views.put(view.id(), view);
            boolean recent = view.updatedAt() != null
                    && view.updatedAt().isAfter(Instant.now().minus(RECENT_SESSION_WINDOW));
            boolean queryPending = (view.activeSession() || recent) && pendingQueries < 40;
            List<OpenCodeMapper.PendingView> pendings = new ArrayList<>();
            boolean complete = queryPending;
            if (queryPending)
            {
                pendingQueries++;
                try
                {
                    pendings.addAll(mapper.permissions(client.permissions(view.id())));
                }
                catch (OpenCodeException exception)
                {
                    if (exception.category() == OpenCodeException.Category.AUTH
                            || exception.category() == OpenCodeException.Category.UNAVAILABLE)
                    {
                        throw exception;
                    }
                    complete = false;
                }
                try
                {
                    pendings.addAll(mapper.forms(client.forms(view.id())));
                }
                catch (OpenCodeException exception)
                {
                    if (exception.category() == OpenCodeException.Category.AUTH
                            || exception.category() == OpenCodeException.Category.UNAVAILABLE)
                    {
                        throw exception;
                    }
                    complete = false;
                }
            }
            boolean register = view.activeSession() || !pendings.isEmpty();
            if (!register)
            {
                // Historical list entries are internal correlation only. Refreshing their
                // connection time here kept old RUNNING sessions looking present and prevented
                // an authoritative idle status. Reconcile pending requests, but do not touch
                // their activity or liveness.
                if (complete)
                {
                    bridge.reconcileOpenCode(new SessionKey(AgentKind.OPENCODE,
                            connector.connectorId, view.id()), Set.of());
                }
                continue;
            }
            views.put(view.id(), view);
            DiscoveryInfo info = new DiscoveryInfo();
            info.processState = ProcessState.NOT_OBSERVED;
            info.accessState = AccessState.ACTIVE;
            info.freshness = Freshness.FRESH;
            info.note = "OpenCode 2.4.2 权威快照";
            bridge.applyOpenCodeSnapshot(view, info, true);
            for (OpenCodeMapper.PendingView pending : pendings)
            {
                EventEnvelope envelope = mapper.pendingEnvelope(pending, connector.connectorId,
                        view.projectName(), view.directory(), Long.toString(gen));
                try
                {
                    InboundEvent event = EnvelopeValidator.validate(envelope);
                    bridge.ingestOpenCode(event, true);
                }
                catch (Exception exception)
                {
                    complete = false;
                }
            }
            if (complete)
            {
                Set<String> openIds = new HashSet<>();
                pendings.forEach(pending -> openIds.add(pending.requestId()));
                bridge.reconcileOpenCode(new SessionKey(AgentKind.OPENCODE,
                        connector.connectorId, view.id()), openIds);
            }
        }
    }

    private void drainBuffer(long gen, ArrayDeque<JsonNode> buffer, long snapshotStartedAt)
    {
        List<JsonNode> replay = new ArrayList<>();
        synchronized (buffer)
        {
            while (!buffer.isEmpty())
            {
                replay.add(buffer.pollFirst());
            }
        }
        for (JsonNode event : replay)
        {
            if (gen != generation.get())
            {
                return;
            }
            JsonNode created = event.get("created");
            if (created != null && created.isNumber()
                    && created.asLong() < snapshotStartedAt)
            {
                // The authoritative snapshot already covers this interval.
                continue;
            }
            processStreamEvent(gen, event);
        }
    }

    private void processStreamEvent(long gen, JsonNode event)
    {
        if (gen != generation.get())
        {
            return;
        }
        String type = event.path("type").asText("");
        String sessionId = event.path("data").path("sessionID").asText("");
        if (sessionId.isEmpty())
        {
            sessionId = event.path("data").path("form").path("sessionID").asText("");
        }
        OpenCodeSessionView view = views.get(sessionId);
        if (view == null)
        {
            if ("session.created".equals(type) && !sessionId.isEmpty())
            {
                // 2.4.2 announces a new session before its execution event and includes the
                // project location. Register that identity so the immediately following
                // session.execution.started can be attributed. This is presence only; it does
                // not count until a trusted execution event arrives.
                view = registerCreated(event, sessionId);
            }
            if (view == null)
            {
                // A new or unknown session cannot be scope-checked from an event alone. Resync
                // from the authoritative list instead of inventing a session.
                if (!sessionId.isEmpty() && !"server.connected".equals(type))
                {
                    requestResync("收到未登记会话的事件：" + type);
                }
                return;
            }
        }
        if ("session.execution.started".equals(type))
        {
            bridge.openCodeIdle(connectorId(), false);
        }
        java.util.Optional<EventEnvelope> mapped = mapper.event(event, connectorId(),
                view.projectName(), view.directory());
        if (mapped.isPresent())
        {
            try
            {
                InboundEvent inbound = EnvelopeValidator.validate(mapped.get());
                bridge.ingestOpenCode(inbound, false);
            }
            catch (Exception exception)
            {
                diagnostics.accept("OpenCode 事件映射被拒绝：" + type);
            }
        }
        else if (type.startsWith("session."))
        {
            // A known session produced a valid source event even if it does not change the
            // reminder facts; refresh freshness without inventing an event.
            bridge.touchOpenCode(new SessionKey(AgentKind.OPENCODE, connectorId(), view.id()));
        }
        if ("session.execution.succeeded".equals(type) || "session.execution.failed".equals(type)
                || "session.execution.interrupted".equals(type))
        {
            // Refresh the model/context/outcome on the next snapshot without blocking the alert.
            requestDelayedResync();
        }
    }

    private OpenCodeSessionView registerCreated(JsonNode event, String sessionId)
    {
        ConnectorConfig connector = connector();
        if (connector == null)
        {
            return null;
        }
        JsonNode data = event.path("data");
        com.fasterxml.jackson.databind.node.ObjectNode sessionNode =
                com.roaderagent.core.util.Json.mapper().createObjectNode();
        sessionNode.put("id", sessionId);
        sessionNode.set("location", data.path("location"));
        OpenCodeSessionView created = mapper.session(sessionNode, false);
        if (created == null)
        {
            return null;
        }
        if (!PathScope.withinScope(created.directory(), connector.workspaceScopes))
        {
            diagnostics.accept("OpenCode：新会话不在已授权工作区，忽略");
            return null;
        }
        views.put(created.id(), created);
        DiscoveryInfo info = new DiscoveryInfo();
        info.processState = ProcessState.NOT_OBSERVED;
        info.accessState = AccessState.ACTIVE;
        info.freshness = Freshness.FRESH;
        info.note = "OpenCode 2.4.2 新建会话事件；仅证明存在";
        bridge.applyOpenCodeSnapshot(created, info, true);
        return created;
    }

    private void requestResync(String reason)
    {
        if (closed.get())
        {
            return;
        }
        diagnostics.accept("OpenCode：需要重新同步（" + reason + "）");
        invalidate();
        setStatus(State.WAITING_RETRY, "等待重新同步 OpenCode 会话", null, null);
        scheduleRetry();
    }

    private void requestDelayedResync()
    {
        scheduler.schedule(() ->
        {
            if (!closed.get() && status.state() == State.CONNECTED)
            {
                invalidate();
                setStatus(State.WAITING_RETRY, "执行结束后重新拉取权威快照", null, null);
                scheduleRetry();
            }
        }, 800, TimeUnit.MILLISECONDS);
    }

    private void streamFailed(long gen, Exception exception)
    {
        if (closed.get() || gen != generation.get())
        {
            return;
        }
        invalidate();
        if (exception instanceof OpenCodeException
                && ((OpenCodeException) exception).category() == OpenCodeException.Category.AUTH)
        {
            setStatus(State.AUTH_REQUIRED, "OpenCode 认证失败；请重新绑定口令", null, null);
            return;
        }
        markUnavailable("OpenCode 事件流断开：" + exception.getClass().getSimpleName());
        scheduleRetry();
    }

    private void markUnavailable(String note)
    {
        ConnectorConfig connector = connector();
        if (connector != null)
        {
            bridge.openCodeSourceUnavailable(connector.connectorId, note);
        }
        setStatus(State.WAITING_RETRY, note, null, null);
    }

    private void scheduleRetry()
    {
        if (closed.get())
        {
            return;
        }
        attempts = Math.min(attempts + 1, 6);
        long delay = Math.min(30_000L, 1000L * (1L << Math.min(attempts, 5)));
        scheduler.schedule(this::tick, delay, TimeUnit.MILLISECONDS);
    }

    private void setStatus(State state, String detail, String endpoint, String version)
    {
        Status next = new Status(state, detail, endpoint, version, Instant.now());
        Status current = status;
        if (current.state() == next.state() && nullSafe(current.detail()).equals(nullSafe(detail))
                && nullSafe(current.endpoint()).equals(nullSafe(endpoint)))
        {
            return;
        }
        status = next;
        bridge.onOpenCodeStatus(next);
    }

    private void invalidate()
    {
        generation.incrementAndGet();
        java.io.InputStream input = streamInput;
        streamInput = null;
        if (input != null)
        {
            try
            {
                input.close();
            }
            catch (java.io.IOException ignored)
            {
                // Best effort; the generation check also discards callbacks.
            }
        }
    }

    private ConnectorConfig connector()
    {
        AppSettings settings = settingsSupplier.get();
        if (settings == null)
        {
            return null;
        }
        return settings.findConnectorForAgent(AgentKind.OPENCODE.wireName()).orElse(null);
    }

    private String connectorId()
    {
        ConnectorConfig connector = connector();
        return connector == null ? "" : connector.connectorId;
    }

    private String nullSafe(String value)
    {
        return value == null ? "" : value;
    }

    private void closeStream(Thread stream)
    {
        stream.interrupt();
    }

    @Override
    public void close()
    {
        if (!closed.compareAndSet(false, true))
        {
            return;
        }
        generation.incrementAndGet();
        scheduler.shutdownNow();
        status = new Status(State.STOPPED, "已停止", null, null, Instant.now());
    }
}
