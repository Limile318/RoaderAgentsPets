package com.roaderagent.core.role;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.settings.ModelReplySettings;
import com.roaderagent.core.util.Json;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * OpenAI-compatible Chat Completions protocol client for pet role lines. It sends only safe
 * role-card wording fields, the Agent-level event category/state and the output limits; agent
 * prompts, files, paths, session ids, permission summaries and keys are never included. This
 * class deliberately does not judge wording: final display validation belongs to
 * {@link ReplyLinePolicy} so the model, presets, local lines and the editor share one entry.
 */
public final class ModelReplyClient
{
    public static final int MAX_RESPONSE_BYTES = 256 * 1024;

    /**
     * Protocol outcome.
     */
    public enum Status
    {
        OK,
        DISABLED,
        INVALID_CONFIG,
        BUDGET_UNVERIFIED,
        AUTH,
        RATE_LIMIT,
        TIMEOUT,
        NETWORK,
        FORMAT
    }

    /**
     * Result of one generation request.
     *
     * @param status protocol status
     * @param text complete parsed content, null on failure
     * @param detail safe failure detail without response bodies or secrets
     * @param latencyMillis elapsed time
     * @param inputTokens input tokens reported by the provider, 0 when absent
     * @param outputTokens output tokens reported by the provider, 0 when absent
     * @param usageSource "供应商报告", "本地估算" or "未提供"
     * @param facts facts that were allowed to leave the process, null on pre-send failure
     * @param optionalContextSent whether optional context was included
     */
    public record Result(Status status, String text, String detail, long latencyMillis,
            int inputTokens, int outputTokens, String usageSource, ReplyEventFacts facts,
            boolean optionalContextSent)
    {
        /**
         * Compatibility constructor for callers that only need the protocol result.
         *
         * @param status protocol status
         * @param text complete text
         * @param detail safe detail
         * @param latencyMillis elapsed time
         */
        public Result(Status status, String text, String detail, long latencyMillis)
        {
            this(status, text, detail, latencyMillis, 0, 0, "未提供", null, false);
        }

        public boolean isOk()
        {
            return status == Status.OK;
        }
    }

    /**
     * Fixed connection-probe categories.
     */
    public enum ProbeStatus
    {
        SUCCESS,
        NETWORK,
        AUTH,
        RATE_LIMIT,
        SERVICE,
        TIMEOUT,
        CONFIG
    }

    /**
     * Probe outcome. Only the category and duration are exposed.
     *
     * @param status probe category
     * @param latencyMillis elapsed time
     */
    public record ProbeResult(ProbeStatus status, long latencyMillis)
    {
    }

    private static final ScheduledExecutorService WATCHDOG =
            Executors.newSingleThreadScheduledExecutor(runnable ->
            {
                Thread thread = new Thread(runnable, "roaderagent-http-watchdog");
                thread.setDaemon(true);
                return thread;
            });

    private final Duration timeout;
    private final boolean allowCleartextLoopbackForTests;
    private final java.util.Set<String> rejectedBudgetCombinations =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    public ModelReplyClient()
    {
        this(Duration.ofSeconds(60), false);
    }

    public ModelReplyClient(Duration timeout, boolean allowCleartextLoopbackForTests)
    {
        this.timeout = timeout;
        this.allowCleartextLoopbackForTests = allowCleartextLoopbackForTests;
    }

    /**
     * Requests one role line with default limits.
     *
     * @param settings settings
     * @param apiKey user-provided key, never logged
     * @param card active role card
     * @param kind event kind
     * @param state normalized state enum text
     * @return protocol result
     */
    public Result complete(ModelReplySettings settings, String apiKey, RoleCard card,
            EventKind kind, String state)
    {
        return complete(settings, apiKey, card, kind, state, ReplyLimits.defaults());
    }

    /**
     * Requests one role line.
     *
     * @param settings settings
     * @param apiKey user-provided key, never logged
     * @param card active role card
     * @param kind event kind
     * @param state normalized state enum text
     * @param limits output limits included in the prompt
     * @return protocol result
     */
    public Result complete(ModelReplySettings settings, String apiKey, RoleCard card,
            EventKind kind, String state, ReplyLimits limits)
    {
        return complete(settings, apiKey, card, kind, state, limits, null);
    }

