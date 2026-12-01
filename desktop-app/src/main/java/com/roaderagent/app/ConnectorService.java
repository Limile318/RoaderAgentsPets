package com.roaderagent.app;

import com.roaderagent.connectors.ClaudeCodeIntegration;
import com.roaderagent.connectors.CodexIntegration;
import com.roaderagent.connectors.HookCommand;
import com.roaderagent.connectors.IntegrationResult;
import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.settings.AppSettings;
import com.roaderagent.core.settings.ConnectorConfig;
import com.roaderagent.core.store.RoaderStore;
import com.roaderagent.core.util.Ids;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Explicit, reversible connector setup. Enabling is only called after a user confirmation in
 * the settings UI; tests use temporary settings files directly through the integrations.
 */
public final class ConnectorService
{
    private final AppSettings settings;
    private final RoaderStore store;
    private final String pipeName;
    private final Path hookBridgeJar;
    private final String registrationRoot;
    private Path claudeSettingsPath;
    private Path codexHooksPath;

    public ConnectorService(
            AppSettings settings,
            RoaderStore store,
            String pipeName,
            Path hookBridgeJar,
            String registrationRoot,
            Path claudeSettingsPath,
            Path codexHooksPath)
    {
        this.settings = settings;
        this.store = store;
        this.pipeName = pipeName;
        this.hookBridgeJar = hookBridgeJar;
        this.registrationRoot = registrationRoot;
        this.claudeSettingsPath = claudeSettingsPath == null
                ? ClaudeCodeIntegration.defaultSettingsPath() : claudeSettingsPath;
        this.codexHooksPath = codexHooksPath == null
                ? CodexIntegration.defaultHooksPath() : codexHooksPath;
    }

    public Path claudeSettingsPath()
    {
        return claudeSettingsPath;
    }

    public Path codexHooksPath()
    {
        return codexHooksPath;
    }

    /**
     * Enables one connector after user confirmation.
     *
     * @param agent agent kind
     * @param installStatusLine whether to install a Claude status line when none exists
     * @return integration result
     */
    public IntegrationResult enable(AgentKind agent, boolean installStatusLine)
    {
        if (agent != AgentKind.CLAUDE_CODE && agent != AgentKind.CODEX_CLI)
        {
            return IntegrationResult.of(IntegrationResult.Status.UNSUPPORTED,
                    "该 Agent 适配器在首版未启用", null, 0);
        }
        if (!store.isPersistent())
        {
            return IntegrationResult.of(IntegrationResult.Status.FAILED,
                    "本地存储处于内存降级状态，无法可靠保存接入凭据；请先修复数据目录写入权限", null, 0);
        }
        if (!Files.isRegularFile(hookBridgeJar))
        {
            return IntegrationResult.of(IntegrationResult.Status.FAILED,
                    "Hook 桥 jar 不存在，无法启用接入：" + hookBridgeJar, null, 0);
        }
        ConnectorConfig existing = settings.findConnectorForAgent(agent.wireName()).orElse(null);
        String connectorId = existing == null ? Ids.random("conn") : existing.connectorId;
        String token = existing == null || existing.token == null || existing.token.isBlank()
                ? Ids.token() : existing.token;
        Path javaConsole = hookJavaExecutable(false);
        Path javaWindowless = hookJavaExecutable(true);
        HookCommand command = new HookCommand(
                javaWindowless.toString(),
                javaConsole.toString(),
                hookBridgeJar.toString(),
                connectorId,
                pipeName,
                token,
                agent.wireName(),
                registrationRoot);

        IntegrationResult result;
        ConnectorConfig config = existing == null ? new ConnectorConfig() : existing;
        config.connectorId = connectorId;
        config.agent = agent.wireName();
        config.pipeName = pipeName;
        config.token = token;
        config.workspaceScopes = config.workspaceScopes == null
                ? new ArrayList<>() : config.workspaceScopes;
        if (agent == AgentKind.CLAUDE_CODE)
        {
            result = new ClaudeCodeIntegration().enable(claudeSettingsPath, command, installStatusLine);
            config.settingsPath = claudeSettingsPath.toString();
            config.statuslinePreexisting = Files.exists(claudeSettingsPath)
                    && result.warnings().stream().anyMatch(warning -> warning.contains("已有状态栏"));
            config.limitation = config.statuslinePreexisting
                    ? "已有 Claude 状态栏，已保留原配置，仅启用 Hook" : null;
        }
        else
        {
            result = new CodexIntegration().enable(codexHooksPath, command);
            config.settingsPath = codexHooksPath.toString();
            config.limitation = "Codex 需在 /hooks 中信任新增条目；未修改 config.toml";
        }
        if (result.status() == IntegrationResult.Status.ENABLED
                || result.status() == IntegrationResult.Status.ALREADY_ENABLED)
        {
            config.hookEnabled = true;
            config.statuslineEnabled = agent == AgentKind.CLAUDE_CODE
                    && installStatusLine
                    && !config.statuslinePreexisting
                    && result.status() == IntegrationResult.Status.ENABLED;
            config.enabledAt = Instant.now().toString();
            config.backupPath = result.backupPath();
            config.lastStatus = agent == AgentKind.CODEX_CLI
                    ? "等待原生信任（在 Codex /hooks 确认）"
                    : "已配置；已运行会话需重开一次";
            if (existing == null)
            {
                settings.connectors.add(config);
            }
            else
            {
                int index = settings.connectors.indexOf(existing);
                settings.connectors.set(index, config);
            }
            store.saveSettings(settings);
        }
        else
        {
            config.lastStatus = "启用失败：" + result.message();
        }
        return result;
    }

