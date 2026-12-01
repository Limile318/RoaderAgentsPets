package com.roaderagent.app;

import javafx.application.Application;
import javafx.stage.Stage;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Process entry point. A separate JavaFX application class avoids the classpath-launcher
 * restriction when the app is started as a fat jar.
 */
public final class AppMain
{
    private AppMain()
    {
    }

    /**
     * Starts the desktop application.
     *
     * @param args command line arguments
     */
    public static void main(String[] args)
    {
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) ->
                System.err.println("roaderagent-uncaught: " + throwable.getClass().getSimpleName()
                        + ": " + throwable.getMessage()));
        Application.launch(RoaderFxApp.class, args);
    }

    /**
     * Raised when another instance already owns the current-user instance lock.
     */
    static final class InstanceLockedException extends Exception
    {
        InstanceLockedException(Path lockFile)
        {
            super("already running: " + lockFile);
        }
    }

    /**
     * JavaFX application with single-instance locking and resource lifecycle.
     */
    public static final class RoaderFxApp extends Application
    {
        private AppController controller;
        private FileChannel lockChannel;
        private FileLock instanceLock;
        private AppPaths acquiredPaths;

        @Override
        public void start(Stage primaryStage)
        {
            Options options = Options.parse(getParameters().getRaw());
            AppIcons.apply(primaryStage);
            try
            {
                AppPaths paths = AppPaths.resolve(options.dataDirectory);
                paths.ensureDirectories();
                acquiredPaths = paths;
                acquireLock(paths);
                controller = new AppController(paths, options.hookJar, options.rendererJar,
                        options.noRenderer, options.smokeTest);
                controller.setSilentStartup(options.startup);
                if (options.acceptanceView)
                {
                    controller.enableAcceptanceView();
                }
                controller.initialize();
                // A login launch never opens the panel, even when the shortcut was edited to
                // carry --panel. The tray is the only entry point.
                if (options.showPanel && !options.startup)
                {
                    controller.showPanel();
                }
            }
            catch (InstanceLockedException locked)
            {
                // Manual and login starts may overlap. Only one application runs; the loser
                // exits silently with no window, dialog or console output.
                shutdown();
                javafx.application.Platform.exit();
                System.exit(0);
            }
            catch (Exception exception)
            {
                writeStartupDiagnostic(options, exception);
                shutdown();
                if (options.startup)
                {
                    // Login startup must stay silent; the reason is written as a local
                    // diagnostic and the lock is released for a later manual attempt.
                    exception.printStackTrace(System.err);
                    javafx.application.Platform.exit();
                    System.exit(0);
                }
                exception.printStackTrace(System.err);
                javafx.scene.control.Alert alert = new javafx.scene.control.Alert(
                        javafx.scene.control.Alert.AlertType.ERROR);
                alert.setTitle("RoaderAgent 启动失败");
                alert.setHeaderText("无法启动桌面主进程");
                alert.setContentText(exception.getClass().getSimpleName() + "："
                        + (exception.getMessage() == null ? "" : exception.getMessage()));
                alert.showAndWait();
                javafx.application.Platform.exit();
                System.exit(1);
            }
        }

        private void writeStartupDiagnostic(Options options, Exception exception)
        {
            try
            {
                AppPaths paths = acquiredPaths != null
                        ? acquiredPaths
                        : AppPaths.resolve(options.dataDirectory);
                Files.createDirectories(paths.dataDirectory());
                String line = java.time.Instant.now() + " startup-failed "
                        + exception.getClass().getSimpleName() + ": "
                        + (exception.getMessage() == null ? "" : exception.getMessage())
                        + System.lineSeparator();
                Path target = paths.dataDirectory().resolve("startup-errors.log");
                Files.writeString(target, line, StandardOpenOption.CREATE,
                        StandardOpenOption.APPEND);
            }
            catch (Exception ignored)
            {
                // Diagnostics are best effort; startup must still exit without a dialog.
            }
        }

        private void acquireLock(AppPaths paths) throws InstanceLockedException, IOException
        {
            lockChannel = FileChannel.open(paths.instanceLockFile(),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            instanceLock = lockChannel.tryLock();
            if (instanceLock == null)
            {
                throw new InstanceLockedException(paths.instanceLockFile());
            }
        }

        private void shutdown()
        {
            if (controller != null)
            {
                controller.shutdown();
                controller = null;
            }
            try
            {
                if (instanceLock != null)
                {
                    instanceLock.release();
                    instanceLock = null;
                }
                if (lockChannel != null)
                {
                    lockChannel.close();
                    lockChannel = null;
                }
            }
            catch (Exception ignored)
            {
                // Best effort.
            }
        }

        @Override
        public void stop()
        {
            shutdown();
        }
    }

    /**
     * Parsed command line options.
     */
    private record Options(
            String dataDirectory,
            String hookJar,
            String rendererJar,
            boolean noRenderer,
            boolean smokeTest,
            boolean showPanel,
            boolean startup,
            boolean acceptanceView)
    {
        static Options parse(java.util.List<String> args)
        {
            String dataDirectory = null;
            String hookJar = null;
            String rendererJar = null;
            boolean noRenderer = false;
            boolean smokeTest = false;
            boolean showPanel = false;
            boolean startup = false;
            boolean acceptanceView = false;
            for (int index = 0; index < args.size(); index++)
            {
                switch (args.get(index))
                {
                    case "--data-dir" -> dataDirectory = next(args, ++index, "--data-dir");
                    case "--hook-bridge-jar" -> hookJar = next(args, ++index, "--hook-bridge-jar");
                    case "--renderer-jar" -> rendererJar = next(args, ++index, "--renderer-jar");
                    case "--no-renderer" -> noRenderer = true;
                    case "--smoke-test" -> smokeTest = true;
                    case "--panel" -> showPanel = true;
                    case "--startup" -> startup = true;
                    case "--acceptance-view" -> acceptanceView = true;
                    default ->
                    {
                        // Unknown options are ignored for forward compatibility.
                    }
                }
            }
            return new Options(dataDirectory, hookJar, rendererJar, noRenderer, smokeTest,
                    showPanel, startup, acceptanceView);
        }

        private static String next(java.util.List<String> args, int index, String option)
        {
            if (index >= args.size())
            {
                throw new IllegalArgumentException("missing value for " + option);
            }
            return args.get(index);
        }
    }
}
