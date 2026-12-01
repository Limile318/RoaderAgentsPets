package com.roaderagent.connectors.opencode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Discovery through the official {@code opencode service status} command. The command only
 * reports the existing background service; this code never uses a request API that could start
 * a service implicitly.
 */
public final class OpenCodeDiscovery
{
    /**
     * Discovery result.
     *
     * @param status discovery status
     * @param endpoint validated endpoint when running
     * @param raw safe single-line output
     * @param detail failure detail
     */
    public record Result(Status status, OpenCodeEndpoint endpoint, String raw, String detail)
    {
        /**
         * Indicates whether a usable endpoint was found.
         *
         * @return true when running
         */
        public boolean isRunning()
        {
            return status == Status.RUNNING;
        }
    }

    public enum Status
    {
        RUNNING,
        STOPPED,
        NOT_INSTALLED,
        UNAVAILABLE
    }

    private final String command;
    private final long timeoutMillis;

    public OpenCodeDiscovery()
    {
        this(findOnPath(), 3000);
    }

    public OpenCodeDiscovery(String command, long timeoutMillis)
    {
        this.command = command;
        this.timeoutMillis = timeoutMillis;
    }

    /**
     * Runs status discovery.
     *
     * @return result
     */
    public Result discover()
    {
        if (command == null || command.isBlank())
        {
            return new Result(Status.NOT_INSTALLED, null, null, "未在 PATH 中找到 opencode");
        }
        ProcessBuilder builder = new ProcessBuilder(command, "service", "status");
        builder.redirectErrorStream(true);
        try
        {
            Process process = builder.start();
            boolean finished = process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS);
            if (!finished)
            {
                process.destroyForcibly();
                return new Result(Status.UNAVAILABLE, null, null,
                        "opencode service status 超时，未自动启动服务");
            }
            byte[] output = process.getInputStream().readNBytes(2048);
            String text = new String(output, StandardCharsets.UTF_8).strip();
            return parseOutput(text, process.exitValue());
        }
        catch (IOException exception)
        {
            return new Result(Status.NOT_INSTALLED, null, null,
                    "无法执行 opencode：" + exception.getClass().getSimpleName());
        }
        catch (InterruptedException exception)
        {
            Thread.currentThread().interrupt();
            return new Result(Status.UNAVAILABLE, null, null, "发现被中断");
        }
    }

    /**
     * Parses the documented single-line status output.
     *
     * @param text output text
     * @param exitCode process exit code
     * @return result
     */
    public static Result parseOutput(String text, int exitCode)
    {
        String firstLine = text == null ? "" : text.lines().findFirst().orElse("").strip();
        if (exitCode != 0)
        {
            return new Result(Status.UNAVAILABLE, null, safe(firstLine),
                    "opencode service status 退出码 " + exitCode);
        }
        if (firstLine.equalsIgnoreCase("stopped"))
        {
            return new Result(Status.STOPPED, null, "stopped", "服务未运行；不会隐式启动");
        }
        try
        {
            OpenCodeEndpoint endpoint = OpenCodeEndpoint.parse(firstLine);
            return new Result(Status.RUNNING, endpoint, endpoint.displayText(), null);
        }
        catch (IllegalArgumentException exception)
        {
            return new Result(Status.UNAVAILABLE, null, safe(firstLine),
                    "无法解析状态输出：" + exception.getMessage());
        }
    }

    private static String findOnPath()
    {
        String path = System.getenv("PATH");
        if (path == null)
        {
            return null;
        }
        String[] names = {"opencode.exe", "opencode.cmd", "opencode"};
        for (String directory : path.split(java.io.File.pathSeparator))
        {
            for (String name : names)
            {
                java.nio.file.Path candidate = java.nio.file.Path.of(directory, name);
                if (java.nio.file.Files.isRegularFile(candidate))
                {
                    return candidate.toString();
                }
            }
        }
        return null;
    }

    private static String safe(String value)
    {
        if (value == null)
        {
            return null;
        }
        return value.length() > 160 ? value.substring(0, 160) : value;
    }

    /**
     * Returns the explicit configured endpoint if it is a valid loopback endpoint.
     *
     * @param configured configured value
     * @return endpoint or empty
     */
    public static Optional<OpenCodeEndpoint> configured(String configured)
    {
        if (configured == null || configured.isBlank())
        {
            return Optional.empty();
        }
        try
        {
            return Optional.of(OpenCodeEndpoint.parse(configured));
        }
        catch (IllegalArgumentException exception)
        {
            return Optional.empty();
        }
    }
}
