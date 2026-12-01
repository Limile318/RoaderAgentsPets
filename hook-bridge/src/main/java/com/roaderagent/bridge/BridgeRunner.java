package com.roaderagent.bridge;

import com.fasterxml.jackson.databind.JsonNode;
import com.roaderagent.core.discovery.ProcessIdentityReader;
import com.roaderagent.core.discovery.RegistrationRecord;
import com.roaderagent.core.discovery.RegistrationStore;
import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.mapping.ClaudeHookMapper;
import com.roaderagent.core.mapping.CodexHookMapper;
import com.roaderagent.core.mapping.HookEventMapper;
import com.roaderagent.core.mapping.HookPayload;
import com.roaderagent.core.mapping.MappingException;
import com.roaderagent.core.mapping.StatusLineFormatter;
import com.roaderagent.core.mapping.StatusLineMapper;
import com.roaderagent.core.protocol.EnvelopeCodec;
import com.roaderagent.core.protocol.EventEnvelope;
import com.roaderagent.core.protocol.ProtocolException;
import com.roaderagent.core.util.Ids;
import com.roaderagent.core.util.Json;

import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;

/**
 * Runs one short-lived hook delivery. In event mode it writes nothing to stdout; in status
 * line mode it prints only the status text, never a decision.
 */
public final class BridgeRunner
{
    private static final int MAX_INPUT_BYTES = 256 * 1024;

    private final BridgeOptions options;
    private final EventSender sender;
    private final PrintStream stdout;
    private final PrintStream stderr;

    public BridgeRunner(BridgeOptions options, EventSender sender, PrintStream stdout, PrintStream stderr)
    {
        this.options = options;
        this.sender = sender;
        this.stdout = stdout;
        this.stderr = stderr;
    }

    /**
     * Processes one stdin payload.
     *
     * @param input raw stdin bytes
     * @return process exit code, always zero for observation failures
     */
    public int run(byte[] input)
    {
        if (input == null || input.length == 0 || input.length > MAX_INPUT_BYTES)
        {
            debug("ignored empty or oversized hook input");
            return 0;
        }
        JsonNode json;
        try
        {
            json = Json.mapper().readTree(input);
        }
        catch (Exception exception)
        {
            debug("hook input is not valid JSON");
            return 0;
        }
        if (json == null || !json.isObject())
        {
            debug("hook input is not a JSON object");
            return 0;
        }
        String deliveryId = Ids.random("dlv");
        HookPayload payload = new HookPayload(options.agent(), options.connectorId(), deliveryId,
                json, Instant.now());
        updateRegistration(json);

        if (options.statusLine())
        {
            String line = new StatusLineFormatter().format(json);
            stdout.println(line);
            stdout.flush();
            Optional<EventEnvelope> envelope = new StatusLineMapper().map(payload);
            envelope.ifPresent(this::sendEnvelope);
            return 0;
        }

        HookEventMapper mapper = options.agent() == AgentKind.CLAUDE_CODE
                ? new ClaudeHookMapper() : new CodexHookMapper();
        try
        {
            Optional<EventEnvelope> envelope = mapper.map(payload);
            envelope.ifPresent(this::sendEnvelope);
        }
        catch (MappingException exception)
        {
            debug("mapping failed: " + exception.getMessage());
        }
        return 0;
    }

    private void sendEnvelope(EventEnvelope envelope)
    {
        try
        {
            EventEnvelope withToken = new EventEnvelope(
                    envelope.schemaVersion(),
                    envelope.agent(),
                    envelope.connectorId(),
                    envelope.nativeSessionId(),
                    envelope.eventKind(),
                    envelope.sourceEventId(),
                    envelope.requestId(),
                    envelope.deliveryId(),
                    envelope.occurredAt(),
                    envelope.sequence(),
                    envelope.turnId(),
                    envelope.model(),
                    envelope.projectName(),
                    envelope.projectPath(),
                    envelope.summary(),
                    envelope.detail(),
                    envelope.toolName(),
                    envelope.outcome(),
                    envelope.resolution(),
                    envelope.context(),
                    envelope.quotas(),
                    options.token(),
                    envelope.actionCategory(),
                    envelope.questionCategory(),
                    envelope.topicCategory());
            byte[] bytes = EnvelopeCodec.encode(withToken);
            // Retry once with the same delivery id; this is still one logical delivery.
            if (!sender.send(bytes, options.sendTimeout()))
            {
                sender.send(bytes, options.sendTimeout());
            }
        }
        catch (ProtocolException exception)
        {
            debug("encode failed: " + exception.getCode());
        }
    }

