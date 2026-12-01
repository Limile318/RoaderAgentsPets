package com.roaderagent.connectors;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.roaderagent.core.util.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Connector setup must be explicit, reversible and non-destructive.
 */
class ConnectorIntegrationTest
{
    @TempDir
    Path temporary;

    private HookCommand command()
    {
        return new HookCommand("C:\\Java\\bin\\javaw.exe", "C:\\Java\\bin\\java.exe",
                "C:\\Apps\\roaderagent-hook-bridge-all.jar", "conn-123",
                "roaderagent-pipe", "secret-token", "claude",
                "C:\\Users\\demo\\AppData\\Local\\RoaderAgent\\registrations");
    }

    private JsonNode read(Path file) throws Exception
    {
        return Json.mapper().readTree(Files.readString(file));
    }

    @Test
    void claudeEnablePreservesUnrelatedSettingsAndExistingStatusLine() throws Exception
    {
        Path settings = temporary.resolve("settings.json");
        Files.writeString(settings, """
                {
                  "permissions": {"allow": ["Bash(git status)"]},
                  "env": {"FOO": "bar"},
                  "hooks": {
                    "Stop": [{"hooks": [{"type": "command", "command": "my-own-stop"}]}]
                  },
                  "statusLine": {"type": "command", "command": "my-statusline"},
                  "model": "opus"
                }
                """);
        IntegrationResult result = new ClaudeCodeIntegration().enable(settings, command(), true);
        assertEquals(IntegrationResult.Status.ENABLED, result.status(), result.fullMessage());
        assertNotNull(result.backupPath());
        assertTrue(result.fullMessage().contains("已有状态栏"));

        JsonNode root = read(settings);
        assertEquals("my-statusline", root.path("statusLine").path("command").asText());
        assertEquals("bar", root.path("env").path("FOO").asText());
        assertEquals("Bash(git status)", root.path("permissions").path("allow").get(0).asText());
        assertEquals("my-own-stop", root.path("hooks").path("Stop").get(0)
                .path("hooks").get(0).path("command").asText());
        assertTrue(root.path("hooks").path("PermissionRequest").size() > 0);
        String commandText = root.path("hooks").path("PermissionRequest").get(0)
                .path("hooks").get(0).toString();
        assertTrue(commandText.contains("roaderagent-hook-bridge"));
        assertTrue(commandText.contains("conn-123"));

        IntegrationResult again = new ClaudeCodeIntegration().enable(settings, command(), true);
        assertEquals(IntegrationResult.Status.ALREADY_ENABLED, again.status());
    }

    @Test
    void claudeDisableRemovesOnlyOurEntries()
        throws Exception
    {
        Path settings = temporary.resolve("settings.json");
        Files.writeString(settings, """
                {
                  "hooks": {
                    "Stop": [{"hooks": [{"type": "command", "command": "my-own-stop"}]}],
                    "Notification": [{"matcher":"idle_prompt","hooks":[
                       {"type":"command","command":"other-notification"}]}]
                  }
                }
                """);
        ClaudeCodeIntegration integration = new ClaudeCodeIntegration();
        assertEquals(IntegrationResult.Status.ENABLED,
                integration.enable(settings, command(), true).status());
        IntegrationResult disabled = integration.disable(settings, "conn-123", true);
        assertEquals(IntegrationResult.Status.DISABLED, disabled.status(), disabled.fullMessage());

        JsonNode root = read(settings);
        assertEquals("my-own-stop", root.path("hooks").path("Stop").get(0)
                .path("hooks").get(0).path("command").asText());
        assertEquals("other-notification", root.path("hooks").path("Notification").get(0)
                .path("hooks").get(0).path("command").asText());
        assertTrue(root.path("hooks").path("PermissionRequest").isMissingNode());
        assertTrue(root.path("statusLine").isMissingNode());
        assertFalse(integration.isInstalled(settings, "conn-123"));
    }

