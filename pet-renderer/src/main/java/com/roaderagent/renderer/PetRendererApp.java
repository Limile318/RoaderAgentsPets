package com.roaderagent.renderer;

import com.fasterxml.jackson.databind.JsonNode;
import com.roaderagent.core.render.AnimationSpec;
import com.roaderagent.core.render.PetActions;
import com.roaderagent.core.render.RendererPetState;
import com.roaderagent.core.render.RendererVisualState;
import com.roaderagent.core.util.Json;
import javafx.animation.Interpolator;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.animation.TranslateTransition;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Group;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.effect.DropShadow;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Ellipse;
import javafx.scene.shape.Polygon;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.util.Duration;

import java.io.BufferedReader;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Separate pet renderer process. It consumes only visual state, reports clicks, drags and the
 * current avatar rectangle, plays verified v2.8 atlas timing (including the bundled original
 * pixel avatar), and owns no agent, database or approval capability. A rendering failure exits
 * this process so the main process can fall back to the tray icon.
 */
public final class PetRendererApp extends Application
{
    private final AtomicBoolean dragging = new AtomicBoolean(false);
    private RendererLink link;
    private Stage stage;
    private Stage ownerStage;
    private Scene scene;
    private PetCanvas canvas;
    private javafx.scene.layout.VBox labelsBox;
    private double textHeight;
    private boolean applyingLayout;
    private String lastLayoutDiagnostic = "";
    private long lastHitLog;
    private com.sun.jna.Pointer windowHandle;
    private double dragOffsetX;
    private double dragOffsetY;
    private PauseTransition elevationTimer;
    private long lastElevationGeneration;
    private volatile boolean petVisible = true;
    private volatile RendererVisualState lastState;
    private int sizeDip = RendererVisualState.DEFAULT_SIZE_DIP;
    private Screen lastScreen;
    private boolean diagnostics;
    private Boolean lastClickThrough;
    private boolean rightPressStartedInside;
    private boolean rightDragged;
    private double rightPressX;
    private double rightPressY;

    /**
     * Starts the renderer.
     *
     * @param args renderer arguments
     */
    public static void main(String[] args)
    {
        launch(args);
    }

    @Override
    public void start(Stage primaryStage)
    {
        Options options;
        try
        {
            options = Options.parse(getParameters().getRaw().toArray(new String[0]));
            link = RendererLink.connect(options);
        }
        catch (Exception exception)
        {
            System.err.println("renderer-start-failed: " + exception.getMessage());
            Platform.exit();
            System.exit(2);
            return;
        }

        sizeDip = options.sizeDip();
        diagnostics = options.diagnostics();
        // The JavaFX primary stage cannot take an owner. Use a secondary transparent stage so
        // it can be owned by a hidden utility window and never receive a taskbar button.
        stage = new Stage(StageStyle.TRANSPARENT);
        // A hidden utility owner prevents Windows from creating a taskbar button for the
        // transparent pet window. Applying WS_EX_TOOLWINDOW after show is too late: the taskbar
        // entry is already registered and remains for the process lifetime.
        ownerStage = new Stage(StageStyle.UTILITY);
        ownerStage.setTitle(options.title() + "-owner");
        ownerStage.setOpacity(0.0);
        ownerStage.setX(-10000);
        ownerStage.setY(-10000);
        ownerStage.setWidth(1);
        ownerStage.setHeight(1);
        ownerStage.setScene(new Scene(new StackPane(), 1, 1, Color.TRANSPARENT));
        ownerStage.show();
        stage.initOwner(ownerStage);
        stage.setAlwaysOnTop(false);
        stage.setResizable(false);
        stage.setTitle(options.title());
        applyAppIcon(stage);
        applyAppIcon(ownerStage);
        stage.setX(options.x());
        stage.setY(options.y());

        canvas = new PetCanvas(sizeDip);
        labelsBox = new javafx.scene.layout.VBox(1);
        labelsBox.setAlignment(Pos.TOP_CENTER);
        labelsBox.setFillWidth(true);
        labelsBox.setPickOnBounds(false);
        labelsBox.setMouseTransparent(true);
        labelsBox.setStyle("-fx-background-color: transparent;");
        javafx.scene.layout.HBox canvasRow = new javafx.scene.layout.HBox(canvas);
        canvasRow.setAlignment(Pos.CENTER);
        canvasRow.setFillHeight(false);
        canvasRow.setPickOnBounds(false);
        javafx.scene.layout.VBox root = new javafx.scene.layout.VBox(2, canvasRow, labelsBox);
        root.setAlignment(Pos.TOP_CENTER);
        root.setFillWidth(true);
        root.setPickOnBounds(false);
        root.setStyle("-fx-background-color: transparent;");
        scene = new Scene(root, sizeDip, sizeDip, Color.TRANSPARENT);
        stage.setScene(scene);
        stage.show();
        canvas.setOutputScale(screenScaleX(), screenScaleY());
        windowHandle = RendererWin.applyBaseStyles(options.title());
        // Clear any stale WS_EX_TOPMOST left by an earlier elevation or external tool. The pet
        // must stay at the same normal window level as the Agent panel.
        RendererWin.setTopmost(windowHandle, false);
        installWindowListeners();
        installMouseHandlers();
        installScreenWatcher();

        link.onMessage(this::handleMessage);
        link.sendHello();
        if (diagnostics)
        {
            link.sendDiagnostic("hwnd=" + (windowHandle != null));
        }
        startHeartbeat();
        startClickThroughPolling();
        link.onClosed(() ->
        {
            Platform.exit();
            System.exit(2);
        });
        Platform.runLater(this::sendBounds);
        Platform.runLater(this::refreshClickThrough);
    }

    /**
     * Applies the fixed product icon shipped in this jar. The avatar animation model remains
     * independent; a missing icon only leaves the platform default.
     *
     * @param target stage
     */
    private static void applyAppIcon(Stage target)
    {
        if (target == null)
        {
            return;
        }
        try (java.io.InputStream input = PetRendererApp.class.getResourceAsStream(
                "/icons/amiya-app.png"))
        {
            if (input != null)
            {
                Image icon = new Image(input);
                if (!icon.isError() && icon.getWidth() > 0)
                {
                    target.getIcons().setAll(icon);
                }
            }
        }
        catch (Exception ignored)
        {
            // Keep the platform default.
        }
    }