    /**
     * Requests one role line with whitelisted event facts and the v0.3.8 single-call budget.
     *
     * @param settings settings
     * @param apiKey user-provided key, never logged
     * @param card active role card
     * @param kind event kind
     * @param state normalized state enum text
     * @param limits output limits included in the prompt
     * @param facts whitelisted event facts, null for the legacy base prompt
     * @return protocol result
     */
    public Result complete(ModelReplySettings settings, String apiKey, RoleCard card,
            EventKind kind, String state, ReplyLimits limits, ReplyEventFacts facts)
    {
        long start = System.nanoTime();
        String configError = validate(settings, apiKey);
        if (configError != null)
        {
            return new Result(settings != null && !settings.enabled ? Status.DISABLED
                    : Status.INVALID_CONFIG, null, configError, elapsed(start));
        }
        if (facts != null && !facts.isBaseComplete())
        {
            return new Result(Status.INVALID_CONFIG, null, "事件事实不完整，改用本地台词",
                    elapsed(start));
        }
        ModelProviderCapability.Capability capability = ModelProviderCapability.resolve(
                settings.endpoint, settings.model, allowCleartextLoopbackForTests);
        if (!capability.verified())
        {
            return new Result(Status.BUDGET_UNVERIFIED, null, capability.localReason(),
                    elapsed(start));
        }
        String combination = settings.endpoint + "|" + settings.model;
        if (rejectedBudgetCombinations.contains(combination))
        {
            return new Result(Status.BUDGET_UNVERIFIED, null,
                    "该端点与模型组合的硬上限已停用，需重新核实", elapsed(start));
        }
        ReplyLimits effectiveLimits = limits == null ? ReplyLimits.defaults() : limits;
        String system = systemPrompt(card, effectiveLimits, facts != null, true);
        String baseBlock = facts == null
                ? legacyBaseBlock(kind, state)
                : facts.baseContext() + "\n要求：" + eventRule(kind);
        String optional = facts == null ? "" : facts.optionalContext();
        if (!optional.isBlank())
        {
            optional = optional + "\n台词中必须明确出现上述类别原词。";
        }
        int optionalTokens = ReplyTokenBudget.estimate(optional);
        if (optionalTokens > ReplyTokenBudget.MAX_OPTIONAL_TOKENS)
        {
            optional = "";
            optionalTokens = 0;
        }
        int inputTokens = ReplyTokenBudget.estimateMessages(system,
                joinBlocks(baseBlock, optional));
        if (inputTokens > ReplyTokenBudget.MAX_INPUT_TOKENS && !optional.isEmpty())
        {
            optional = "";
            optionalTokens = 0;
            inputTokens = ReplyTokenBudget.estimateMessages(system, baseBlock);
        }
        if (inputTokens > ReplyTokenBudget.MAX_INPUT_TOKENS)
        {
            system = systemPrompt(card, effectiveLimits, facts != null, false);
            inputTokens = ReplyTokenBudget.estimateMessages(system, baseBlock);
        }
        if (inputTokens > ReplyTokenBudget.MAX_INPUT_TOKENS)
        {
            return new Result(Status.INVALID_CONFIG, null,
                    "基础事件输入超过 480 tokens，改用本地台词", elapsed(start));
        }
        ObjectNode body = Json.mapper().createObjectNode();
        body.put("model", settings.model);
        body.put("stream", false);
        body.put("temperature", 0.7);
        if (capability.disableThinking())
        {
            body.putObject("thinking").put("type", "disabled");
        }
        body.put(capability.outputCapField().wireName(), ReplyTokenBudget.MAX_OUTPUT_TOKENS);
        ArrayNode messages = body.putArray("messages");
        messages.addObject().put("role", "system").put("content", system);
        messages.addObject().put("role", "user")
                .put("content", joinBlocks(baseBlock, optional));
        HttpRequest request;
        try
        {
            request = HttpRequest.newBuilder(URI.create(settings.endpoint))
                    .timeout(timeout)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .header("Authorization", "Bearer " + apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(
                            Json.mapper().writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
        }
        catch (Exception exception)
        {
            return new Result(Status.INVALID_CONFIG, null, "端点或请求格式无效", elapsed(start));
        }
        HttpResponse<InputStream> response;
        try
        {
            response = httpClient().send(request, HttpResponse.BodyHandlers.ofInputStream());
        }
        catch (HttpTimeoutException exception)
        {
            return new Result(Status.TIMEOUT, null, "请求超时", elapsed(start));
        }
        catch (UnknownHostException exception)
        {
            return new Result(Status.NETWORK, null, "网络不可用", elapsed(start));
        }
        catch (SocketException exception)
        {
            return new Result(Status.NETWORK, null, "网络不可用", elapsed(start));
        }
        catch (IOException exception)
        {
            return new Result(Status.NETWORK, null, "网络不可用", elapsed(start));
        }
        catch (InterruptedException exception)
        {
            Thread.currentThread().interrupt();
            return new Result(Status.NETWORK, null, "请求被中断", elapsed(start));
        }
        int status = response.statusCode();
        if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308)
        {
            closeQuietly(response.body());
            return new Result(Status.INVALID_CONFIG, null, "服务返回重定向；已拒绝跟随",
                    elapsed(start));
        }
        if (status == 401 || status == 403)
        {
            closeQuietly(response.body());
            return new Result(Status.AUTH, null, "鉴权失败", elapsed(start));
        }
        if (status == 429)
        {
            closeQuietly(response.body());
            return new Result(Status.RATE_LIMIT, null, "服务限流", elapsed(start));
        }
        if (status < 200 || status >= 300)
        {
            closeQuietly(response.body());
            return new Result(Status.NETWORK, null, "服务返回异常状态", elapsed(start));
        }
        byte[] bytes = readBounded(response.body(), timeout);
        if (bytes == null)
        {
            return new Result(Status.TIMEOUT, null, "响应读取超时", elapsed(start));
        }
        if (bytes.length > MAX_RESPONSE_BYTES)
        {
            return new Result(Status.FORMAT, null, "响应过大", elapsed(start));
        }
        try
        {
            JsonNode root = Json.mapper().readTree(bytes);
            int reportedInput = safeUsage(root, "prompt_tokens");
            int reportedOutput = safeUsage(root, "completion_tokens");
            String usageSource = reportedInput > 0 || reportedOutput > 0
                    ? "供应商报告" : "未提供";
            JsonNode choices = root.path("choices");
            if (!choices.isArray() || choices.isEmpty())
            {
                return new Result(Status.FORMAT, null, "响应缺少 choices", elapsed(start));
            }
            JsonNode choice = choices.get(0);
            String finishReason = choice.path("finish_reason").asText("");
            if ("length".equalsIgnoreCase(finishReason))
            {
                return new Result(Status.FORMAT, null, "响应被截断", elapsed(start));
            }
            if ("content_filter".equalsIgnoreCase(finishReason))
            {
                return new Result(Status.FORMAT, null, "响应被内容过滤", elapsed(start));
            }
            if (!finishReason.isBlank() && !"stop".equalsIgnoreCase(finishReason))
            {
                return new Result(Status.FORMAT, null, "响应非正常终止", elapsed(start));
            }
            JsonNode message = choice.path("message");
            if (message.has("tool_calls") && message.path("tool_calls").size() > 0)
            {
                return new Result(Status.FORMAT, null, "响应包含工具调用", elapsed(start));
            }
            JsonNode content = message.path("content");
            if (!content.isTextual() || content.asText().isBlank())
            {
                return new Result(Status.FORMAT, null, "响应缺少纯文本内容", elapsed(start));
            }
            if (reportedInput > ReplyTokenBudget.MAX_INPUT_TOKENS
                    || reportedOutput > ReplyTokenBudget.MAX_OUTPUT_TOKENS)
            {
                rejectedBudgetCombinations.add(combination);
                return new Result(Status.BUDGET_UNVERIFIED, null,
                        "供应商报告用量超过已确认预算，已停用该组合硬上限", elapsed(start),
                        reportedInput, reportedOutput, usageSource, facts, !optional.isEmpty());
            }
            return new Result(Status.OK, content.asText(), null, elapsed(start),
                    reportedInput, reportedOutput, usageSource, facts, !optional.isEmpty());
        }
        catch (Exception exception)
        {
            return new Result(Status.FORMAT, null, "响应不是有效 JSON", elapsed(start));
        }
    }

    private int safeUsage(JsonNode root, String field)
    {
        JsonNode value = root.path("usage").path(field);
        if (!value.isNumber())
        {
            return 0;
        }
        long tokens = value.asLong();
        return tokens <= 0 || tokens > 10_000_000L ? 0 : (int) tokens;
    }

    private String joinBlocks(String base, String optional)
    {
        if (optional == null || optional.isBlank())
        {
            return base == null ? "" : base;
        }
        return (base == null || base.isBlank() ? "" : base + "\n") + optional;
    }

    private String legacyBaseBlock(EventKind kind, String state)
    {
        return "事件类型： " + kind.name() + "\n状态： " + nullSafe(state, "UNKNOWN")
                + "\n要求：" + eventRule(kind);
    }

    private String eventRule(EventKind kind)
    {
        RoleEventCategory category = RoleEventCategory.fromEventKind(kind);
        return switch (category)
        {
            case TURN_END -> "本轮结束或来源标记的任务完成属于正常结束，不是失败。"
                    + "不得使用失败、错误、出错、异常、问题、崩溃、报错等判断；只说明这一轮已经结束。";
            case PERMISSION -> "这是等待用户回到原工具确认的请求，不是执行失败；"
                    + "不要编造审批结果或操作步骤。";
            case PROGRESS -> "这是正常进度更新，不要描述为失败或异常，也不要声称整体完成。";
            case FAILURE -> "来源报告了错误；可以描述需要留意，但不要编造原因或结果。";
        };
    }

    /**
     * Runs one fixed, minimal connection probe with the saved endpoint, model and credential.
     * The request never contains the original event, role card or generated wording.
     *
     * @param settings saved settings
     * @param apiKey saved credential, may be null
     * @return fixed probe category
     */
    public ProbeResult probe(ModelReplySettings settings, String apiKey)
    {
        long start = System.nanoTime();
        String configError = validate(settings, apiKey);
        if (configError != null)
        {
            return new ProbeResult(ProbeStatus.CONFIG, elapsed(start));
        }
        String probeSystem = "只回复：连接正常";
        String probeUser = "连接测试";
        if (ReplyTokenBudget.estimateMessages(probeSystem, probeUser)
                > ReplyTokenBudget.MAX_PROBE_INPUT_TOKENS)
        {
            return new ProbeResult(ProbeStatus.CONFIG, elapsed(start));
        }
        ObjectNode body = Json.mapper().createObjectNode();
        body.put("model", settings.model);
        body.put("stream", false);
        body.put("temperature", 0);
        ModelProviderCapability.Capability capability = ModelProviderCapability.resolve(
                settings.endpoint, settings.model, allowCleartextLoopbackForTests);
        if (capability.disableThinking())
        {
            body.putObject("thinking").put("type", "disabled");
        }
        body.put("max_tokens", ReplyTokenBudget.MAX_PROBE_OUTPUT_TOKENS);
        ArrayNode messages = body.putArray("messages");
        messages.addObject().put("role", "system").put("content", probeSystem);
        messages.addObject().put("role", "user").put("content", probeUser);
        Duration probeTimeout = Duration.ofSeconds(8);
        HttpRequest request;
        try
        {
            request = HttpRequest.newBuilder(URI.create(settings.endpoint))
                    .timeout(probeTimeout)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .header("Authorization", "Bearer " + apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(
                            Json.mapper().writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
        }
        catch (Exception exception)
        {
            return new ProbeResult(ProbeStatus.CONFIG, elapsed(start));
        }
        HttpResponse<InputStream> response;
        try
        {
            response = httpClient().send(request, HttpResponse.BodyHandlers.ofInputStream());
        }
        catch (HttpTimeoutException exception)
        {
            return new ProbeResult(ProbeStatus.TIMEOUT, elapsed(start));
        }
        catch (UnknownHostException exception)
        {
            return new ProbeResult(ProbeStatus.NETWORK, elapsed(start));
        }
        catch (SocketException exception)
        {
            return new ProbeResult(ProbeStatus.NETWORK, elapsed(start));
        }
        catch (javax.net.ssl.SSLException exception)
        {
            return new ProbeResult(ProbeStatus.NETWORK, elapsed(start));
        }
        catch (IOException exception)
        {
            return new ProbeResult(ProbeStatus.NETWORK, elapsed(start));
        }
        catch (InterruptedException exception)
        {
            Thread.currentThread().interrupt();
            return new ProbeResult(ProbeStatus.TIMEOUT, elapsed(start));
        }
        int status = response.statusCode();
        if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308)
        {
            closeQuietly(response.body());
            return new ProbeResult(ProbeStatus.CONFIG, elapsed(start));
        }
        if (status == 401 || status == 403)
        {
            closeQuietly(response.body());
            return new ProbeResult(ProbeStatus.AUTH, elapsed(start));
        }
        if (status == 429)
        {
            closeQuietly(response.body());
            return new ProbeResult(ProbeStatus.RATE_LIMIT, elapsed(start));
        }
        if (status < 200 || status >= 300)
        {
            closeQuietly(response.body());
            return new ProbeResult(ProbeStatus.SERVICE, elapsed(start));
        }
        byte[] bytes = readBounded(response.body(), probeTimeout);
        if (bytes == null)
        {
            return new ProbeResult(ProbeStatus.TIMEOUT, elapsed(start));
        }
        if (bytes.length > MAX_RESPONSE_BYTES)
        {
            return new ProbeResult(ProbeStatus.SERVICE, elapsed(start));
        }
        try
        {
            JsonNode root = Json.mapper().readTree(bytes);
            JsonNode choices = root.path("choices");
            if (!choices.isArray() || choices.isEmpty())
            {
                return new ProbeResult(ProbeStatus.SERVICE, elapsed(start));
            }
            JsonNode content = choices.get(0).path("message").path("content");
            if (!content.isValueNode() || content.asText().isBlank())
            {
                return new ProbeResult(ProbeStatus.SERVICE, elapsed(start));
            }
            return new ProbeResult(ProbeStatus.SUCCESS, elapsed(start));
        }
        catch (Exception exception)
        {
            return new ProbeResult(ProbeStatus.SERVICE, elapsed(start));
        }
    }

    private HttpClient httpClient()
    {
        return HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(4))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    private String validate(ModelReplySettings settings, String apiKey)
    {
        if (settings == null || !settings.enabled)
        {
            return "模型回复未启用";
        }
        if (settings.endpoint == null || settings.endpoint.isBlank())
        {
            return "未设置 HTTPS Chat Completions 端点";
        }
        URI uri;
        try
        {
            uri = URI.create(settings.endpoint);
        }
        catch (Exception exception)
        {
            return "端点格式无效";
        }
        boolean https = "https".equalsIgnoreCase(uri.getScheme());
        boolean testLoopback = allowCleartextLoopbackForTests
                && "http".equalsIgnoreCase(uri.getScheme())
                && "127.0.0.1".equals(uri.getHost());
        if (!https && !testLoopback)
        {
            return "端点必须使用 HTTPS（测试端点仅允许显式回环）";
        }
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null)
        {
            return "端点不能内嵌凭据或片段";
        }
        String path = uri.getPath();
        if (path == null || !path.endsWith("/chat/completions"))
        {
            return "端点必须是完整的 .../chat/completions URL，不能只填服务根地址";
        }
        if (settings.model == null || settings.model.isBlank())
        {
            return "未设置模型标识";
        }
        if (apiKey == null || apiKey.isBlank())
        {
            return "缺少桌宠模型凭据";
        }
        return null;
    }

    private byte[] readBounded(InputStream stream, Duration budget)
    {
        if (stream == null)
        {
            return new byte[0];
        }
        long deadline = System.nanoTime() + Math.max(1, budget.toNanos());
        ScheduledFuture<?> watchdog = WATCHDOG.schedule(() ->
        {
            try
            {
                stream.close();
            }
            catch (IOException ignored)
            {
                // The read loop reports the closed stream as a timeout.
            }
        }, Math.max(1, budget.toMillis()), TimeUnit.MILLISECONDS);
        try (InputStream input = stream)
        {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1)
            {
                output.write(buffer, 0, read);
                if (output.size() > MAX_RESPONSE_BYTES)
                {
                    return output.toByteArray();
                }
                if (System.nanoTime() > deadline)
                {
                    return null;
                }
            }
            return output.toByteArray();
        }
        catch (IOException exception)
        {
            return System.nanoTime() >= deadline ? null : new byte[0];
        }
        finally
        {
            watchdog.cancel(false);
        }
    }