    @Test
    void invalidClaudeSettingsAreNeverRewritten() throws Exception
    {
        Path settings = temporary.resolve("broken.json");
        String original = "{ this is not json";
        Files.writeString(settings, original);
        IntegrationResult result = new ClaudeCodeIntegration().enable(settings, command(), true);
        assertEquals(IntegrationResult.Status.INVALID_CONFIG, result.status());
        assertEquals(original, Files.readString(settings));
    }

    @Test
    void externallyReplacedEntryIsNotRemoved()
        throws Exception
    {
        Path settings = temporary.resolve("changed.json");
        ClaudeCodeIntegration integration = new ClaudeCodeIntegration();
        integration.enable(settings, command(), false);
        ObjectNode root = (ObjectNode) read(settings);
        // Simulate a user removing all marked entries; nothing identifiable remains.
        root.putObject("hooks");
        Files.writeString(settings, root.toPrettyString());
        String before = Files.readString(settings);
        IntegrationResult result = integration.disable(settings, "conn-123", true);
        assertEquals(IntegrationResult.Status.NOT_FOUND, result.status());
        assertEquals(before, Files.readString(settings));
    }

    @Test
    void upgradeRewritesOnlyOurOldHandlersWithRegistrationRoot() throws Exception
    {
        Path hooks = temporary.resolve("hooks.json");
        HookCommand old = new HookCommand("C:\\Java\\bin\\javaw.exe", "C:\\Java\\bin\\java.exe",
                "C:\\Apps\\roaderagent-hook-bridge-all.jar", "conn-123",
                "roaderagent-pipe", "secret-token", "codex", null);
        assertEquals(IntegrationResult.Status.ENABLED,
                new CodexIntegration().enable(hooks, old).status());
        String before = Files.readString(hooks);
        assertFalse(before.contains("--registration-root"));
        IntegrationResult upgraded = new CodexIntegration().enable(hooks, command());
        assertEquals(IntegrationResult.Status.ENABLED, upgraded.status());
        String after = Files.readString(hooks);
        assertTrue(after.contains("--registration-root"));
        assertTrue(upgraded.fullMessage().contains("重新确认原生信任"));
    }

    @Test
    void codexUsesHooksJsonAndNeverWritesConfigToml() throws Exception
    {
        Path hooks = temporary.resolve("hooks.json");
        Files.writeString(hooks, """
                {"hooks":{"Stop":[{"hooks":[{"type":"command","command":"existing"}]}]}}
                """);
        Path config = temporary.resolve("config.toml");
        IntegrationResult result = new CodexIntegration().enable(hooks, command());
        assertEquals(IntegrationResult.Status.ENABLED, result.status(), result.fullMessage());
        assertTrue(result.fullMessage().contains("/hooks"));
        assertFalse(Files.exists(config), "config.toml must not be created or modified");

        JsonNode root = read(hooks);
        assertEquals("existing", root.path("hooks").path("Stop").get(0)
                .path("hooks").get(0).path("command").asText());
        assertTrue(new CodexIntegration().isInstalled(hooks, "conn-123"));
        JsonNode ourHandler = root.path("hooks").path("PermissionRequest").get(0)
                .path("hooks").get(0);
        assertTrue(ourHandler.path("command").asText().contains("roaderagent-hook-bridge"));
        assertTrue(ourHandler.path("commandWindows").asText().startsWith("& "),
                "Codex 0.172 uses a PowerShell shell on Windows");
        assertTrue(ourHandler.path("commandWindows").asText().contains("'-jar'"));
        assertFalse(ourHandler.has("args"), "Codex command handlers use a single command string");

        IntegrationResult disabled = new CodexIntegration().disable(hooks, "conn-123");
        assertEquals(IntegrationResult.Status.DISABLED, disabled.status());
        JsonNode after = read(hooks);
        assertEquals("existing", after.path("hooks").path("Stop").get(0)
                .path("hooks").get(0).path("command").asText());
        assertFalse(new CodexIntegration().isInstalled(hooks, "conn-123"));
    }
}