    private void installWindowListeners()
    {        stage.xProperty().addListener((observable, previous, current) -> sendBounds());
        stage.yProperty().addListener((observable, previous, current) -> sendBounds());
        stage.widthProperty().addListener((observable, previous, current) ->
        {
            if (canvas != null)
            {
                canvas.refreshLayout();
            }
            sendBounds();
        });
        stage.heightProperty().addListener((observable, previous, current) ->
        {
            if (canvas != null)
            {
                canvas.refreshLayout();
            }
            sendBounds();
        });
        stage.outputScaleXProperty().addListener((observable, previous, current) ->
        {
            canvas.setOutputScale(stage.getOutputScaleX(), stage.getOutputScaleY());
            sendBounds();
        });
        stage.outputScaleYProperty().addListener((observable, previous, current) ->
        {
            canvas.setOutputScale(stage.getOutputScaleX(), stage.getOutputScaleY());
            sendBounds();
        });
        scene.setOnKeyPressed(event ->
        {
            if (event.getCode() == KeyCode.ESCAPE)
            {
                link.sendEscape();
            }
        });
    }

    private void installMouseHandlers()
    {
        canvas.setOnMousePressed(event ->
        {
            if (event.getButton() == MouseButton.PRIMARY)
            {
                dragging.set(false);
                dragOffsetX = event.getScreenX() - stage.getX();
                dragOffsetY = event.getScreenY() - stage.getY();
                return;
            }
            if (event.getButton() == MouseButton.SECONDARY)
            {
                javafx.geometry.Point2D local = canvas.sceneToLocal(event.getSceneX(),
                        event.getSceneY());
                rightPressStartedInside = canvas.hitTest(local.getX(), local.getY());
                rightDragged = false;
                rightPressX = event.getScreenX();
                rightPressY = event.getScreenY();
            }
        });
        canvas.setOnMouseDragged(event ->
        {
            if (event.isPrimaryButtonDown())
            {
                dragging.set(true);
                stage.setX(event.getScreenX() - dragOffsetX);
                stage.setY(event.getScreenY() - dragOffsetY);
                link.sendMove(stage.getX(), stage.getY());
                return;
            }
            if (event.isSecondaryButtonDown()
                    && (Math.abs(event.getScreenX() - rightPressX) > 3
                    || Math.abs(event.getScreenY() - rightPressY) > 3))
            {
                rightDragged = true;
            }
        });
        canvas.setOnMouseReleased(event ->
        {
            if (event.getButton() == MouseButton.PRIMARY)
            {
                if (dragging.getAndSet(false))
                {
                    clampToScreen();
                    link.sendDrag(stage.getX(), stage.getY());
                    sendBounds();
                }
                else
                {
                    canvas.playClick();
                    if (diagnostics)
                    {
                        link.sendDiagnostic("mouse-click");
                    }
                    link.sendClick();
                }
                return;
            }
            if (event.getButton() == MouseButton.SECONDARY)
            {
                javafx.geometry.Point2D local = canvas.sceneToLocal(event.getSceneX(),
                        event.getSceneY());
                boolean endedInside = canvas.hitTest(local.getX(), local.getY());
                boolean submit = rightPressStartedInside && endedInside && !rightDragged;
                rightPressStartedInside = false;
                rightDragged = false;
                if (submit)
                {
                    if (diagnostics)
                    {
                        link.sendDiagnostic("mouse-settings");
                    }
                    link.sendSettings();
                }
            }
        });
        canvas.setOnContextMenuRequested(event -> event.consume());
        scene.setOnContextMenuRequested(event -> event.consume());
    }

    private void installScreenWatcher()
    {
        Timeline poll = new Timeline(new javafx.animation.KeyFrame(Duration.millis(500),
                event -> checkScreenAndScale()));
        poll.setCycleCount(Timeline.INDEFINITE);
        poll.play();
    }

    private void checkScreenAndScale()
    {
        if (stage == null || !stage.isShowing())
        {
            return;
        }
        double scaleX = screenScaleX();
        double scaleY = screenScaleY();
        if (scaleX > 0 && scaleY > 0 && canvas.outputScaleChanged(scaleX, scaleY))
        {
            canvas.setOutputScale(scaleX, scaleY);
        }
        Screen screen = screenForStage();
        if (screen != null && screen != lastScreen)
        {
            lastScreen = screen;
            clampToScreen();
            sendBounds();
        }
    }

    private double screenScaleX()
    {
        Screen screen = screenForStage();
        return screen == null ? 1.0 : screen.getOutputScaleX();
    }

    private double screenScaleY()
    {
        Screen screen = screenForStage();
        return screen == null ? 1.0 : screen.getOutputScaleY();
    }

    private Screen screenForStage()
    {
        return Screen.getScreensForRectangle(stage.getX(), stage.getY(),
                        Math.max(1, stage.getWidth()), Math.max(1, stage.getHeight()))
                .stream().findFirst().orElse(Screen.getPrimary());
    }

    private void clampToScreen()
    {
        Screen screen = screenForStage();
        if (screen == null)
        {
            return;
        }
        Rectangle2D bounds = screen.getVisualBounds();
        double maxX = Math.max(bounds.getMinX(), bounds.getMaxX() - stage.getWidth());
        double maxY = Math.max(bounds.getMinY(), bounds.getMaxY() - stage.getHeight());
        stage.setX(Math.max(bounds.getMinX(), Math.min(maxX, stage.getX())));
        stage.setY(Math.max(bounds.getMinY(), Math.min(maxY, stage.getY())));
    }

