package com.roaderagent.app;

import com.roaderagent.core.render.RendererVisualState;
import com.roaderagent.core.util.Ids;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Supervises the separate JavaFX renderer process. If the jar is missing, startup fails, the
 * process exits or heartbeats stop, the app reports ICON_ONLY and keeps the tray and panel
 * available.
 */
public final class RendererSupervisor implements AutoCloseable
{
    /**
     * Renderer availability.
     */
    public enum State
    {
        STARTING,
        RUNNING,
        RESTARTING,
        UNAVAILABLE
    }

    /**
     * Supervisor callbacks.
     */
    public interface Listener
    {
        void onState(State state, String detail);

        void onClick();

        void onMove(double x, double y);

        void onDrag(double x, double y);

        void onEscape();

        void onSettings();

        void onBounds(double x, double y, double width, double height, double windowWidth,
                double windowHeight, double scale, int sizeDip);

        /**
         * Confirms that the renderer applied a temporary elevation for one visual generation.
         *
         * @param generation visual generation
         */
        default void onElevationAck(long generation)
        {
        }
    }

    private static final int MAX_ATTEMPTS = 3;

    private final Path javaExecutable;
    private final Path rendererJar;
    private final double x;
    private final double y;
    private final int sizeDip;
    private final Listener listener;
    private final Consumer<String> diagnostics;
    private RendererServer server;
    private Process process;
    private volatile boolean stopped;
    private volatile State state = State.UNAVAILABLE;
    private volatile String detail = "未启动";
    private int attempt;
    private volatile boolean attemptRunning;
    private volatile int runtimeSizeDip;

    public RendererSupervisor(
            Path javaExecutable,
            Path rendererJar,
            double x,
            double y,
            int sizeDip,
            Listener listener,
            Consumer<String> diagnostics)
    {
        this.javaExecutable = javaExecutable;
        this.rendererJar = rendererJar;
        this.x = x;
        this.y = y;
        this.sizeDip = sizeDip;
        this.runtimeSizeDip = sizeDip;
        this.listener = listener;
        this.diagnostics = diagnostics;
    }

    /**
     * Starts the renderer. Missing or broken artifacts degrade to UNAVAILABLE.
     */
    public synchronized void start()
    {
        if (stopped)
        {
            return;
        }
        if (rendererJar == null || !Files.isRegularFile(rendererJar))
        {
            fail("渲染器 jar 不存在：" + rendererJar);
            return;
        }
        try
        {
            String token = Ids.token();
            server = new RendererServer(token, diagnostics);
            server.start();
            server.setOnEvent(this::handleEvent);
            server.setOnClosed(() ->
            {
                if (!stopped)
                {
                    restart("渲染进程连接关闭");
                }
            });
            attempt = 0;
            setState(State.STARTING, "准备启动渲染进程");
            beginAttempt(token);
        }
        catch (Exception exception)
        {
            fail("渲染通道启动失败：" + exception.getClass().getSimpleName());
        }
    }

    private synchronized void beginAttempt(String token)
    {
        if (stopped || attemptRunning)
        {
            return;
        }
        attemptRunning = true;
        Thread thread = new Thread(() ->
        {
            try
            {
                launchAttempt(token);
            }
            finally
            {
                attemptRunning = false;
            }
        }, "renderer-launch");
        thread.setDaemon(true);
        thread.start();
    }