    /**
     * Chooses a stable runtime for hook commands. The desktop process may itself be launched by
     * a temporary JDK during development; a hook must instead use the managed JRE under the
     * RoaderAgent data directory so the path stays valid and the JVM emits no CDS warnings on
     * stdout (Codex parses hook stdout as JSON for SessionStart).
     *
     * @param windowless true to prefer javaw.exe
     * @return executable path
     */
    private Path hookJavaExecutable(boolean windowless)
    {
        if (registrationRoot != null && !registrationRoot.isBlank())
        {
            Path dataRoot = Path.of(registrationRoot).toAbsolutePath().normalize().getParent();
            if (dataRoot != null)
            {
                Path managed = dataRoot.resolve("jre21").resolve("bin")
                        .resolve(windowless ? "javaw.exe" : "java.exe");
                if (Files.isRegularFile(managed))
                {
                    return managed;
                }
            }
        }
        return RendererSupervisor.javaExecutable(windowless);
    }

    /**
     * Disables one connector, removing only RoaderAgent entries.
     *
     * @param connectorId connector id
     * @return integration result
     */
    public IntegrationResult disable(String connectorId)
    {
        ConnectorConfig config = settings.findConnector(connectorId).orElse(null);
        if (config == null)
        {
            return IntegrationResult.of(IntegrationResult.Status.NOT_FOUND,
                    "连接实例不存在", null, 0);
        }
        AgentKind agent = AgentKind.fromWire(config.agent).orElse(null);
        if (config.settingsPath == null || config.settingsPath.isBlank())
        {
            return IntegrationResult.of(IntegrationResult.Status.FAILED,
                    "连接实例缺少设置文件路径，未做任何修改", null, 0);
        }
        IntegrationResult result;
        if (agent == AgentKind.CLAUDE_CODE)
        {
            result = new ClaudeCodeIntegration().disable(
                    Path.of(config.settingsPath), connectorId, true);
        }
        else if (agent == AgentKind.CODEX_CLI)
        {
            result = new CodexIntegration().disable(Path.of(config.settingsPath), connectorId);
        }
        else
        {
            return IntegrationResult.of(IntegrationResult.Status.UNSUPPORTED,
                    "该连接器类型未启用", null, 0);
        }
        if (result.status() == IntegrationResult.Status.DISABLED
                || result.status() == IntegrationResult.Status.NOT_FOUND)
        {
            config.hookEnabled = false;
            config.statuslineEnabled = false;
            config.token = null;
            config.lastStatus = "已撤销";
            store.saveSettings(settings);
        }
        return result;
    }

    /**
     * Returns active connector configurations.
     *
     * @return connectors
     */
    public List<ConnectorConfig> connectors()
    {
        return List.copyOf(settings.connectors);
    }
}