    private void handleMessage(JsonNode message)
    {
        String type = message.path("type").asText("");
        if ("reveal".equals(type))
        {
            RendererWin.bringToFrontNoActivate(windowHandle);
            return;
        }
        if ("size".equals(type))
        {
            applySizeDip(message.path("sizeDip").asInt(sizeDip));
            sendBounds();
            return;
        }
        if ("elevate".equals(type))
        {
            applyTemporaryElevation(message.path("generation").asLong(0),
                    message.path("deadline").asLong(0), true);
            return;
        }
        if ("visibility".equals(type))
        {
            boolean visible = message.path("visible").asBoolean(true);
            petVisible = visible;
            stage.setOpacity(visible ? 1.0 : 0.0);
            if (canvas != null)
            {
                canvas.setPaused(!visible);
            }
            if (!visible)
            {
                stage.setAlwaysOnTop(false);
                cancelElevation();
                RendererWin.setClickThrough(windowHandle, true);
            }
            else
            {
                if (canvas != null)
                {
                    canvas.restartFromFirstFrame();
                }
                applyElevation(lastState);
                Platform.runLater(this::refreshClickThrough);
            }
            return;
        }
        if (!"state".equals(type))
        {
            return;
        }
        try
        {
            RendererVisualState state = Json.mapper().treeToValue(
                    message.get("state"), RendererVisualState.class);
            lastState = state;
            if (state.petSizeDip() != sizeDip)
            {
                applySizeDip(state.petSizeDip());
            }
            canvas.apply(state);
            applyAgentCounts(state);
            applyElevation(state);
            sendBounds();
        }
        catch (Exception exception)
        {
            link.sendError("state-apply-failed");
        }
    }

    private void applySizeDip(int requested)
    {
        int normalized = RendererVisualState.normalizeSize(requested);
        if (normalized == sizeDip)
        {
            return;
        }
        sizeDip = normalized;
        if (canvas != null)
        {
            canvas.setSizeDip(sizeDip);
        }
        if (scene != null)
        {
            scene.getRoot().setStyle("-fx-background-color: transparent;");
        }
        applyWindowLayout();
    }

    /**
     * Rebuilds the count block below the avatar. The block is measured independently, keeps the
     * fixed agent order and collapses to zero height when no agent has a positive count.
     *
     * @param state visual state
     */
    private void applyAgentCounts(RendererVisualState state)
    {
        if (labelsBox == null)
        {
            return;
        }
        labelsBox.getChildren().clear();
        java.util.List<com.roaderagent.core.render.AgentCountRow> rows =
                state.agentCounts() == null ? java.util.List.of() : state.agentCounts();
        for (com.roaderagent.core.render.AgentCountRow row : rows)
        {
            if (row == null || (row.count() <= 0 && row.permissionPendingCount() <= 0))
            {
                continue;
            }
            Label label = new Label(row.text());
            label.setWrapText(false);
            label.setTextFill(Color.web("#0f172a"));
            label.setFont(Font.font("Microsoft YaHei", FontWeight.BOLD, 12));
            label.setAlignment(Pos.CENTER);
            label.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
            label.setStyle("-fx-background-color: rgba(248, 250, 252, 0.88);"
                    + " -fx-background-radius: 6; -fx-padding: 1 5 1 5;");
            label.setMouseTransparent(true);
            label.setPickOnBounds(false);
            labelsBox.getChildren().add(label);
        }
        applyWindowLayout();
    }

    /**
     * Sizes the window to the avatar plus the measured text block. The avatar remains the drag
     * anchor and is centred horizontally; the whole rectangle is constrained to the workspace.
     */
    private void applyWindowLayout()
    {
        if (stage == null || canvas == null || labelsBox == null || applyingLayout)
        {
            return;
        }
        applyingLayout = true;
        try
        {
            double avatarCenter = stage.isShowing()
                    ? stage.getX() + stage.getWidth() / 2.0
                    : stage.getX() + sizeDip / 2.0;
            labelsBox.applyCss();
            labelsBox.layout();
            boolean empty = labelsBox.getChildren().isEmpty();
            // Measure the real glyph width. Relying on the parent VBox width clipped the row
            // to the avatar width (72 DIP) and produced "Codex 执..." / "Codex 执行...".
            double measuredWidth = 0;
            for (javafx.scene.Node node : labelsBox.getChildren())
            {
                if (node instanceof Label label)
                {
                    javafx.scene.text.Text glyphs =
                            new javafx.scene.text.Text(label.getText());
                    glyphs.setFont(label.getFont());
                    measuredWidth = Math.max(measuredWidth,
                            glyphs.getLayoutBounds().getWidth());
                }
            }
            double width = empty ? sizeDip : Math.max(sizeDip,
                    Math.min(360, Math.ceil(measuredWidth) + 16));
            labelsBox.setPrefWidth(Math.max(sizeDip, width));
            for (javafx.scene.Node node : labelsBox.getChildren())
            {
                if (node instanceof Label label)
                {
                    label.setMaxWidth(Math.max(sizeDip, width - 8));
                }
            }
            labelsBox.applyCss();
            labelsBox.layout();
            textHeight = empty ? 0 : Math.ceil(labelsBox.prefHeight(width)) + 2;
            if (width < sizeDip)
            {
                width = sizeDip;
            }
            stage.setWidth(width);
            stage.setHeight(sizeDip + textHeight);
            stage.setX(avatarCenter - width / 2.0);
            clampToScreen();
            // Force the new width through the scene graph before the next native click is
            // mapped; otherwise the centred avatar can still be at its old layoutX for one
            // pulse and a click at the visible avatar is treated as click-through.
            if (scene != null && scene.getRoot() != null)
            {
                scene.getRoot().resize(stage.getWidth(), stage.getHeight());
                scene.getRoot().applyCss();
                scene.getRoot().layout();
            }
            sendBounds();
            if (diagnostics && link != null)
            {
                StringBuilder rows = new StringBuilder();
                for (javafx.scene.Node node : labelsBox.getChildren())
                {
                    if (node instanceof Label label)
                    {
                        if (rows.length() > 0)
                        {
                            rows.append('|');
                        }
                        rows.append(label.getText());
                    }
                }
                String signature = "avatar=" + sizeDip + " window=" + width + "x"
                        + (sizeDip + textHeight) + " scale="
                        + String.format(java.util.Locale.ROOT, "%.3f", screenScaleX())
                        + " rows=" + rows;
                if (!signature.equals(lastLayoutDiagnostic))
                {
                    lastLayoutDiagnostic = signature;
                    link.sendDiagnostic("aggregate " + signature);
                }
            }
            Platform.runLater(this::refreshClickThrough);
        }
        finally
        {
            applyingLayout = false;
        }
    }