    /**
     * Writes or removes a minimal discovery record while the desktop pet is closed. It never
     * writes SQLite and never stores prompts, commands or output.
     */
    private void updateRegistration(JsonNode json)
    {
        if (options.registrationRoot() == null || options.registrationRoot().isBlank())
        {
            return;
        }
        String eventName = firstText(json, "hook_event_name", "hookEventName", "event");
        if (eventName == null)
        {
            return;
        }
        String normalized = eventName.toLowerCase(java.util.Locale.ROOT).replace("_", "");
        if (!normalized.equals("sessionstart") && !normalized.equals("sessionend")
                && !normalized.equals("resume") && !normalized.equals("compact"))
        {
            return;
        }
        String sessionId = firstText(json, "session_id", "sessionId");
        if (sessionId == null)
        {
            return;
        }
        String cwd = firstText(json, "cwd", "working_directory", "workingDirectory");
        RegistrationStore store = new RegistrationStore(Path.of(options.registrationRoot()));
        try
        {
            if (normalized.equals("sessionend"))
            {
                removeRegistration(store, sessionId);
                return;
            }
            ProcessIdentityReader.ProcessIdentity identity = ProcessIdentityReader
                    .findAgentAncestor().orElse(null);
            RegistrationRecord record = new RegistrationRecord();
            record.agent = options.agent().wireName();
            record.connectorId = options.connectorId();
            record.nativeSessionId = sessionId;
            record.projectPath = cwd;
            record.projectName = projectName(cwd);
            record.loginSession = System.getenv("SESSIONNAME");
            record.registeredAt = Instant.now().toString();
            if (identity != null && "codex".equals(identity.agentName()))
            {
                record.pid = identity.pid();
                record.processStartedAt = identity.startedAt() == null
                        ? null : identity.startedAt().toString();
                record.executable = identity.executable();
                record.userName = identity.user();
                record.processVerified = true;
                record.note = "通过父链确认 Codex 进程";
            }
            else
            {
                record.processVerified = false;
                record.note = "未能通过父链确认 Codex 可执行文件；仅记录候选，不创建会话";
            }
            store.write(record);
        }
        catch (Exception exception)
        {
            debug("registration failed: " + exception.getClass().getSimpleName());
        }
    }

    private void removeRegistration(RegistrationStore store, String sessionId) throws java.io.IOException
    {
        ProcessIdentityReader.ProcessIdentity identity = ProcessIdentityReader
                .findAgentAncestor().orElse(null);
        if (identity != null)
        {
            store.removeMatching(options.agent().wireName(), options.connectorId(), sessionId,
                    identity.pid(), identity.startedAt());
            return;
        }
        // No ancestor evidence: remove only when the registered instance is no longer alive.
        for (RegistrationRecord record : store.list())
        {
            if (record.nativeSessionId.equals(sessionId)
                    && record.connectorId.equals(options.connectorId())
                    && record.pid != null
                    && !ProcessIdentityReader.isLive(record.pid, record.processStartedAt()))
            {
                store.removeMatching(record.agent, record.connectorId, record.nativeSessionId,
                        record.pid, record.processStartedAt());
            }
        }
    }

    private String firstText(JsonNode json, String... fields)
    {
        for (String field : fields)
        {
            JsonNode value = json.get(field);
            if (value != null && value.isValueNode() && !value.asText().isBlank())
            {
                return value.asText();
            }
        }
        return null;
    }

    private String projectName(String cwd)
    {
        if (cwd == null || cwd.isBlank())
        {
            return null;
        }
        try
        {
            Path name = Path.of(cwd).getFileName();
            return name == null ? null : name.toString();
        }
        catch (Exception exception)
        {
            return null;
        }
    }

    private void debug(String message)
    {
        if (options.debug())
        {
            stderr.println("roaderagent-bridge: " + message);
        }
    }

    /**
     * Reads stdin with a hard size limit.
     *
     * @return bytes, or empty when over the limit
     */
    public static byte[] readStdin() throws java.io.IOException
    {
        java.io.InputStream input = System.in;
        java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = input.read(buffer)) >= 0)
        {
            if (output.size() + read > MAX_INPUT_BYTES)
            {
                return new byte[0];
            }
            output.write(buffer, 0, read);
        }
        return output.toByteArray();
    }

    /**
     * Encodes UTF-8 text for tests.
     *
     * @param text text
     * @return bytes
     */
    public static byte[] utf8(String text)
    {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
