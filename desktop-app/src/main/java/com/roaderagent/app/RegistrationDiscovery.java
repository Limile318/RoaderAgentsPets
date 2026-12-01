package com.roaderagent.app;

import com.roaderagent.core.discovery.ProcessCandidate;
import com.roaderagent.core.discovery.ProcessIdentityReader;
import com.roaderagent.core.discovery.ProcessScanner;
import com.roaderagent.core.discovery.RegistrationRecord;
import com.roaderagent.core.discovery.RegistrationStore;
import com.roaderagent.core.domain.AccessState;
import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.DiscoveryInfo;
import com.roaderagent.core.domain.Freshness;
import com.roaderagent.core.domain.ProcessState;
import com.roaderagent.core.domain.SessionKey;
import com.roaderagent.core.engine.SessionEngine;
import com.roaderagent.core.settings.AppSettings;
import com.roaderagent.core.settings.ConnectorConfig;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Restores sessions registered by the bridge while the pet was closed. Only current-user
 * registrations whose process identity still matches, whose connector is still enabled and
 * whose project is inside an authorized scope become sessions. Everything else stays a process
 * candidate or is ignored.
 */
public final class RegistrationDiscovery
{
    /**
     * Result of one refresh.
     *
     * @param registered number of sessions registered
     * @param rejected number of records rejected
     * @param candidates process-only candidates
     */
    public record Result(int registered, int rejected, List<ProcessCandidate> candidates)
    {
    }

    private final RegistrationStore store;
    private final SessionEngine engine;
    private final Supplier<AppSettings> settingsSupplier;
    private final Consumer<String> diagnostics;
    private final ProcessScanner scanner = new ProcessScanner();
    private volatile List<ProcessCandidate> candidates = List.of();

    public RegistrationDiscovery(
            Path registrationRoot,
            SessionEngine engine,
            Supplier<AppSettings> settingsSupplier,
            Consumer<String> diagnostics)
    {
        this.store = new RegistrationStore(registrationRoot);
        this.engine = engine;
        this.settingsSupplier = settingsSupplier;
        this.diagnostics = diagnostics;
    }

    public List<ProcessCandidate> candidates()
    {
        return candidates;
    }

    /**
     * Re-reads registrations and rescans processes.
     *
     * @return result
     */
    public Result refresh()
    {
        Instant now = Instant.now();
        store.deleteExpired(now.minus(Duration.ofDays(7)));
        AppSettings settings = settingsSupplier.get();
        int registered = 0;
        int rejected = 0;
        for (RegistrationRecord record : store.list())
        {
            String reason = rejectReason(record, settings);
            if (reason != null)
            {
                rejected++;
                continue;
            }
            ConnectorConfig connector = settings.findConnector(record.connectorId).orElseThrow();
            Instant startedAt = record.processStartedAt();
            ProcessIdentityReader.ProcessIdentity identity = ProcessIdentityReader
                    .byPid(record.pid).orElse(null);
            if (identity == null || !"codex".equals(identity.agentName())
                    || startedAt == null || !startedAt.equals(identity.startedAt())
                    || !ProcessIdentityReader.isCurrentUser(identity.user())
                    || !identity.isLive())
            {
                rejected++;
                continue;
            }
            DiscoveryInfo info = new DiscoveryInfo();
            info.processState = ProcessState.VERIFIED;
            info.accessState = AccessState.ACTIVE;
            info.freshness = Freshness.FRESH;
            info.pid = record.pid;
            info.processStartedAt = startedAt;
            info.executable = identity.executable();
            info.registrationId = record.connectorId;
            info.note = "桌宠关闭期间的登记；进程身份已复验";
            SessionKey key = new SessionKey(AgentKind.CODEX_CLI, record.connectorId,
                    record.nativeSessionId);
            engine.registerDiscovered(key, record.projectName, record.projectPath, info, now);
            connector.lastStatus = "已生效（由登记恢复）";
            registered++;
        }
        candidates = scanner.scan(64);
        if (registered > 0)
        {
            diagnostics.accept("登记发现：恢复 " + registered + " 个会话，拒绝 " + rejected + " 条");
        }
        return new Result(registered, rejected, candidates);
    }

    /**
     * Checks a record before it can create a session.
     *
     * @param record record
     * @param settings current settings
     * @return null when valid, otherwise a safe reason
     */
    public static String rejectReason(RegistrationRecord record, AppSettings settings)
    {
        if (record == null || record.schemaVersion != RegistrationStore.SCHEMA_VERSION)
        {
            return "版本不支持";
        }
        ConnectorConfig connector = settings.findConnector(record.connectorId).orElse(null);
        if (connector == null || !connector.hookEnabled)
        {
            return "连接实例未启用";
        }
        if (!record.agent.equals(connector.agent)
                || !AgentKind.fromWire(record.agent).map(kind -> kind == AgentKind.CODEX_CLI).orElse(false))
        {
            return "来源不匹配";
        }
        if (!record.processVerified || record.pid == null || record.processStartedAt() == null
                || record.executable == null)
        {
            return "未确认 Codex 进程身份";
        }
        if (!ProcessIdentityReader.isCurrentUser(record.userName))
        {
            return "不是当前用户";
        }
        if (!ProcessIdentityReader.isCurrentLoginSession(record.loginSession))
        {
            return "不是当前 Windows 登录会话";
        }
        if (!HookIngestService.withinScope(record.projectPath, connector.workspaceScopes))
        {
            return "超出已授权工作区";
        }
        return null;
    }
}
