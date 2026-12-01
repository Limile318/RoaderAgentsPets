package com.roaderagent.connectors;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.roaderagent.core.util.Json;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Manages only RoaderAgent's own entries in Claude Code settings.json. Existing hooks,
 * permissions, environment and statusLine settings are preserved. If a status line already
 * exists it is never replaced; only hooks are enabled.
 */
public final class ClaudeCodeIntegration
{
    private static final Map<String, Boolean> EVENTS = new LinkedHashMap<>();

    static
    {
        EVENTS.put("PermissionRequest", true);
        EVENTS.put("PostToolUse", true);
        EVENTS.put("PostToolUseFailure", true);
        EVENTS.put("Notification", true);
        EVENTS.put("Stop", false);
        EVENTS.put("StopFailure", false);
        EVENTS.put("TaskCompleted", false);
        EVENTS.put("SessionStart", false);
        EVENTS.put("SessionEnd", false);
    }

    /**
     * Enables observation hooks, preserving every unrelated setting.
     *
     * @param settingsFile Claude settings.json
     * @param command hook command
     * @param installStatusLine whether to install a status line when none exists
     * @return result
     */
    public IntegrationResult enable(Path settingsFile, HookCommand command, boolean installStatusLine)
    {
        List<String> warnings = new ArrayList<>();
        ObjectNode root;
        try
        {
            root = readRoot(settingsFile);
        }
        catch (IllegalStateException exception)
        {
            return IntegrationResult.of(IntegrationResult.Status.INVALID_CONFIG,
                    "设置文件无法解析，未做任何修改：" + exception.getMessage(), null, 0);
        }
        catch (IOException exception)
        {
            return IntegrationResult.of(IntegrationResult.Status.FAILED,
                    "读取设置失败：" + exception.getClass().getSimpleName(), null, 0);
        }

        int added = 0;
        int updated = 0;
        try
        {
            for (Map.Entry<String, Boolean> event : EVENTS.entrySet())
            {
                added += HookJsonEditor.addHandler(root, event.getKey(), event.getValue(), command);
            }
            updated = HookJsonEditor.updateOurHandlers(root, command, false);
        }
        catch (IllegalStateException exception)
        {
            return IntegrationResult.of(IntegrationResult.Status.INVALID_CONFIG,
                    "现有 hooks 结构不兼容，未做任何修改：" + exception.getMessage(), null, 0);
        }

        boolean statusLineChanged = false;
        JsonNode existingStatusLine = root.get("statusLine");
        boolean existingStatusLinePresent = existingStatusLine != null && !existingStatusLine.isNull();
        if (existingStatusLinePresent
                && !HookJsonEditor.isOurs(existingStatusLine, command.connectorId()))
        {
            warnings.add("检测到已有状态栏，已保留原配置，仅启用 Hook；模型/上下文/额度可能保持未知");
        }
        if (installStatusLine)
        {
            if (existingStatusLinePresent)
            {
                if (HookJsonEditor.isOurs(existingStatusLine, command.connectorId()))
                {
                    statusLineChanged = false;
                }
            }
            else
            {
                ObjectNode statusLine = root.putObject("statusLine");
                statusLine.put("type", "command");
                statusLine.put("command", command.statusLineCommand());
                statusLine.put("padding", 0);
                statusLineChanged = true;
            }
        }

        if (added == 0 && updated == 0 && !statusLineChanged)
        {
            return new IntegrationResult(IntegrationResult.Status.ALREADY_ENABLED,
                    "接入条目已存在且为当前版本，未重复写入", null, List.copyOf(warnings), 0);
        }
        try
        {
            Path backup = SettingsFiles.backup(settingsFile);
            SettingsFiles.writeAtomic(settingsFile, SettingsFiles.toBytes(root));
            return new IntegrationResult(IntegrationResult.Status.ENABLED,
                    "已写入 " + added + " 个、更新 " + updated + " 个 Hook 条目"
                            + (statusLineChanged ? "，并添加状态栏观察" : ""),
                    backup == null ? null : backup.toString(), List.copyOf(warnings),
                    added + updated);
        }
        catch (IOException exception)
        {
            return IntegrationResult.of(IntegrationResult.Status.FAILED,
                    "写入设置失败，原文件未替换：" + exception.getClass().getSimpleName(), null, 0);
        }
    }