    private void applyElevation(RendererVisualState state)
    {
        stopElevationTimer();
        if (state == null)
        {
            return;
        }
        long now = System.currentTimeMillis();
        boolean temporary = state.elevationEventId() != null
                && !state.elevationEventId().isBlank()
                && state.elevatedUntilEpochMillis() > now;
        // Continuous always-on-top is a user preference; a trusted reminder may additionally
        // raise the pet for a short time. Hiding always wins over both. The count labels share
        // this stage, so they can never end up on a different native layer than the avatar.
        boolean topmost = petVisible && (state.petAlwaysOnTop() || temporary);
        stage.setAlwaysOnTop(topmost);
        // Enforce the native flag as well: JavaFX may skip the Win32 call when its internal
        // value already matches, leaving a stale level after an external tool or a reminder.
        RendererWin.setTopmost(windowHandle, topmost);
        if (temporary)
        {
            if (state.elevationGeneration() > lastElevationGeneration)
            {
                lastElevationGeneration = state.elevationGeneration();
                if (link != null)
                {
                    link.sendElevated(state.elevationGeneration());
                }
            }
            startElevationTimer(state.elevatedUntilEpochMillis());
        }
    }

    /**
     * Applies an explicit temporary elevation. The same visual generation is acknowledged only
     * once; an expired or older instruction cannot restore the native topmost flag.
     *
     * @param generation visual generation
     * @param deadlineMillis shared deadline
     * @param acknowledge true to send the generation acknowledgement
     */
    private void applyTemporaryElevation(long generation, long deadlineMillis, boolean acknowledge)
    {
        long now = System.currentTimeMillis();
        if (!petVisible || generation <= lastElevationGeneration || deadlineMillis <= now)
        {
            return;
        }
        lastElevationGeneration = generation;
        stopElevationTimer();
        stage.setAlwaysOnTop(true);
        RendererWin.setTopmost(windowHandle, true);
        startElevationTimer(deadlineMillis);
        if (acknowledge && link != null)
        {
            link.sendElevated(generation);
        }
    }

    private void startElevationTimer(long deadlineMillis)
    {
        stopElevationTimer();
        long remaining = Math.max(1, deadlineMillis - System.currentTimeMillis());
        elevationTimer = new PauseTransition(Duration.millis(remaining));
        elevationTimer.setOnFinished(event ->
        {
            elevationTimer = null;
            // Re-evaluate with the latest preference instead of forcing the normal level:
            // a continuous always-on-top selection must survive reminder expiry.
            applyElevation(lastState);
        });
        elevationTimer.play();
    }

    private void stopElevationTimer()
    {
        if (elevationTimer != null)
        {
            elevationTimer.stop();
            elevationTimer = null;
        }
    }

    private void cancelElevation()
    {
        stopElevationTimer();
        if (stage != null)
        {
            stage.setAlwaysOnTop(false);
            RendererWin.setTopmost(windowHandle, false);
        }
    }

    private void sendBounds()
    {
        if (stage == null || link == null)
        {
            return;
        }
        double scale = screenScaleX();
        double avatarX = stage.getX() + (stage.getWidth() - sizeDip) / 2.0;
        link.sendBounds(avatarX, stage.getY(), sizeDip, sizeDip,
                stage.getWidth(), stage.getHeight(), scale, sizeDip);
    }

    private void startHeartbeat()
    {
        Timeline heartbeat = new Timeline(new javafx.animation.KeyFrame(Duration.seconds(2),
                event -> link.sendHealth()));
        heartbeat.setCycleCount(Timeline.INDEFINITE);
        heartbeat.play();
    }

    private void startClickThroughPolling()
    {
        Timeline poll = new Timeline(new javafx.animation.KeyFrame(Duration.millis(60),
                event -> refreshClickThrough()));
        poll.setCycleCount(Timeline.INDEFINITE);
        poll.play();
    }

    /**
     * Recomputes native click-through from the real cursor and window rectangle. It is also
     * called immediately after a count row changes the window size, so the first click after
     * the text appears is not captured by a stale full-window hit region.
     */
    private void refreshClickThrough()
    {
        if (dragging.get() || windowHandle == null || !stage.isShowing())
        {
            return;
        }
        if (!petVisible)
        {
            RendererWin.setClickThrough(windowHandle, true);
            return;
        }
        RendererWin.POINT cursor = RendererWin.cursor();
        RendererWin.RECT bounds = RendererWin.bounds(windowHandle);
        if (cursor == null || bounds == null)
        {
            return;
        }
        double windowWidth = bounds.right - bounds.left;
        double windowHeight = bounds.bottom - bounds.top;
        double localPixelX = cursor.x - bounds.left;
        double localPixelY = cursor.y - bounds.top;
        boolean insideWindow = localPixelX >= 0 && localPixelX <= windowWidth
                && localPixelY >= 0 && localPixelY <= windowHeight;
        if (!insideWindow)
        {
            if (diagnostics)
            {
                long now = System.currentTimeMillis();
                if (now - lastHitLog > 1500)
                {
                    lastHitLog = now;
                    link.sendDiagnostic("cursor-outside cursor=" + cursor.x + "," + cursor.y
                            + " bounds=" + bounds.left + "," + bounds.top + ","
                            + bounds.right + "," + bounds.bottom + " stage="
                            + stage.getX() + "," + stage.getY() + " "
                            + stage.getWidth() + "x" + stage.getHeight());
                }
            }
            return;
        }
        // Win32 reports physical pixels; the scene is in DIP. Use the real window rectangle
        // ratio so mixed-DPI monitors map the cursor to the same pixel the renderer drew.
        double unitsPerPixelX = stage.getWidth() / Math.max(1, windowWidth);
        double unitsPerPixelY = stage.getHeight() / Math.max(1, windowHeight);
        double sceneX = localPixelX * unitsPerPixelX;
        double sceneY = localPixelY * unitsPerPixelY;
        // The window may be wider than the avatar because the count text extends below it.
        // Convert scene coordinates into the avatar canvas before alpha hit testing, or the
        // avatar is offset horizontally and every click is treated as click-through.
        javafx.geometry.Point2D local = canvas.sceneToLocal(sceneX, sceneY);
        double localX = local.getX();
        double localY = local.getY();
        boolean insidePet = canvas.hitTest(localX, localY);
        if (diagnostics && (lastClickThrough == null || lastClickThrough != insidePet))
        {
            lastClickThrough = insidePet;
            link.sendDiagnostic("hit local=" + String.format(java.util.Locale.ROOT, "%.1f,%.1f",
                    localX, localY) + " inside=" + insidePet + " " + canvas.diagnostic());
        }
        RendererWin.setClickThrough(windowHandle, !insidePet);
    }