    private synchronized void launchAttempt(String token)
    {
        if (stopped || server == null)
        {
            return;
        }
        attempt++;
        setState(attempt == 1 ? State.STARTING : State.RESTARTING, "第 " + attempt + " 次启动");
        try
        {
            ProcessBuilder builder = new ProcessBuilder(
                    javaExecutable.toString(),
                    "-jar",
                    rendererJar.toString(),
                    "--port",
                    Integer.toString(server.port()),
                    "--token",
                    token,
                    "--x",
                    Double.toString(x),
                    "--y",
                    Double.toString(y),
                    "--size",
                    Integer.toString(runtimeSizeDip));
            if (Boolean.getBoolean("roaderagent.renderer.diagnostics")
                    || "1".equals(System.getenv("ROADERAGENT_RENDERER_DIAGNOSTICS")))
            {
                builder.command().add("--diagnostics");
            }
            builder.redirectErrorStream(true);
            process = builder.start();
            Thread output = new Thread(() ->
            {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                        process.getInputStream(), StandardCharsets.UTF_8)))
                {
                    String line;
                    while ((line = reader.readLine()) != null)
                    {
                        diagnostics.accept("renderer: " + line);
                    }
                }
                catch (Exception ignored)
                {
                    // Process ended.
                }
            }, "renderer-output");
            output.setDaemon(true);
            output.start();
            long deadline = System.currentTimeMillis() + 6000;
            while (!server.isConnected() && process.isAlive()
                    && System.currentTimeMillis() < deadline)
            {
                sleepQuietly(50);
            }
            boolean connected = server.isConnected();
            if (!connected)
            {
                diagnostics.accept("renderer did not connect; alive=" + process.isAlive());
                destroyProcess();
                if (attempt < MAX_ATTEMPTS && !stopped)
                {
                    sleepQuietly(700L * attempt);
                    launchAttempt(token);
                }
                else
                {
                    fail("渲染进程未能建立连接");
                }
                return;
            }
            setState(State.RUNNING, "渲染进程已连接");
            Thread watcher = new Thread(() ->
            {
                try
                {
                    int exit = process.waitFor();
                    if (!stopped)
                    {
                        restart("渲染进程退出，代码 " + exit);
                    }
                }
                catch (InterruptedException exception)
                {
                    Thread.currentThread().interrupt();
                }
            }, "renderer-watch");
            watcher.setDaemon(true);
            watcher.start();
            Thread heartbeat = new Thread(() ->
            {
                while (!stopped && state == State.RUNNING)
                {
                    sleepQuietly(2000);
                    if (server != null && server.isConnected() && server.heartbeatAgeMillis() > 8000)
                    {
                        restart("渲染心跳超时");
                        return;
                    }
                }
            }, "renderer-heartbeat");
            heartbeat.setDaemon(true);
            heartbeat.start();
        }
        catch (Exception exception)
        {
            destroyProcess();
            if (attempt < MAX_ATTEMPTS && !stopped)
            {
                sleepQuietly(500L * attempt);
                launchAttempt(token);
            }
            else
            {
                fail("渲染进程启动失败：" + exception.getClass().getSimpleName());
            }
        }
    }

    private synchronized void restart(String reason)
    {
        if (stopped || state == State.UNAVAILABLE)
        {
            return;
        }
        destroyProcess();
        if (attempt < MAX_ATTEMPTS)
        {
            setState(State.RESTARTING, reason);
            String token = Ids.token();
            // A new token is used for the restarted connection.
            try
            {
                if (server != null)
                {
                    server.setOnClosed(() ->
                    {
                    });
                    server.close();
                }
                server = new RendererServer(token, diagnostics);
                server.start();
                server.setOnEvent(this::handleEvent);
                server.setOnClosed(() ->
                {
                    if (!stopped)
                    {
                        restart("渲染进程连接关闭");
                    }
                });
            }
            catch (Exception exception)
            {
                fail("渲染重启失败");
                return;
            }
            sleepQuietly(500);
            beginAttempt(token);
        }
        else
        {
            fail(reason);
        }
    }

    void handleEvent(String event)
    {
        if (event.equals("click"))
        {
            listener.onClick();
        }
        else if (event.equals("escape"))
        {
            listener.onEscape();
        }
        else if (event.equals("settings"))
        {
            listener.onSettings();
        }
        else if (event.startsWith("move:"))
        {
            String[] parts = event.split(":");
            if (parts.length == 3)
            {
                try
                {
                    listener.onMove(Double.parseDouble(parts[1]), Double.parseDouble(parts[2]));
                }
                catch (NumberFormatException ignored)
                {
                    // Ignore malformed renderer input.
                }
            }
        }
        else if (event.startsWith("drag:"))
        {
            String[] parts = event.split(":");
            if (parts.length == 3)
            {
                try
                {
                    listener.onDrag(Double.parseDouble(parts[1]), Double.parseDouble(parts[2]));
                }
                catch (NumberFormatException ignored)
                {
                    // Ignore malformed renderer input.
                }
            }
        }
        else if (event.startsWith("elevated:"))
        {
            try
            {
                listener.onElevationAck(Long.parseLong(event.substring("elevated:".length())));
            }
            catch (NumberFormatException ignored)
            {
                // Ignore malformed renderer input.
            }
        }
        else if (event.startsWith("bounds:"))
        {            String[] parts = event.split(":");
            if (parts.length == 9)
            {
                try
                {
                    listener.onBounds(Double.parseDouble(parts[1]), Double.parseDouble(parts[2]),
                            Double.parseDouble(parts[3]), Double.parseDouble(parts[4]),
                            Double.parseDouble(parts[5]), Double.parseDouble(parts[6]),
                            Double.parseDouble(parts[7]), Integer.parseInt(parts[8]));
                }
                catch (NumberFormatException ignored)
                {
                    // Ignore malformed renderer input.
                }
            }
        }
        else if (event.startsWith("error:"))
        {
            diagnostics.accept("renderer error: " + event.substring("error:".length()));
        }
        else if (event.startsWith("diagnostic:"))
        {
            diagnostics.accept("renderer diagnostic: " + event.substring("diagnostic:".length()));
        }
    }

    private void fail(String reason)
    {
        stopped = true;
        setState(State.UNAVAILABLE, reason);
        destroyProcess();
        if (server != null)
        {
            server.setOnClosed(() ->
            {
            });
            server.close();
        }
    }

    private void destroyProcess()
    {
        Process current = process;
        process = null;
        if (current != null)
        {
            current.destroy();
            try
            {
                if (!current.waitFor(1200, TimeUnit.MILLISECONDS))
                {
                    current.destroyForcibly();
                }
            }
            catch (InterruptedException exception)
            {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void setState(State updated, String message)
    {
        state = updated;
        detail = message;
        listener.onState(updated, message);
    }

    /**
     * Sends visual state.
     *
     * @param visual visual state
     */
    public void send(RendererVisualState visual)
    {
        RendererServer current = server;
        if (current != null && state == State.RUNNING)
        {
            current.sendState(visual);
        }
    }

    /**
     * Changes the discrete avatar size and remembers it for renderer restarts.
     *
     * @param sizeDip 40, 48, 56 or 72
     */
    public void setSizeDip(int sizeDip)
    {
        int normalized = RendererVisualState.normalizeSize(sizeDip);
        runtimeSizeDip = normalized;
        RendererServer current = server;
        if (current != null && state == State.RUNNING)
        {
            current.sendSize(normalized);
        }
    }

    /**
     * Sends pet window visibility.
     *
     * @param visible visibility
     */
    public void setVisible(boolean visible)
    {
        RendererServer current = server;
        if (current != null && state == State.RUNNING)
        {
            current.sendVisibility(visible);
        }
    }

    /**
     * Raises the pet window without activating it. Used only after an explicit tray/summary
     * action, never for automatic reminders.
     */
    public void reveal()
    {
        RendererServer current = server;
        if (current != null && state == State.RUNNING)
        {
            current.sendReveal();
        }
    }

    /**
     * Requests one temporary elevation for a visual generation.
     *
     * @param generation visual generation
     * @param eventKey trusted event key
     * @param deadlineMillis shared deadline
     * @return true when sent to a running renderer
     */
    public boolean elevate(long generation, String eventKey, long deadlineMillis)
    {
        RendererServer current = server;
        if (current == null || state != State.RUNNING)
        {
            return false;
        }
        return current.sendElevation(generation, eventKey, deadlineMillis);
    }

    /**
     * Ensures a renderer is running. If the previous process failed or was closed, this starts
     * a fresh supervisor attempt instead of leaving the pet permanently unavailable.
     */
    public synchronized void ensureRunning()
    {
        if (state == State.RUNNING || state == State.STARTING || state == State.RESTARTING)
        {
            return;
        }
        destroyProcess();
        if (server != null)
        {
            server.setOnClosed(() ->
            {
            });
            server.close();
            server = null;
        }
        stopped = false;
        attempt = 0;
        attemptRunning = false;
        state = State.UNAVAILABLE;
        detail = "等待重新启动";
        try
        {
            String token = Ids.token();
            server = new RendererServer(token, diagnostics);
            server.start();
            server.setOnEvent(this::handleEvent);
            server.setOnClosed(() ->
            {
                if (!stopped)
                {
                    restart("渲染进程连接关闭");
                }
            });
            setState(State.STARTING, "重新启动渲染进程");
            beginAttempt(token);
        }
        catch (Exception exception)
        {
            fail("渲染通道重启失败：" + exception.getClass().getSimpleName());
        }
    }

    public State state()
    {
        return state;
    }

    public String detail()
    {
        return detail;
    }

    /**
     * Indicates whether the renderer is usable.
     *
     * @return true when running
     */
    public boolean isAvailable()
    {
        return state == State.RUNNING;
    }

    private void sleepQuietly(long millis)
    {
        try
        {
            Thread.sleep(millis);
        }
        catch (InterruptedException exception)
        {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public synchronized void close()
    {
        stopped = true;
        destroyProcess();
        if (server != null)
        {
            server.setOnClosed(() ->
            {
            });
            server.close();
            server = null;
        }
        state = State.UNAVAILABLE;
    }

    /**
     * Returns a java executable path, preferring javaw.
     *
     * @param windowless true to prefer javaw.exe
     * @return executable path
     */
    public static Path javaExecutable(boolean windowless)
    {
        Path bin = Path.of(System.getProperty("java.home"), "bin");
        Path preferred = bin.resolve(windowless ? "javaw.exe" : "java.exe");
        if (Files.isRegularFile(preferred))
        {
            return preferred;
        }
        Path fallback = bin.resolve(windowless ? "java.exe" : "javaw.exe");
        return Files.isRegularFile(fallback) ? fallback : Path.of("java");
    }
}
