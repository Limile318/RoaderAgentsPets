package com.roaderagent.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.roaderagent.core.render.RendererVisualState;
import com.roaderagent.core.util.Json;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/**
 * Loopback control endpoint for the renderer process. The renderer authenticates with a
 * per-launch token, receives visual state and returns only click, drag and health messages.
 */
public final class RendererServer implements AutoCloseable
{
    private final String token;
    private final Consumer<String> diagnostics;
    private ServerSocket serverSocket;
    private Thread acceptThread;
    private volatile Socket socket;
    private volatile PrintWriter writer;
    private volatile boolean running = true;
    private volatile long lastHeartbeatMillis;
    private volatile Runnable onClosed = () ->
    {
    };
    private volatile Consumer<String> onEvent = ignored ->
    {
    };

    public RendererServer(String token, Consumer<String> diagnostics)
    {
        this.token = token;
        this.diagnostics = diagnostics;
    }

    /**
     * Starts listening on a random loopback port.
     *
     * @throws java.io.IOException when the socket cannot be opened
     */
    public void start() throws java.io.IOException
    {
        serverSocket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        acceptThread = new Thread(this::acceptLoop, "renderer-server");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public int port()
    {
        return serverSocket == null ? 0 : serverSocket.getLocalPort();
    }

    private void acceptLoop()
    {
        while (running)
        {
            try
            {
                Socket accepted = serverSocket.accept();
                accepted.setSoTimeout(5000);
                BufferedReader reader = new BufferedReader(new InputStreamReader(
                        accepted.getInputStream(), StandardCharsets.UTF_8));
                String hello = reader.readLine();
                if (hello == null)
                {
                    accepted.close();
                    continue;
                }
                JsonNode node;
                try
                {
                    node = Json.mapper().readTree(hello);
                }
                catch (Exception exception)
                {
                    accepted.close();
                    continue;
                }
                if (!"hello".equals(node.path("type").asText())
                        || !token.equals(node.path("token").asText()))
                {
                    diagnostics.accept("渲染进程握手被拒绝");
                    accepted.close();
                    continue;
                }
                accepted.setSoTimeout(0);
                closeSocket();
                socket = accepted;
                writer = new PrintWriter(accepted.getOutputStream(), true, StandardCharsets.UTF_8);
                lastHeartbeatMillis = System.currentTimeMillis();
                startReader(accepted, reader);
            }
            catch (Exception exception)
            {
                if (running)
                {
                    sleepQuietly(100);
                }
            }
        }
    }

    private void startReader(Socket accepted, BufferedReader reader)
    {
        Thread thread = new Thread(() ->
        {
            try
            {
                String line;
                while ((line = reader.readLine()) != null)
                {
                    JsonNode node = Json.mapper().readTree(line);
                    String type = node.path("type").asText("");
                    switch (type)
                    {
                        case "health" -> lastHeartbeatMillis = System.currentTimeMillis();
                        case "click" -> onEvent.accept("click");
                        case "escape" -> onEvent.accept("escape");
                        case "settings" -> onEvent.accept("settings");
                        case "elevated" -> onEvent.accept("elevated:"
                                + node.path("generation").asLong(0));
                        case "drag" -> onEvent.accept("drag:" + node.path("x").asDouble()
                                + ":" + node.path("y").asDouble());
                        case "move" -> onEvent.accept("move:" + node.path("x").asDouble()
                                + ":" + node.path("y").asDouble());
                        case "bounds" -> onEvent.accept("bounds:"
                                + node.path("x").asDouble() + ":"
                                + node.path("y").asDouble() + ":"
                                + node.path("width").asDouble() + ":"
                                + node.path("height").asDouble() + ":"
                                + node.path("windowWidth").asDouble(node.path("width").asDouble())
                                + ":"
                                + node.path("windowHeight").asDouble(node.path("height").asDouble())
                                + ":"
                                + node.path("scale").asDouble() + ":"
                                + node.path("sizeDip").asInt(48));
                        case "error" -> onEvent.accept("error:" + node.path("message").asText(""));
                        case "diagnostic" -> onEvent.accept("diagnostic:"
                                + node.path("message").asText(""));
                        default ->
                        {
                        }
                    }
                }
            }
            catch (Exception ignored)
            {
                // Closed by either side.
            }
            finally
            {
                if (socket == accepted)
                {
                    socket = null;
                    writer = null;
                    onClosed.run();
                }
            }
        }, "renderer-reader");
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * Sends visual state to the renderer.
     *
     * @param state visual state
     * @return true when sent
     */
    public boolean sendState(RendererVisualState state)
    {
        PrintWriter current = writer;
        if (current == null)
        {
            return false;
        }
        ObjectNode message = Json.mapper().createObjectNode();
        message.put("type", "state");
        message.set("state", Json.mapper().valueToTree(state));
        synchronized (current)
        {
            current.println(message);
            return !current.checkError();
        }
    }

    /**
     * Changes the discrete DIP canvas size without restarting the renderer.
     *
     * @param sizeDip 40, 48 or 56
     * @return true when sent
     */
    public boolean sendSize(int sizeDip)
    {
        PrintWriter current = writer;
        if (current == null)
        {
            return false;
        }
        ObjectNode message = Json.mapper().createObjectNode();
        message.put("type", "size");
        message.put("sizeDip", sizeDip);
        synchronized (current)
        {
            current.println(message);
            return !current.checkError();
        }
    }

    /**
     * Shows or hides the pet window.
     *
     * @param visible visibility
     * @return true when sent
     */
    public boolean sendVisibility(boolean visible)
    {
        PrintWriter current = writer;
        if (current == null)
        {
            return false;
        }
        ObjectNode message = Json.mapper().createObjectNode();
        message.put("type", "visibility");
        message.put("visible", visible);
        synchronized (current)
        {
            current.println(message);
            return !current.checkError();
        }
    }

    /**
     * Requests a non-activating raise of the pet window after an explicit user action.
     *
     * @return true when sent
     */
    public boolean sendReveal()
    {
        PrintWriter current = writer;
        if (current == null)
        {
            return false;
        }
        ObjectNode message = Json.mapper().createObjectNode();
        message.put("type", "reveal");
        synchronized (current)
        {
            current.println(message);
            return !current.checkError();
        }
    }

    /**
     * Requests a non-activating temporary elevation for one visual generation. The renderer
     * applies the native flag and acknowledges with the same generation.
     *
     * @param generation visual generation
     * @param eventKey trusted event key, not sent as raw session data
     * @param deadlineMillis shared deadline
     * @return true when sent
     */
    public boolean sendElevation(long generation, String eventKey, long deadlineMillis)
    {
        PrintWriter current = writer;
        if (current == null)
        {
            return false;
        }
        ObjectNode message = Json.mapper().createObjectNode();
        message.put("type", "elevate");
        message.put("generation", generation);
        message.put("deadline", deadlineMillis);
        synchronized (current)
        {
            current.println(message);
            return !current.checkError();
        }
    }

    /**
     * Returns whether a renderer is connected.
     *
     * @return true when connected
     */
    public boolean isConnected()
    {
        return writer != null;
    }

    /**
     * Returns the last heartbeat age in milliseconds.
     *
     * @return age
     */
    public long heartbeatAgeMillis()
    {
        return System.currentTimeMillis() - lastHeartbeatMillis;
    }

    public void setOnEvent(Consumer<String> handler)
    {
        this.onEvent = handler;
    }

    public void setOnClosed(Runnable handler)
    {
        this.onClosed = handler;
    }

    /**
     * Waits until a renderer connects.
     *
     * @param timeoutMillis timeout
     * @return true when connected
     */
    public boolean awaitConnected(long timeoutMillis)
    {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (System.currentTimeMillis() < deadline)
        {
            if (isConnected())
            {
                return true;
            }
            sleepQuietly(50);
        }
        return isConnected();
    }

    private void closeSocket()
    {
        Socket current = socket;
        socket = null;
        writer = null;
        if (current != null)
        {
            try
            {
                current.close();
            }
            catch (Exception ignored)
            {
                // Best effort.
            }
        }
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
            running = false;
        }
    }

    @Override
    public void close()
    {
        running = false;
        closeSocket();
        if (serverSocket != null)
        {
            try
            {
                serverSocket.close();
            }
            catch (Exception ignored)
            {
                // Best effort.
            }
        }
    }
}
