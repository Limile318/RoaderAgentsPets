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
 * Manages Codex CLI {@code hooks.json}. It never edits config.toml, so approval policies and
 * hook trust state remain under Codex's control. Codex still requires the user to trust the
 * new entries via {@code /hooks}; that limitation is reported explicitly.
 */
public final class CodexIntegration
{
    private static final Map<String, Boolean> EVENTS = new LinkedHashMap<>();

    static
    {
        EVENTS.put("PermissionRequest", true);
        EVENTS.put("PostToolUse", true);
        // Read-only execution observation for Codex 0.172.0. The bridge keeps stdout empty and
        // never returns a decision; the user still trusts the entry through /hooks.
        EVENTS.put("PreModelRequest", false);
        EVENTS.put("Stop", false);
        EVENTS.put("SessionStart", false);
        EVENTS.put("SessionEnd", false);
    }

    /**
     * Enables Codex hooks.
     *
     * @param hooksFile Codex hooks.json
     * @param command hook command
     * @return result
     */
    public IntegrationResult enable(Path hooksFile, HookCommand command)
    {
        ObjectNode root;
        try
        {
            root = readRoot(hooksFile);
        }
        catch (IllegalStateException exception)
        {
            return IntegrationResult.of(IntegrationResult.Status.INVALID_CONFIG,
                    "hooks.json 无法解析，未做任何修改：" + exception.getMessage(), null, 0);
        }
        catch (IOException exception)
        {
            return IntegrationResult.of(IntegrationResult.Status.FAILED,
                    "读取 hooks.json 失败：" + exception.getClass().getSimpleName(), null, 0);
        }
        int added = 0;
        int updated = 0;
        try
        {
            for (Map.Entry<String, Boolean> event : EVENTS.entrySet())
            {
                added += HookJsonEditor.addHandler(root, event.getKey(), event.getValue(), command, true);
            }
            updated = HookJsonEditor.updateOurHandlers(root, command, true);
        }
        catch (IllegalStateException exception)
        {
            return IntegrationResult.of(IntegrationResult.Status.INVALID_CONFIG,
                    "现有 hooks 结构不兼容，未做任何修改：" + exception.getMessage(), null, 0);
        }
        if (added == 0 && updated == 0)
        {
            return IntegrationResult.of(IntegrationResult.Status.ALREADY_ENABLED,
                    "Codex 接入条目已存在且为当前版本", null, 0);
        }
        try
        {
            Path backup = SettingsFiles.backup(hooksFile);
            SettingsFiles.writeAtomic(hooksFile, SettingsFiles.toBytes(root));
            List<String> warnings = new ArrayList<>();
            warnings.add("Codex 需在 /hooks 中信任新增或变更条目后才会执行；本程序不修改 config.toml，也不生成信任哈希");
            if (updated > 0)
            {
                warnings.add("已有 " + updated + " 个 RoaderAgent 条目已更新，需重新确认原生信任");
            }
            warnings.add("Codex 无状态栏观察，模型/上下文/额度仅在 Hook 提供时显示");
            return new IntegrationResult(IntegrationResult.Status.ENABLED,
                    "已写入 " + added + " 个、更新 " + updated + " 个 Codex Hook 条目",
                    backup == null ? null : backup.toString(), List.copyOf(warnings), added + updated);
        }
        catch (IOException exception)
        {
            return IntegrationResult.of(IntegrationResult.Status.FAILED,
                    "写入 hooks.json 失败，原文件未替换：" + exception.getClass().getSimpleName(), null, 0);
        }
    }

    /**
     * Removes only this connector's entries.
     *
     * @param hooksFile Codex hooks.json
     * @param connectorId connector id
     * @return result
     */
    public IntegrationResult disable(Path hooksFile, String connectorId)
    {
        if (!Files.exists(hooksFile))
        {
            return IntegrationResult.of(IntegrationResult.Status.NOT_FOUND,
                    "hooks.json 不存在，无需撤销", null, 0);
        }
        ObjectNode root;
        try
        {
            root = readRoot(hooksFile);
        }
        catch (IllegalStateException exception)
        {
            return IntegrationResult.of(IntegrationResult.Status.INVALID_CONFIG,
                    "hooks.json 无法解析，未做任何修改：" + exception.getMessage(), null, 0);
        }
        catch (IOException exception)
        {
            return IntegrationResult.of(IntegrationResult.Status.FAILED,
                    "读取 hooks.json 失败：" + exception.getClass().getSimpleName(), null, 0);
        }
        int removed = HookJsonEditor.removeHandlers(root, connectorId);
        if (removed == 0)
        {
            return IntegrationResult.of(IntegrationResult.Status.NOT_FOUND,
                    "未找到本程序的 Codex 条目；其他配置保持不变", null, 0);
        }
        try
        {
            Path backup = SettingsFiles.backup(hooksFile);
            SettingsFiles.writeAtomic(hooksFile, SettingsFiles.toBytes(root));
            return IntegrationResult.of(IntegrationResult.Status.DISABLED,
                    "已移除 " + removed + " 个 Codex Hook 条目",
                    backup == null ? null : backup.toString(), removed);
        }
        catch (IOException exception)
        {
            return IntegrationResult.of(IntegrationResult.Status.FAILED,
                    "写入 hooks.json 失败，原文件未替换：" + exception.getClass().getSimpleName(), null, 0);
        }
    }

    /**
     * Inspects whether our hooks are installed.
     *
     * @param hooksFile Codex hooks.json
     * @param connectorId connector id
     * @return true when at least one marked entry exists
     */
    public boolean isInstalled(Path hooksFile, String connectorId)
    {
        try
        {
            ObjectNode root = readRoot(hooksFile);
            return HookJsonEditor.containsOurHook(root, connectorId);
        }
        catch (Exception exception)
        {
            return false;
        }
    }

    /**
     * Returns the default Codex hooks path.
     *
     * @return hooks path
     */
    public static Path defaultHooksPath()
    {
        String codexHome = System.getenv("CODEX_HOME");
        if (codexHome != null && !codexHome.isBlank())
        {
            return Path.of(codexHome).resolve("hooks.json");
        }
        return Path.of(System.getProperty("user.home"), ".codex", "hooks.json");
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
