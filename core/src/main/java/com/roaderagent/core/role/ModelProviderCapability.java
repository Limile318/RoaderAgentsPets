package com.roaderagent.core.role;

import java.net.URI;
import java.util.Locale;

/**
 * Provider capability gate for the v0.3.8 single-call budget. A provider combination is usable
 * only when the main process can state, before sending, both (a) the exact model family and
 * (b) a request field that caps visible output together with any billable reasoning. Unknown
 * compatible endpoints fall back to local wording instead of claiming a hard limit.
 */
public final class ModelProviderCapability
{
    /** Name of the request field that carries the output cap. */
    public enum OutputCapField
    {
        MAX_COMPLETION_TOKENS("max_completion_tokens"),
        MAX_TOKENS("max_tokens");

        private final String wireName;

        OutputCapField(String wireName)
        {
            this.wireName = wireName;
        }

        public String wireName()
        {
            return wireName;
        }
    }

    /**
     * Verified capability for one endpoint/model combination.
     *
     * @param verified whether the hard output cap and token accounting are established
     * @param outputCapField request field carrying the cap
     * @param disableThinking whether a provider thinking mode must be explicitly disabled so
     *                        the output cap covers visible output only
     * @param reason safe reason when unverified
     */
    public record Capability(boolean verified, OutputCapField outputCapField,
            boolean disableThinking, String reason)
    {
        /**
         * Returns the safe local-fallback reason.
         *
         * @return reason
         */
        public String localReason()
        {
            return verified ? "" : reason;
        }
    }

    private static final Capability UNVERIFIED = new Capability(false, OutputCapField.MAX_TOKENS,
            false, "该端点与模型组合的输出硬上限无法核实");

    private ModelProviderCapability()
    {
    }

    /**
     * Resolves a capability from the endpoint and model.
     *
     * @param endpoint configured Chat Completions endpoint
     * @param model configured model id
     * @param allowCleartextLoopbackTest true only for explicit loopback test clients
     * @return capability, never null
     */
    public static Capability resolve(String endpoint, String model,
            boolean allowCleartextLoopbackTest)
    {
        if (endpoint == null || endpoint.isBlank() || model == null || model.isBlank())
        {
            return UNVERIFIED;
        }
        URI uri;
        try
        {
            uri = URI.create(endpoint);
        }
        catch (IllegalArgumentException exception)
        {
            return UNVERIFIED;
        }
        String host = uri.getHost();
        if (host == null)
        {
            return UNVERIFIED;
        }
        String normalizedHost = host.toLowerCase(Locale.ROOT);
        if (allowCleartextLoopbackTest
                && ("127.0.0.1".equals(normalizedHost) || "localhost".equals(normalizedHost))
                && "http".equalsIgnoreCase(uri.getScheme()))
        {
            // The loopback test server does not parse token fields. It is accepted only in unit
            // tests that explicitly construct a test client, never in production settings.
            return new Capability(true, OutputCapField.MAX_TOKENS, false, "");
        }
        if ("api.openai.com".equals(normalizedHost) && supportsCompletionCap(model))
        {
            return new Capability(true, OutputCapField.MAX_COMPLETION_TOKENS, false, "");
        }
        if ("api.deepseek.com".equals(normalizedHost) && supportsDeepSeekCap(model))
        {
            // DeepSeek documents max_tokens as the maximum generated tokens; usage reports
            // completion_tokens including reasoning. Thinking is explicitly disabled so the
            // 96-token hard cap covers visible output only.
            return new Capability(true, OutputCapField.MAX_TOKENS, true, "");
        }
        return UNVERIFIED;
    }

    private static boolean supportsDeepSeekCap(String model)
    {
        String normalized = model.strip().toLowerCase(Locale.ROOT);
        return normalized.equals("deepseek-flash") || normalized.equals("deepseek-v4-pro")
                || normalized.equals("deepseek-chat") || normalized.equals("deepseek-reasoner");
    }

    /**
     * Models whose Chat Completions implementation accepts {@code max_completion_tokens} as a
     * hard cap covering visible output and billed reasoning. This list is intentionally narrow
     * and must be extended only after checking the target model family.
     *
     * @param model model id
     * @return true when the field is verified
     */
    private static boolean supportsCompletionCap(String model)
    {
        String normalized = model.strip().toLowerCase(Locale.ROOT);
        return normalized.startsWith("gpt-4o") || normalized.startsWith("gpt-4.1")
                || normalized.startsWith("gpt-5") || normalized.startsWith("chatgpt-4o")
                || normalized.startsWith("o1") || normalized.startsWith("o3")
                || normalized.startsWith("o4");
    }

    /**
     * Returns the unverified capability used for a safe local fallback.
     *
     * @return unverified capability
     */
    public static Capability unverified()
    {
        return UNVERIFIED;
    }
}