    /**
     * Removes only entries created by this connector. If the file changed or an entry was
     * replaced, the file is left alone or only intact RoaderAgent entries are removed.
     *
     * @param settingsFile Claude settings.json
     * @param connectorId connector id
     * @param removeStatusLine whether to remove our status line as well
     * @return result
     */
    public IntegrationResult disable(Path settingsFile, String connectorId, boolean removeStatusLine)
    {
        if (!Files.exists(settingsFile))
        {
            return IntegrationResult.of(IntegrationResult.Status.NOT_FOUND,
                    "设置文件不存在，无需撤销", null, 0);
        }
        ObjectNode root;
        try
        {
            root = readRoot(settingsFile);
        }
        catch (IllegalStateException exception)
        {
            return IntegrationResult.of(IntegrationResult.Status.INVALID_CONFIG,
                    "设置文件无法解析，未做任何修改：" + exception.getMessage(), null, 0);
        }
        catch (IOException exception)
        {
            return IntegrationResult.of(IntegrationResult.Status.FAILED,
                    "读取设置失败：" + exception.getClass().getSimpleName(), null, 0);
        }
        int removed = HookJsonEditor.removeHandlers(root, connectorId);
        boolean statusLineRemoved = false;
        JsonNode statusLine = root.get("statusLine");
        if (statusLine != null && HookJsonEditor.isOurs(statusLine, connectorId))
        {
            if (removeStatusLine)
            {
                root.remove("statusLine");
                statusLineRemoved = true;
            }
        }
        if (removed == 0 && !statusLineRemoved)
        {
            return IntegrationResult.of(IntegrationResult.Status.NOT_FOUND,
                    "未找到本程序的接入条目；其他配置保持不变", null, 0);
        }
        try
        {
            Path backup = SettingsFiles.backup(settingsFile);
            SettingsFiles.writeAtomic(settingsFile, SettingsFiles.toBytes(root));
            return IntegrationResult.of(IntegrationResult.Status.DISABLED,
                    "已移除 " + removed + " 个 Hook 条目" + (statusLineRemoved ? "及状态栏条目" : ""),
                    backup == null ? null : backup.toString(), removed);
        }
        catch (IOException exception)
        {
            return IntegrationResult.of(IntegrationResult.Status.FAILED,
                    "写入设置失败，原文件未替换：" + exception.getClass().getSimpleName(), null, 0);
        }
    }

    /**
     * Inspects whether our hooks are installed.
     *
     * @param settingsFile settings file
     * @param connectorId connector id
     * @return true when at least one marked entry exists
     */
    public boolean isInstalled(Path settingsFile, String connectorId)
    {
        try
        {
            ObjectNode root = readRoot(settingsFile);
            return HookJsonEditor.containsOurHook(root, connectorId);
        }
        catch (Exception exception)
        {
            return false;
        }
    }

    /**
     * Returns the default Claude settings path.
     *
     * @return settings path
     */
    public static Path defaultSettingsPath()
    {
        String configDirectory = System.getenv("CLAUDE_CONFIG_DIR");
        if (configDirectory != null && !configDirectory.isBlank())
        {
            return Path.of(configDirectory).resolve("settings.json");
        }
        return Path.of(System.getProperty("user.home"), ".claude", "settings.json");
    }

    private ObjectNode readRoot(Path file) throws IOException
    {
        if (!Files.exists(file))
        {
            return Json.mapper().createObjectNode();
        }
        String text = SettingsFiles.read(file);
        if (text.isBlank())
        {
            return Json.mapper().createObjectNode();
        }
        JsonNode node;
        try
        {
            node = Json.mapper().readTree(text);
        }
        catch (Exception exception)
        {
            throw new IllegalStateException("JSON 解析失败");
        }
        if (node == null || !node.isObject())
        {
            throw new IllegalStateException("根节点不是 JSON 对象");
        }
        return (ObjectNode) node;
    }
}
