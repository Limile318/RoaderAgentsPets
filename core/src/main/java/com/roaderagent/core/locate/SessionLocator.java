package com.roaderagent.core.locate;

import com.roaderagent.core.domain.SessionKey;
import com.roaderagent.core.domain.SessionSnapshot;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Activates the original window only when the target session can be verified. A project name,
 * a terminal host or a title alone never proves that a specific tab belongs to a session.
 */
public final class SessionLocator
{
    private static final Duration START_TIME_TOLERANCE = Duration.ofSeconds(2);

    private final WindowGateway gateway;

    public SessionLocator(WindowGateway gateway)
    {
        this.gateway = gateway;
    }

    /**
     * Attempts to locate a session.
     *
     * @param snapshot session snapshot
     * @param binding optional user binding
     * @return result
     */
    public LocateResult locate(SessionSnapshot snapshot, WindowBinding binding)
    {
        return locate(snapshot.key(), snapshot.projectName(), snapshot.projectPath(), binding);
    }

    /**
     * Attempts to locate a session without a snapshot.
     *
     * @param key session key
     * @param projectName display project
     * @param projectPath project path
     * @param binding optional binding
     * @return result
     */
    public LocateResult locate(SessionKey key, String projectName, String projectPath, WindowBinding binding)
    {
        List<String> info = copyableInfo(key, projectName, projectPath, binding, null);
        if (binding == null)
        {
            return LocateResult.infoOnly("未绑定可验证的窗口。可复制会话标识，在原工具中定位。", info, null);
        }
        Optional<WindowSnapshot> windowOptional = gateway.findWindow(binding.handle());
        if (windowOptional.isEmpty())
        {
            return LocateResult.infoOnly("绑定的窗口已关闭，未激活任何窗口。", info, null);
        }
        WindowSnapshot window = windowOptional.get();
        info = copyableInfo(key, projectName, projectPath, binding, window);
        if (window.pid() != binding.pid())
        {
            return LocateResult.infoOnly("窗口进程已变化，无法证明仍属于该会话。", info, window);
        }
        if (binding.processStart() == null)
        {
            return LocateResult.infoOnly("绑定缺少进程创建时间，无法完成验证，未激活。", info, window);
        }
        if (window.processStart() == null)
        {
            return LocateResult.infoOnly("无法验证窗口进程创建时间，未激活。", info, window);
        }
        Duration delta = Duration.between(binding.processStart(), window.processStart()).abs();
        if (delta.compareTo(START_TIME_TOLERANCE) > 0)
        {
            return LocateResult.infoOnly("窗口进程创建时间不匹配，未激活。", info, window);
        }
        if (!titleContainsSession(window.title(), key.nativeSessionId()))
        {
            return LocateResult.infoOnly(
                    "窗口标题不包含该会话标识，无法证明是正确标签页。可复制定位信息。", info, window);
        }
        boolean activated = gateway.activate(window.handle());
        if (!activated)
        {
            gateway.flash(window.handle());
            return new LocateResult(LocateResult.Status.FAILED,
                    "Windows 拒绝前台激活；已请求任务栏闪烁，请手动切换。", info, window);
        }
        return new LocateResult(LocateResult.Status.ACTIVATED, "已切换到验证过的原会话窗口。", info, window);
    }

    private boolean titleContainsSession(String title, String sessionId)
    {
        if (title == null || sessionId == null || sessionId.isBlank())
        {
            return false;
        }
        return title.contains(sessionId) || title.toLowerCase(java.util.Locale.ROOT)
                .contains(sessionId.toLowerCase(java.util.Locale.ROOT));
    }

    private List<String> copyableInfo(
            SessionKey key,
            String projectName,
            String projectPath,
            WindowBinding binding,
            WindowSnapshot window)
    {
        List<String> info = new ArrayList<>();
        info.add("Agent：" + key.agent().displayName());
        info.add("项目：" + (projectName == null || projectName.isBlank() ? "未命名项目" : projectName));
        if (projectPath != null && !projectPath.isBlank())
        {
            info.add("项目路径：" + projectPath);
        }
        info.add("原生会话 ID：" + key.nativeSessionId());
        info.add("连接实例：" + key.connectorId());
        if (binding != null)
        {
            info.add("绑定窗口句柄：" + binding.handle() + "，进程 " + binding.pid());
        }
        if (window != null && window.title() != null)
        {
            info.add("窗口标题（仅参考）：" + window.title());
        }
        return info;
    }
}
