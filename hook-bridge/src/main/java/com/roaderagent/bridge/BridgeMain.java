package com.roaderagent.bridge;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Entry point for the read-only hook bridge. It never returns approval JSON and never blocks
 * longer than the bounded pipe send timeout.
 */
public final class BridgeMain
{
    private BridgeMain()
    {
    }

    /**
     * Starts the bridge.
     *
     * @param args command line arguments
     */
    public static void main(String[] args)
    {
        BridgeDebugLog.write("start args=" + args.length
                + " javaTmp=" + System.getProperty("java.io.tmpdir")
                + " jnaTmp=" + System.getProperty("jna.tmpdir"));
        try
        {
            BridgeOptions options = BridgeOptions.parse(args);
            ensureJnaTemporaryDirectory(options.registrationRoot());
            BridgeDebugLog.write("temp javaTmp=" + System.getProperty("java.io.tmpdir")
                    + " jnaTmp=" + System.getProperty("jna.tmpdir"));
            BridgeRunner runner = new BridgeRunner(options,
                    new PipeEventSender(options.pipeName()),
                    System.out, System.err);
            runner.run(BridgeRunner.readStdin());
            BridgeDebugLog.write("done");
        }
        catch (Throwable throwable)
        {
            // A hook must never block or fail the native agent. Delivery failures are silent
            // by design; the main process treats missing events as stale, not as approval.
            BridgeDebugLog.write("error " + throwable.getClass().getName()
                    + " " + throwable.getMessage());
            System.err.println("roaderagent-bridge: " + throwable.getClass().getSimpleName());
        }
        finally
        {
            System.out.flush();
            System.err.flush();
        }
        // Exit zero even if mapping, registration or local delivery failed. The bridge is
        // observational only and must not change the agent's control flow.
        BridgeDebugLog.write("exit");
        System.exit(0);
    }

    private static void ensureJnaTemporaryDirectory(String registrationRoot)
    {
        // Codex clears the child environment and may pass an unusable TEMP. JNA extracts
        // jnidispatch.dll into java.io.tmpdir, so point both JNA and Java at a stable directory
        // owned by RoaderAgent before the first JNA class is touched.
        String candidate = null;
        if (registrationRoot != null && !registrationRoot.isBlank())
        {
            Path parent = Path.of(registrationRoot).toAbsolutePath().normalize().getParent();
            if (parent != null)
            {
                candidate = parent.resolve("jna").toString();
            }
        }
        if (candidate == null)
        {
            candidate = System.getProperty("jna.tmpdir");
        }
        if (candidate == null || candidate.isBlank())
        {
            candidate = System.getProperty("java.io.tmpdir");
        }
        if (candidate == null || candidate.isBlank())
        {
            return;
        }
        try
        {
            Files.createDirectories(Path.of(candidate));
            System.setProperty("java.io.tmpdir", candidate);
            System.setProperty("jna.tmpdir", candidate);
        }
        catch (Exception ignored)
        {
            // JNA will report its own failure; the outer catch keeps the hook non-failing.
        }
    }

    /**
     * Returns the default bridge marker.
     *
     * @return marker text
     */
    public static String marker()
    {
        return new String("roaderagent-hook-bridge".getBytes(StandardCharsets.UTF_8),
                StandardCharsets.UTF_8);
    }
}