    private void closeQuietly(InputStream stream)
    {
        if (stream == null)
        {
            return;
        }
        try
        {
            stream.close();
        }
        catch (IOException ignored)
        {
            // Best effort.
        }
    }

    private String systemPrompt(RoleCard card, ReplyLimits limits, boolean eventBound,
            boolean includeExtras)
    {
        RoleCard effective = card == null ? RoleCard.neutral() : card;
        StringBuilder builder = new StringBuilder();
        builder.append("你只负责桌面桌宠的一句中文台词。只输出纯文本，不要解释、不要Markdown、")
                .append("不要调用工具、不要输出权限结论或操作步骤。\n");
        builder.append("只描述当前可核实的状态和语气；不要命令、建议、指导用户操作，")
                .append("不要承诺后续关注或说指向具体做法的话。\n");
        builder.append("不要提到任何会话、项目、路径、标识、命令或凭据。\n");
        if (eventBound)
        {
            builder.append("只能使用下方白名单事件事实；不得新增主题、审批决定、整体结果或")
                    .append("未证实陈述。没有给出可选类别时不要猜测。\n");
            builder.append("若下方给出可选类别（动作、问题类别、主题或阶段），必须把它自然")
                    .append("融入台词，不能省略或只回复通用结束语。\n");
        }
        builder.append("只输出一段连续纯文本，不要手动换行；系统会每行填满 ")
                .append(limits.charsPerLine())
                .append(" 个非标点字符（标点不计数），最多 ")
                .append(limits.maxLines()).append(" 行；句末必须有句号、问号或感叹号。\n");
        builder.append("角色名：").append(safeRole(effective.name, "桌宠", 40)).append('\n');
        builder.append("称呼：").append(safeRole(effective.address, "你", 20)).append('\n');
        builder.append("语气：").append(safeRole(effective.tone, "平静、简短", 60)).append('\n');
        if (includeExtras && effective.commonPhrases != null
                && !effective.commonPhrases.isEmpty())
        {
            List<String> phrases = effective.commonPhrases.stream()
                    .map(value -> safeRole(value, null, 40))
                    .filter(java.util.Objects::nonNull)
                    .limit(1)
                    .toList();
            if (!phrases.isEmpty())
            {
                builder.append("常用表达：").append(String.join("｜", phrases)).append('\n');
            }
        }
        return builder.toString();
    }

    /**
     * Keeps a user role field only when it cannot carry a path, credential, URL, line break or
     * an overlong instruction-like block. Rejected fields are omitted, never rewritten.
     *
     * @param value field value
     * @param fallback value when the field is empty, null to omit
     * @param maxLength maximum accepted code points
     * @return safe value or null
     */
    private String safeRole(String value, String fallback, int maxLength)
    {
        if (value == null || value.isBlank())
        {
            return fallback;
        }
        String stripped = value.strip();
        if (stripped.codePointCount(0, stripped.length()) > maxLength
                || stripped.contains("\n") || stripped.contains("\r")
                || stripped.contains("/") || stripped.contains("\\")
                || stripped.contains("://") || stripped.matches(".*[A-Za-z]:.*"))
        {
            return fallback;
        }
        return stripped;
    }

    private String nullSafe(String value, String fallback)
    {
        return value == null || value.isBlank() ? fallback : value;
    }

    private long elapsed(long startNanos)
    {
        return Math.max(0, (System.nanoTime() - startNanos) / 1_000_000L);
    }
}
