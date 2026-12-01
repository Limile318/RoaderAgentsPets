package com.roaderagent.core.adapter;

import com.roaderagent.core.domain.AgentKind;

import java.util.List;

/**
 * Declares the reserved managed adapters without enabling them. This keeps protocol and UI
 * language honest: App Server and DeepSeek Harness are compatibility-verification entries.
 */
public final class ManagedAdapterRegistry
{
    private static final List<ManagedAdapter> ADAPTERS = List.of(
            new Reserved("codex-app-server", AgentKind.CODEX_APP_SERVER,
                    "首版仅预留接口；未验证附着既有 CLI/Desktop 会话、原生审批回路或原窗口定位"),
            new Reserved("deepseek-harness", AgentKind.DEEPSEEK_HARNESS,
                    "首版仅预留接口；SDK 主要管理自己启动的进程，额度与实时上下文占比待核实"));

    private ManagedAdapterRegistry()
    {
    }

    /**
     * Returns reserved adapters.
     *
     * @return adapters
     */
    public static List<ManagedAdapter> adapters()
    {
        return ADAPTERS;
    }

    private record Reserved(
            String adapterId,
            AgentKind agent,
            String limitation) implements ManagedAdapter
    {
        @Override
        public boolean implemented()
        {
            return false;
        }

        @Override
        public boolean canAttachExistingCli()
        {
            return false;
        }

        @Override
        public boolean canRequestApproval()
        {
            return false;
        }
    }
}