    @Override
    public void stop()
    {
        if (canvas != null)
        {
            canvas.dispose();
        }
        if (link != null)
        {
            link.close();
        }
    }

    /**
     * Renderer command line options.
     *
     * @param host main process host
     * @param port port
     * @param token handshake token
     * @param x initial x
     * @param y initial y
     * @param sizeDip initial avatar size
     */
    private record Options(String host, int port, String token, double x, double y, int sizeDip,
            boolean diagnostics)
    {
        static Options parse(String[] args)
        {
            String host = "127.0.0.1";
            int port = 0;
            String token = "";
            double x = 100;
            double y = 100;
            int sizeDip = RendererVisualState.DEFAULT_SIZE_DIP;
            boolean diagnostics = false;
            for (int index = 0; index < args.length; index++)
            {
                switch (args[index])
                {
                    case "--host" -> host = args[++index];
                    case "--port" -> port = Integer.parseInt(args[++index]);
                    case "--token" -> token = args[++index];
                    case "--x" -> x = Double.parseDouble(args[++index]);
                    case "--y" -> y = Double.parseDouble(args[++index]);
                    case "--size" -> sizeDip = RendererVisualState.normalizeSize(
                            Integer.parseInt(args[++index]));
                    case "--diagnostics" -> diagnostics = true;
                    default ->
                    {
                    }
                }
            }
            if (port <= 0 || token.isBlank())
            {
                throw new IllegalArgumentException("missing port or token");
            }
            return new Options(host, port, token, x, y, sizeDip, diagnostics);
        }

        String title()
        {
            return "RoaderAgentPet-" + token.substring(0, Math.min(12, token.length()));
        }
    }

    /**
     * Newline-delimited JSON link to the main process.
     */
    private static final class RendererLink
    {
        private final Socket socket;
        private final PrintWriter writer;
        private final BufferedReader reader;
        private volatile java.util.function.Consumer<JsonNode> consumer = ignored ->
        {
        };
        private volatile Runnable onClosed = () ->
        {
        };
        private final String token;
        private final AtomicBoolean closed = new AtomicBoolean();

        private RendererLink(Socket socket, String token) throws Exception
        {
            this.socket = socket;
            this.token = token;
            this.writer = new PrintWriter(socket.getOutputStream(), true, StandardCharsets.UTF_8);
            this.reader = new BufferedReader(new java.io.InputStreamReader(
                    socket.getInputStream(), StandardCharsets.UTF_8));
        }

        static RendererLink connect(Options options) throws Exception
        {
            Socket socket = new Socket();
            socket.connect(new java.net.InetSocketAddress(
                    InetAddress.getByName(options.host()), options.port()), 2000);
            RendererLink link = new RendererLink(socket, options.token());
            Thread thread = new Thread(link::readLoop, "renderer-link");
            thread.setDaemon(true);
            thread.start();
            return link;
        }

        void onMessage(java.util.function.Consumer<JsonNode> handler)
        {
            this.consumer = handler;
        }

        void onClosed(Runnable handler)
        {
            this.onClosed = handler;
        }

        private void readLoop()
        {
            try
            {
                String line;
                while ((line = reader.readLine()) != null)
                {
                    try
                    {
                        JsonNode node = Json.mapper().readTree(line);
                        Platform.runLater(() -> consumer.accept(node));
                    }
                    catch (Exception ignored)
                    {
                        // Ignore malformed control messages; state is never trusted from them.
                    }
                }
            }
            catch (Exception ignored)
            {
                // Treated as closure.
            }
            if (closed.compareAndSet(false, true))
            {
                onClosed.run();
            }
        }

        void sendHello()
        {
            var node = Json.mapper().createObjectNode();
            node.put("type", "hello");
            node.put("token", token);
            send(node);
        }

        void sendClick()
        {
            var node = Json.mapper().createObjectNode();
            node.put("type", "click");
            send(node);
        }

        void sendEscape()
        {
            var node = Json.mapper().createObjectNode();
            node.put("type", "escape");
            send(node);
        }

        void sendSettings()
        {
            var node = Json.mapper().createObjectNode();
            node.put("type", "settings");
            send(node);
        }

        void sendElevated(long generation)
        {
            var node = Json.mapper().createObjectNode();
            node.put("type", "elevated");
            node.put("generation", generation);
            send(node);
        }

        void sendDrag(double x, double y)
        {
            var node = Json.mapper().createObjectNode();
            node.put("type", "drag");
            node.put("x", x);
            node.put("y", y);
            send(node);
        }

        void sendMove(double x, double y)
        {
            var node = Json.mapper().createObjectNode();
            node.put("type", "move");
            node.put("x", x);
            node.put("y", y);
            send(node);
        }

        void sendBounds(double x, double y, double width, double height,
                double windowWidth, double windowHeight, double scale, int sizeDip)
        {
            var node = Json.mapper().createObjectNode();
            node.put("type", "bounds");
            node.put("x", x);
            node.put("y", y);
            node.put("width", width);
            node.put("height", height);
            node.put("windowWidth", windowWidth);
            node.put("windowHeight", windowHeight);
            node.put("scale", scale);
            node.put("sizeDip", sizeDip);
            send(node);
        }

