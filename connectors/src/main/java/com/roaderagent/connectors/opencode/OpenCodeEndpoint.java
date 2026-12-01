package com.roaderagent.connectors.opencode;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/**
 * Validated loopback endpoint for the OpenCode local service. Redirects, remote hosts,
 * credentials in the URL and non-HTTP schemes are rejected before any request is sent.
 */
public final class OpenCodeEndpoint
{
    private final URI base;

    private OpenCodeEndpoint(URI base)
    {
        this.base = base;
    }

    /**
     * Parses and validates an endpoint.
     *
     * @param value endpoint text
     * @return endpoint
     * @throws IllegalArgumentException when the endpoint is not a supported loopback URL
     */
    public static OpenCodeEndpoint parse(String value)
    {
        if (value == null || value.isBlank())
        {
            throw new IllegalArgumentException("endpoint is empty");
        }
        URI uri;
        try
        {
            uri = new URI(value.strip());
        }
        catch (URISyntaxException exception)
        {
            throw new IllegalArgumentException("endpoint is not a valid URL");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https"))
        {
            throw new IllegalArgumentException("endpoint scheme must be http or https");
        }
        if (uri.getHost() == null || !isLoopback(uri.getHost()))
        {
            throw new IllegalArgumentException("endpoint must use a loopback host");
        }
        if (uri.getUserInfo() != null)
        {
            throw new IllegalArgumentException("endpoint must not embed credentials");
        }
        if (uri.getPath() != null && !uri.getPath().isEmpty() && !uri.getPath().equals("/"))
        {
            throw new IllegalArgumentException("endpoint must not contain a path");
        }
        if (uri.getQuery() != null || uri.getFragment() != null)
        {
            throw new IllegalArgumentException("endpoint must not contain query or fragment");
        }
        int port = uri.getPort();
        if (port == 0 || port < -1 || port > 65535)
        {
            throw new IllegalArgumentException("endpoint port is not usable");
        }
        String normalized = scheme + "://" + uri.getHost() + (port > 0 ? ":" + port : "");
        return new OpenCodeEndpoint(URI.create(normalized));
    }

    /**
     * Indicates whether a host is loopback.
     *
     * @param host host
     * @return true for localhost, 127.0.0.0/8 and ::1
     */
    public static boolean isLoopback(String host)
    {
        if (host == null)
        {
            return false;
        }
        String normalized = host.strip().toLowerCase(Locale.ROOT);
        if (normalized.equals("localhost") || normalized.equals("::1")
                || normalized.equals("[::1]") || normalized.equals("0:0:0:0:0:0:0:1"))
        {
            return true;
        }
        if (normalized.startsWith("127."))
        {
            String[] parts = normalized.split("\\.");
            if (parts.length != 4)
            {
                return false;
            }
            for (String part : parts)
            {
                try
                {
                    int value = Integer.parseInt(part);
                    if (value < 0 || value > 255)
                    {
                        return false;
                    }
                }
                catch (NumberFormatException exception)
                {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    /**
     * Resolves one API path under this endpoint.
     *
     * @param path path beginning with /
     * @return absolute URI
     */
    public URI resolve(String path)
    {
        if (path == null || !path.startsWith("/") || path.startsWith("//"))
        {
            throw new IllegalArgumentException("API path must begin with a single slash");
        }
        return base.resolve(path);
    }

    public URI baseUri()
    {
        return base;
    }

    /**
     * Returns the endpoint without credentials for diagnostics.
     *
     * @return text
     */
    public String displayText()
    {
        return base.toString();
    }
}
