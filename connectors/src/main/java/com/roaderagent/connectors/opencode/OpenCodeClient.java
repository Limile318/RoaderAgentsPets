package com.roaderagent.connectors.opencode;

import com.fasterxml.jackson.databind.JsonNode;
import com.roaderagent.core.util.Json;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Read-only client for the OpenCode 2.4 local service. It uses the official Basic scheme
 * (username {@code opencode}, user-granted password), follows no redirects, accepts only
 * loopback endpoints and bounds every response.
 */
public final class OpenCodeClient
{
    public static final String USERNAME = "opencode";
    public static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;
    public static final int MAX_EVENT_LINE_BYTES = 128 * 1024;

    private final OpenCodeEndpoint endpoint;
    private final String password;
    private final Duration requestTimeout;
    private final HttpClient http;

    public OpenCodeClient(OpenCodeEndpoint endpoint, String password)
    {
        this(endpoint, password, Duration.ofSeconds(5));
    }

    public OpenCodeClient(OpenCodeEndpoint endpoint, String password, Duration requestTimeout)
    {
        this.endpoint = endpoint;
        this.password = password == null ? "" : password;
        this.requestTimeout = requestTimeout;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    public OpenCodeEndpoint endpoint()
    {
        return endpoint;
    }

    /**
     * Verifies the handshake and returns server information.
     *
     * @return info JSON
     * @throws OpenCodeException on auth, transport or protocol failure
     */
    public JsonNode info() throws OpenCodeException
    {
        return get("/api/info");
    }

    /**
     * Lists active sessions.
     *
     * @return data object keyed by session id
     * @throws OpenCodeException on failure
     */
    public JsonNode active() throws OpenCodeException
    {
        return get("/api/session/active").path("data");
    }

    /**
     * Lists recent sessions.
     *
     * @param limit size bound
     * @return data array
     * @throws OpenCodeException on failure
     */
    public JsonNode sessions(int limit) throws OpenCodeException
    {
        int bounded = Math.max(1, Math.min(limit, 200));
        return get("/api/session?limit=" + bounded).path("data");
    }

    /**
     * Lists pending permission requests for one session.
     *
     * @param sessionId native session id
     * @return data array
     * @throws OpenCodeException on failure
     */
    public JsonNode permissions(String sessionId) throws OpenCodeException
    {
        return get("/api/session/" + encode(sessionId) + "/permission").path("data");
    }

    /**
     * Lists pending forms for one session.
     *
     * @param sessionId native session id
     * @return data array
     * @throws OpenCodeException on failure
     */
    public JsonNode forms(String sessionId) throws OpenCodeException
    {
        return get("/api/session/" + encode(sessionId) + "/form").path("data");
    }

    /**
     * Subscribes to the server event stream. The call blocks until the stream ends, the stop
     * predicate becomes true or an error occurs.
     *
     * @param handler event JSON handler
     * @param stop stop predicate
     * @throws OpenCodeException on auth, transport or protocol failure
     */
    public void subscribe(Consumer<JsonNode> handler, BooleanSupplier stop) throws OpenCodeException
    {
        subscribe(handler, stop, ignored ->
        {
        });
    }

    /**
     * Subscribes to the server event stream and exposes the opened stream so a generation
     * change can close it and unblock the reader.
     *
     * @param handler event JSON handler
     * @param stop stop predicate
     * @param opened receives the open stream as soon as headers are accepted
     * @throws OpenCodeException on auth, transport or protocol failure
     */
    public void subscribe(
            Consumer<JsonNode> handler,
            BooleanSupplier stop,
            Consumer<InputStream> opened) throws OpenCodeException
    {
        HttpRequest request = request("/api/event")
                .header("Accept", "text/event-stream")
                .GET()
                .build();
        HttpResponse<InputStream> response;
        try
        {
            response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        }
        catch (IOException exception)
        {
            throw new OpenCodeException(OpenCodeException.Category.UNAVAILABLE,
                    "OpenCode 事件流连接失败", exception);
        }
        catch (InterruptedException exception)
        {
            Thread.currentThread().interrupt();
            throw new OpenCodeException(OpenCodeException.Category.CANCELLED, "事件流被中断");
        }
        if (response.statusCode() == 401 || response.statusCode() == 403)
        {
            closeQuietly(response.body());
            throw new OpenCodeException(OpenCodeException.Category.AUTH, "OpenCode 认证失败");
        }
        if (response.statusCode() != 200)
        {
            closeQuietly(response.body());
            throw new OpenCodeException(OpenCodeException.Category.UNAVAILABLE,
                    "OpenCode 事件流状态 " + response.statusCode());
        }
        try (InputStream input = response.body();
             BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8)))
        {
            opened.accept(input);
            StringBuilder data = new StringBuilder();
            String line;
            while (!stop.getAsBoolean() && (line = reader.readLine()) != null)
            {
                if (line.isEmpty())
                {
                    dispatch(data, handler);
                    data.setLength(0);
                    continue;
                }
                if (line.startsWith("data:"))
                {
                    String payload = line.substring(5).stripLeading();
                    if (data.length() + payload.length() > MAX_EVENT_LINE_BYTES)
                    {
                        throw new OpenCodeException(OpenCodeException.Category.PROTOCOL,
                                "事件超过大小上限");
                    }
                    data.append(payload);
                }
            }
        }
        catch (IOException exception)
        {
            if (!stop.getAsBoolean())
            {
                throw new OpenCodeException(OpenCodeException.Category.UNAVAILABLE,
                        "OpenCode 事件流断开", exception);
            }
        }
    }

    private void dispatch(StringBuilder data, Consumer<JsonNode> handler) throws OpenCodeException
    {
        if (data.length() == 0)
        {
            return;
        }
        try
        {
            JsonNode node = Json.mapper().readTree(data.toString());
            if (node != null && node.isObject())
            {
                handler.accept(node);
            }
        }
        catch (Exception exception)
        {
            throw new OpenCodeException(OpenCodeException.Category.PROTOCOL,
                    "OpenCode 事件不是有效 JSON");
        }
    }

    private JsonNode get(String path) throws OpenCodeException
    {
        HttpRequest request = request(path).GET().build();
        HttpResponse<byte[]> response;
        try
        {
            response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        }
        catch (IOException exception)
        {
            throw new OpenCodeException(OpenCodeException.Category.UNAVAILABLE,
                    "OpenCode 请求失败：" + path, exception);
        }
        catch (InterruptedException exception)
        {
            Thread.currentThread().interrupt();
            throw new OpenCodeException(OpenCodeException.Category.CANCELLED, "请求被中断");
        }
        int status = response.statusCode();
        if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308)
        {
            throw new OpenCodeException(OpenCodeException.Category.SCOPE,
                    "OpenCode 返回重定向；已拒绝跟随");
        }
        if (status == 401 || status == 403)
        {
            throw new OpenCodeException(OpenCodeException.Category.AUTH, "OpenCode 认证失败");
        }
        if (status == 404)
        {
            throw new OpenCodeException(OpenCodeException.Category.PROTOCOL,
                    "OpenCode 接口不存在：" + path);
        }
        if (status != 200)
        {
            throw new OpenCodeException(OpenCodeException.Category.UNAVAILABLE,
                    "OpenCode 请求状态 " + status + "：" + path);
        }
        byte[] body = response.body();
        if (body == null || body.length > MAX_RESPONSE_BYTES)
        {
            throw new OpenCodeException(OpenCodeException.Category.PROTOCOL,
                    "OpenCode 响应超过大小上限：" + path);
        }
        try
        {
            JsonNode node = Json.mapper().readTree(body);
            if (node == null)
            {
                throw new OpenCodeException(OpenCodeException.Category.PROTOCOL,
                        "OpenCode 响应为空：" + path);
            }
            return node;
        }
        catch (OpenCodeException exception)
        {
            throw exception;
        }
        catch (Exception exception)
        {
            throw new OpenCodeException(OpenCodeException.Category.PROTOCOL,
                    "OpenCode 响应不是有效 JSON：" + path);
        }
    }

    private HttpRequest.Builder request(String path)
    {
        String token = Base64.getEncoder().encodeToString(
                (USERNAME + ":" + password).getBytes(StandardCharsets.UTF_8));
        return HttpRequest.newBuilder(endpoint.resolve(path))
                .timeout(requestTimeout)
                .header("Authorization", "Basic " + token)
                .header("Accept", "application/json");
    }

    private String encode(String value)
    {
        return java.net.URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8)
                .replace("+", "%20");
    }

    private void closeQuietly(InputStream input)
    {
        try
        {
            input.close();
        }
        catch (IOException ignored)
        {
            // Best effort.
        }
    }

    /**
     * Returns a diagnostic endpoint label.
     *
     * @return label
     */
    public String displayText()
    {
        return endpoint.displayText();
    }

    /**
     * Indicates whether a URI is the same loopback endpoint.
     *
     * @param uri uri
     * @return true when the authority matches
     */
    public boolean matches(URI uri)
    {
        return uri != null && endpoint.baseUri().getAuthority().equalsIgnoreCase(uri.getAuthority());
    }
}