        void sendHealth()
        {
            var node = Json.mapper().createObjectNode();
            node.put("type", "health");
            send(node);
        }

        void sendError(String message)
        {
            var node = Json.mapper().createObjectNode();
            node.put("type", "error");
            node.put("message", message);
            send(node);
        }

        void sendDiagnostic(String message)
        {
            var node = Json.mapper().createObjectNode();
            node.put("type", "diagnostic");
            node.put("message", message);
            send(node);
        }

        private void send(JsonNode node)
        {
            synchronized (writer)
            {
                writer.println(node.toString());
            }
        }

        void close()
        {
            if (closed.compareAndSet(false, true))
            {
                try
                {
                    socket.close();
                }
                catch (Exception ignored)
                {
                    // Best effort.
                }
            }
        }
    }

    /**
     * DIP-sized transparent canvas with one fixed anchor. Frames are fitted with the same scale
     * and transparent margin; drawing and hit testing share the target rectangle.
     */
    private static final class PetCanvas extends StackPane
    {
        private static final int SCALED_CACHE_LIMIT = 96;
        private final Group vector = new Group();
        private final Ellipse body = new Ellipse(13, 16);
        private final Circle head = new Circle(11);
        private final Polygon leftEar = new Polygon(-7, -8, -1, -17, 2, -8);
        private final Polygon rightEar = new Polygon(7, -8, 1, -17, -2, -8);
        private final Circle leftEye = new Circle(1.6);
        private final Circle rightEye = new Circle(1.6);
        private final Circle badge = new Circle(7);
        private final Label badgeLabel = new Label();
        private final ImageView animationView = new ImageView();
        private final ImageView staticView = new ImageView();
        private final Map<String, Image> scaledCache = new LinkedHashMap<>(32, 0.75f, true);
        private final AnimationRuntime runtime;
        private Group headGroup;
        private Group badgeGroup;
        private TranslateTransition bob;
        private Image staticImage;
        private String staticPath;
        private int sizeDip;
        private double outputScaleX = 1.0;
        private double outputScaleY = 1.0;
        private double imageLayoutX;
        private double imageLayoutY;
        private double imageScale = 1.0;
        private double staticLayoutX;
        private double staticLayoutY;
        private double staticScale = 1.0;
        private boolean showingAnimation;
        private boolean showingStatic;
        private javafx.scene.control.Tooltip tooltip;

        PetCanvas(int sizeDip)
        {
            this.sizeDip = RendererVisualState.normalizeSize(sizeDip);
            setPickOnBounds(false);
            setStyle("-fx-background-color: transparent;");
            applySize();
            body.setFill(Color.web("#3fb6a8"));
            body.setStroke(Color.web("#1f6f68"));
            head.setFill(Color.web("#7fd8cd"));
            head.setStroke(Color.web("#1f6f68"));
            leftEar.setFill(Color.web("#7fd8cd"));
            rightEar.setFill(Color.web("#7fd8cd"));
            leftEye.setFill(Color.web("#16213e"));
            rightEye.setFill(Color.web("#16213e"));
            badge.setFill(Color.web("#ffb020"));
            badge.setStroke(Color.WHITE);
            badgeLabel.setTextFill(Color.WHITE);
            badgeLabel.setFont(Font.font("Segoe UI", FontWeight.BOLD, 8));

            headGroup = new Group(head, leftEar, rightEar, leftEye, rightEye);
            headGroup.setLayoutY(-10);
            leftEye.setLayoutX(-3.5);
            leftEye.setLayoutY(-1);
            rightEye.setLayoutX(3.5);
            rightEye.setLayoutY(-1);
            vector.getChildren().addAll(body, headGroup);
            vector.setManaged(false);
            vector.setLayoutX(sizeDip / 2.0);
            vector.setLayoutY(sizeDip / 2.0 + 2);
            vector.setScaleX(sizeDip / 48.0);
            vector.setScaleY(sizeDip / 48.0);
            vector.setEffect(new DropShadow(2, Color.rgb(0, 0, 0, 0.3)));

            badgeGroup = new Group(badge, badgeLabel);
            badgeGroup.setManaged(false);
            badgeGroup.setLayoutX(sizeDip - 8);
            badgeGroup.setLayoutY(8);
            badgeGroup.setMouseTransparent(true);
            badgeLabel.setLayoutX(-3);
            badgeLabel.setLayoutY(-5);

            animationView.setPreserveRatio(false);
            animationView.setSmooth(false);
            animationView.setManaged(false);
            animationView.setVisible(false);
            animationView.setPickOnBounds(false);
            staticView.setPreserveRatio(false);
            staticView.setSmooth(false);
            staticView.setManaged(false);
            staticView.setVisible(false);
            staticView.setPickOnBounds(false);

            getChildren().addAll(vector, animationView, staticView, badgeGroup);
            StackPane.setAlignment(animationView, Pos.CENTER);
            StackPane.setAlignment(staticView, Pos.CENTER);
            badgeGroup.setVisible(false);
            startBob();
            runtime = new AnimationRuntime(animationView, new AnimationRuntime.Listener()
            {
                @Override
                public void onOneShotFinished(String action)
                {
                    // The runtime already returned to the base action.
                }

                @Override
                public void onFrameRendered(AnimationRuntime.PlayFrame frame)
                {
                    applyAnimationLayout(frame);
                }
            });
        }

        private void applySize()
        {
            setPrefSize(sizeDip, sizeDip);
            setMinSize(sizeDip, sizeDip);
            setMaxSize(sizeDip, sizeDip);
        }

        void setSizeDip(int requested)
        {
            int normalized = RendererVisualState.normalizeSize(requested);
            if (normalized == sizeDip)
            {
                return;
            }
            sizeDip = normalized;
            applySize();
            vector.setLayoutX(sizeDip / 2.0);
            vector.setLayoutY(sizeDip / 2.0 + 2);
            vector.setScaleX(sizeDip / 48.0);
            vector.setScaleY(sizeDip / 48.0);
            badgeGroup.setLayoutX(sizeDip - 8);
            badgeGroup.setLayoutY(8);
            scaledCache.clear();
            refreshLayout();
        }

