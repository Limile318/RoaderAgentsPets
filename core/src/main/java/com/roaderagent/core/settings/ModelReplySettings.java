package com.roaderagent.core.settings;

import java.time.Instant;

/**
 * Pet model-reply settings. The API key itself is never stored here; only a DPAPI credential
 * reference is persisted. Enabling requires an explicit user-confirmed HTTPS endpoint.
 */
public final class ModelReplySettings
{
    public boolean enabled;
    public String endpoint;
    public String model;
    public String credentialRef;
    public String credentialEndpoint;
    public String status = "未配置";
    public String lastError;
    public long configGeneration;
    public Instant updatedAt;

    /**
     * Event-context enhancement consent. Off by default. Enabling requires an explicit
     * confirmation bound to the exact endpoint that may receive the whitelisted facts; an
     * endpoint change or authorization loss disables it in the same settings commit.
     */
    public boolean enhancementEnabled;
    /** Endpoint the enhancement consent was granted for. */
    public String enhancementEndpoint;
    /** Last confirmation time, local metadata only. */
    public Instant enhancementAgreedAt;

    /**
     * Returns a safe diagnostic line without the key or request content.
     *
     * @return line
     */
    public String describe()
    {
        return (enabled ? "已启用" : "已关闭")
                + " · " + (endpoint == null || endpoint.isBlank() ? "未设置端点" : endpoint)
                + " · " + (model == null || model.isBlank() ? "未设置模型" : model)
                + " · " + (credentialRef == null || credentialRef.isBlank() ? "无凭据引用" : "已绑定凭据")
                + " · " + (status == null ? "无状态" : status);
    }
}