        void setOutputScale(double scaleX, double scaleY)
        {
            if (scaleX <= 0 || scaleY <= 0)
            {
                return;
            }
            if (Math.abs(scaleX - outputScaleX) < 0.001
                    && Math.abs(scaleY - outputScaleY) < 0.001)
            {
                return;
            }
            outputScaleX = scaleX;
            outputScaleY = scaleY;
            scaledCache.clear();
            refreshLayout();
        }

        boolean outputScaleChanged(double scaleX, double scaleY)
        {
            return Math.abs(scaleX - outputScaleX) >= 0.001
                    || Math.abs(scaleY - outputScaleY) >= 0.001;
        }

        void refreshLayout()
        {
            if (showingAnimation && runtime.currentFrame() != null)
            {
                applyAnimationLayout(runtime.currentFrame());
            }
            else if (showingStatic && staticImage != null)
            {
                applyStaticLayout();
            }
        }

        void setPaused(boolean paused)
        {
            runtime.setPaused(paused);
        }

        void restartFromFirstFrame()
        {
            runtime.restartFromFirstFrame();
        }

        private void startBob()
        {
            bob = new TranslateTransition(Duration.millis(1100), vector);
            bob.setFromY(0);
            bob.setToY(-1.5);
            bob.setAutoReverse(true);
            bob.setCycleCount(Timeline.INDEFINITE);
            bob.setInterpolator(Interpolator.EASE_BOTH);
            bob.play();
        }

        void playClick()
        {
            if (showingAnimation && (!runtime.isOneShotPlaying()
                    || runtime.currentOneShotPriority() < PetActions.priority(PetActions.CLICK)))
            {
                runtime.playClick();
            }
        }

        void dispose()
        {
            if (bob != null)
            {
                bob.stop();
            }
            runtime.dispose();
            scaledCache.clear();
        }

        void apply(RendererVisualState state)
        {
            if (state == null)
            {
                return;
            }
            RendererPetState petState = state.state() == null
                    ? RendererPetState.IDLE : state.state();
            Color bodyColor = switch (petState)
            {
                case PENDING -> Color.web("#f59e0b");
                case WORKING -> Color.web("#14b8a6");
                case JUST_FINISHED -> Color.web("#22c55e");
                case ICON_ONLY -> Color.web("#64748b");
                case IDLE -> Color.web("#3fb6a8");
            };
            body.setFill(bodyColor);
            head.setFill(bodyColor.interpolate(Color.WHITE, 0.28));
            leftEar.setFill(head.getFill());
            rightEar.setFill(head.getFill());
            setBadge(state.pendingCount(), state.badgeText());

            runtime.setBaseAction(PetActions.baseAction(petState == RendererPetState.WORKING
                    || petState == RendererPetState.PENDING));
            boolean animationPlayed = false;
            String fallbackNote = state.fallbackNote();
            if (state.animation() != null)
            {
                animationPlayed = runtime.play(state.animation());
                if (!animationPlayed
                        && AnimationSpec.RUNTIME_JAVAFX.equals(state.animation().runtime()))
                {
                    String reason = "头像图集读取失败，已回退内置像素头像";
                    fallbackNote = join(fallbackNote, reason);
                    animationPlayed = runtime.play(AnimationSpec.builtin(
                            state.animation().action(), null, 0, reason));
                }
                if (!animationPlayed)
                {
                    String animationNote = state.animation().note() == null
                            ? runtime.note() : state.animation().note();
                    fallbackNote = join(fallbackNote, animationNote);
                }
                else if (!runtime.note().isBlank())
                {
                    fallbackNote = join(fallbackNote, runtime.note());
                }
            }
            showingAnimation = animationPlayed;
            showingStatic = false;
            if (animationPlayed)
            {
                vector.setVisible(false);
                staticView.setVisible(false);
                animationView.setVisible(true);
                staticPath = null;
            }
            else if (state.modelImagePath() != null && !state.modelImagePath().isBlank()
                    && loadStatic(state.modelImagePath()))
            {
                vector.setVisible(false);
                animationView.setVisible(false);
                staticView.setVisible(true);
                showingStatic = true;
            }
            else
            {
                animationView.setVisible(false);
                staticView.setVisible(false);
                vector.setVisible(true);
            }
            setTooltip(fallbackNote);
        }

        private void setBadge(int count, String text)
        {
            boolean visible = count > 0 || (text != null && !text.isBlank());
            badge.setVisible(visible);
            badgeLabel.setVisible(visible);
            badgeLabel.setText(visible ? (text == null || text.isBlank()
                    ? Integer.toString(Math.min(count, 99)) : text) : "");
        }

        private boolean loadStatic(String path)
        {
            if (path.equals(staticPath) && staticImage != null)
            {
                return true;
            }
            try
            {
                Image image = new Image(java.nio.file.Path.of(path).toUri().toString(), false);
                if (image.isError())
                {
                    throw new IllegalStateException("image error");
                }
                staticImage = image;
                staticPath = path;
                applyStaticLayout();
                return true;
            }
            catch (Exception exception)
            {
                staticView.setImage(null);
                staticImage = null;
                staticPath = null;
                return false;
            }
        }

        private void applyStaticLayout()
        {
            if (staticImage == null)
            {
                return;
            }
            double padding = 2;
            double available = Math.max(1, sizeDip - padding * 2);
            double sourceScale = Math.min(available / staticImage.getWidth(),
                    available / staticImage.getHeight());
            int targetWidth = Math.max(1, (int) Math.round(staticImage.getWidth() * sourceScale
                    * outputScaleX));
            int targetHeight = Math.max(1, (int) Math.round(staticImage.getHeight() * sourceScale
                    * outputScaleY));
            Image scaled = scaledCache.get("static:" + targetWidth + "x" + targetHeight);
            if (scaled == null)
            {
                scaled = NearestNeighborScaler.scale(staticImage, 0, 0,
                        (int) staticImage.getWidth(), (int) staticImage.getHeight(),
                        targetWidth, targetHeight);
                cacheScaled("static:" + targetWidth + "x" + targetHeight, scaled);
            }
            double widthDip = targetWidth / outputScaleX;
            double heightDip = targetHeight / outputScaleY;
            staticScale = widthDip / staticImage.getWidth();
            staticLayoutX = (sizeDip - widthDip) / 2;
            staticLayoutY = (sizeDip - heightDip) / 2;
            staticView.setImage(scaled);
            staticView.setFitWidth(widthDip);
            staticView.setFitHeight(heightDip);
            staticView.setLayoutX(staticLayoutX);
            staticView.setLayoutY(staticLayoutY);
        }

        private void applyAnimationLayout(AnimationRuntime.PlayFrame frame)
        {
            if (frame == null || frame.width() <= 0 || frame.height() <= 0)
            {
                return;
            }
            double padding = 2;
            double available = Math.max(1, sizeDip - padding * 2);
            double sourceScale = Math.min(available / frame.width(), available / frame.height());
            int targetWidth = Math.max(1, (int) Math.round(frame.width() * sourceScale
                    * outputScaleX));
            int targetHeight = Math.max(1, (int) Math.round(frame.height() * sourceScale
                    * outputScaleY));
            String key = frame.image().hashCode() + ":" + frame.x() + ":" + frame.y() + ":"
                    + frame.width() + "x" + frame.height() + "->" + targetWidth + "x"
                    + targetHeight;
            Image scaled = scaledCache.get(key);
            if (scaled == null)
            {
                scaled = NearestNeighborScaler.scale(frame.image(), frame.x(), frame.y(),
                        frame.width(), frame.height(), targetWidth, targetHeight);
                cacheScaled(key, scaled);
            }
            double widthDip = targetWidth / outputScaleX;
            double heightDip = targetHeight / outputScaleY;
            imageScale = widthDip / frame.width();
            imageLayoutX = (sizeDip - widthDip) / 2;
            imageLayoutY = (sizeDip - heightDip) / 2;
            animationView.setImage(scaled);
            animationView.setViewport(null);
            animationView.setFitWidth(widthDip);
            animationView.setFitHeight(heightDip);
            animationView.setLayoutX(imageLayoutX);
            animationView.setLayoutY(imageLayoutY);
        }

        private void cacheScaled(String key, Image image)
        {
            scaledCache.put(key, image);
            while (scaledCache.size() > SCALED_CACHE_LIMIT)
            {
                var iterator = scaledCache.entrySet().iterator();
                if (!iterator.hasNext())
                {
                    break;
                }
                iterator.next();
                iterator.remove();
            }
        }

        private String join(String first, String second)
        {
            if (first == null || first.isBlank())
            {
                return second == null ? "" : second;
            }
            if (second == null || second.isBlank())
            {
                return first;
            }
            return first + "；" + second;
        }

        private void setTooltip(String text)
        {
            if (text == null || text.isBlank())
            {
                javafx.scene.control.Tooltip.uninstall(this, tooltip);
                tooltip = null;
                return;
            }
            if (tooltip == null)
            {
                tooltip = new javafx.scene.control.Tooltip(text);
                javafx.scene.control.Tooltip.install(this, tooltip);
            }
            else
            {
                tooltip.setText(text);
            }
        }

        /**
         * Returns a short, non-sensitive animation diagnostic for local acceptance logs.
         *
         * @return diagnostic text
         */
        String diagnostic()
        {
            AnimationRuntime.PlayFrame frame = runtime.currentFrame();
            return "sizeDip=" + sizeDip
                    + " outputScale=" + String.format(java.util.Locale.ROOT, "%.3f,%.3f",
                    outputScaleX, outputScaleY)
                    + " anim=" + showingAnimation + " static=" + showingStatic
                    + " frame=" + runtime.frameIndex() + "/" + runtime.frameCount()
                    + " totalMs=" + runtime.totalDurationMs()
                    + " frameRect=" + (frame == null ? "none"
                    : frame.x() + "," + frame.y() + " " + frame.width() + "x" + frame.height())
                    + " layout=" + String.format(java.util.Locale.ROOT, "%.2f,%.2f",
                    imageLayoutX, imageLayoutY)
                    + " imageScale=" + String.format(java.util.Locale.ROOT, "%.4f", imageScale);
        }

        /**
         * Tests a point in scene DIP against the badge, visible animation pixels, static image
         * alpha or the default icon. Transparent margins pass clicks through.
         *
         * @param localX scene x in DIP
         * @param localY scene y in DIP
         * @return true when the point is on visible content
         */
        boolean hitTest(double localX, double localY)
        {
            double badgeCenterX = sizeDip - 8;
            double badgeCenterY = 8;
            if (badge.isVisible() && PetHitRegion.isInsideBadge(localX, localY,
                    badgeCenterX, badgeCenterY, 7))
            {
                return true;
            }
            if (showingAnimation)
            {
                AnimationRuntime.PlayFrame frame = runtime.currentFrame();
                if (frame == null)
                {
                    return false;
                }
                int[] pixel = PetHitRegion.toPixel(localX, localY, imageLayoutX, imageLayoutY,
                        imageScale, frame.width(), frame.height());
                if (pixel == null)
                {
                    return false;
                }
                return alphaAt(frame.image(), frame.x() + pixel[0], frame.y() + pixel[1]);
            }
            if (showingStatic && staticImage != null)
            {
                int[] pixel = PetHitRegion.toPixel(localX, localY, staticLayoutX, staticLayoutY,
                        staticScale, (int) staticImage.getWidth(),
                        (int) staticImage.getHeight());
                return pixel != null && alphaAt(staticImage, pixel[0], pixel[1]);
            }
            return PetHitRegion.isInsideDefaultIcon(localX, localY, sizeDip);
        }

        private boolean alphaAt(Image image, int x, int y)
        {
            try
            {
                int argb = image.getPixelReader().getArgb(x, y);
                return PetHitRegion.isVisibleAlpha((argb >>> 24) & 0xFF);
            }
            catch (Exception exception)
            {
                return true;
            }
        }
    }
}
