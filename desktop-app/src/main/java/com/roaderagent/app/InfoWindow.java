package com.roaderagent.app;

import com.roaderagent.core.domain.AgentSnapshot;
import com.roaderagent.core.domain.AgentStatus;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Polygon;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.util.Duration;

import java.util.List;

/**
 * Single compact Agent monitoring panel anchored to the avatar. Each background agent has one
 * row with its product name and confirmable state; no session title, id, project, path, window
 * or per-session action is exposed. The panel only offers settings and dismissal.
 */
public final class InfoWindow
{
    private static final double DEFAULT_WIDTH = 248;
    private static final double MAX_WIDTH = 272;
    private static final double MAX_HEIGHT = 184;
    private static final String CARD_STYLE = "-fx-background-color: #f8fafc;"
            + " -fx-background-radius: 12; -fx-border-radius: 12;"
            + " -fx-border-color: #d8e0ea; -fx-border-width: 1;";

    private final AppController app;
    // Hidden utility owner created before the panel. Owned windows do not receive their own
    // taskbar button, which avoids a new "application" appearing on every panel open.
    private final Stage ownerStage = new Stage(StageStyle.UTILITY);
    private final Stage stage = new Stage(StageStyle.TRANSPARENT);
    private final VBox card = new VBox(6);
    private final VBox rows = new VBox(2);
    private final Label title = new Label("后台 Agent");
    private final Label empty = new Label("暂无后台 Agent");
    private final Polygon arrow = new Polygon();
    private final StackPane arrowPane = new StackPane(arrow);
    private final VBox shell = new VBox();
    private boolean applyingPosition;
    private boolean hadFocus;
    private PauseTransition focusHide;
    private Runnable onHidden = () ->
    {
    };

    public InfoWindow(AppController app)
    {
        this.app = app;
        ownerStage.setTitle("RoaderAgentPanelOwner");
        ownerStage.setOpacity(0.0);
        ownerStage.setX(-10000);
        ownerStage.setY(-10000);
        ownerStage.setWidth(1);
        ownerStage.setHeight(1);
        ownerStage.setScene(new Scene(new StackPane(), 1, 1, Color.TRANSPARENT));
        ownerStage.show();
        stage.initOwner(ownerStage);
        stage.setTitle("RoaderAgent Agent 状态");
        AppIcons.apply(stage);
        AppIcons.apply(ownerStage);
        stage.setAlwaysOnTop(false);
        stage.setResizable(false);
        stage.setOnCloseRequest(event ->
        {
            event.consume();
            hide();
        });
        stage.focusedProperty().addListener((observable, previous, focused) ->
        {
            if (focused)
            {
                hadFocus = true;
                return;
            }
            // A tool window may never take focus when opened from a non-activating avatar
            // click. Hiding on that first focus-loss made the panel flash and disappear, so
            // only auto-hide after the panel has actually held focus at least once.
            if (!hadFocus)
            {
                return;
            }
            if (focusHide != null)
            {
                focusHide.stop();
            }
            focusHide = new PauseTransition(Duration.millis(180));
            focusHide.setOnFinished(event ->
            {
                if (stage.isShowing() && !stage.isFocused() && !hasOtherShowingWindow())
                {
                    hide();
                }
            });
            focusHide.play();
        });

        title.setFont(Font.font("Microsoft YaHei", FontWeight.BOLD, 12));
        title.setTextFill(Color.web("#0f172a"));
        title.setWrapText(true);
        empty.setTextFill(Color.web("#64748b"));
        empty.setWrapText(true);
        empty.setFont(Font.font("Microsoft YaHei", 12));
        empty.setVisible(false);
        empty.setManaged(false);

        rows.setFillWidth(true);
        rows.setMaxWidth(Double.MAX_VALUE);
        rows.setMaxHeight(MAX_HEIGHT - 58);

        Button settings = new Button("设置");
        settings.setStyle("-fx-font-size: 11; -fx-background-radius: 7;");
        settings.setOnAction(event -> app.showSettings());
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox footer = new HBox(6, spacer, settings);
        footer.setAlignment(Pos.CENTER_RIGHT);

        card.getChildren().addAll(title, empty, rows, footer);
        card.setPadding(new Insets(12));
        card.setStyle(CARD_STYLE);
        card.setPrefWidth(DEFAULT_WIDTH);
        card.setMaxWidth(MAX_WIDTH);
        card.setMaxHeight(MAX_HEIGHT);
        card.setFillWidth(true);
        VBox.setVgrow(rows, Priority.ALWAYS);
        VBox.setVgrow(card, Priority.ALWAYS);

        arrowPane.setMinHeight(BubbleGeometry.ARROW_SIZE);
        arrowPane.setPrefHeight(BubbleGeometry.ARROW_SIZE);
        arrowPane.setMaxHeight(BubbleGeometry.ARROW_SIZE);
        arrowPane.setAlignment(Pos.TOP_LEFT);
        arrowPane.setPickOnBounds(false);
        arrow.setFill(Color.web("#f8fafc"));
        arrow.setStroke(Color.web("#d8e0ea"));
        arrow.setStrokeWidth(1);

        shell.setStyle("-fx-background-color: transparent;");
        shell.setPickOnBounds(false);
        shell.getChildren().addAll(card, arrowPane);
        StackPane root = new StackPane(shell);
        root.setStyle("-fx-background-color: transparent;");
        root.setPickOnBounds(false);
        Scene scene = new Scene(root, DEFAULT_WIDTH, 160, Color.TRANSPARENT);
        scene.setOnKeyPressed(event ->
        {
            if (event.getCode() == KeyCode.ESCAPE)
            {
                hide();
            }
        });
        stage.setScene(scene);
    }

    /**
     * Shows the panel near the avatar and refreshes it from committed facts.
     */
    public void show()
    {
        if (focusHide != null)
        {
            focusHide.stop();
        }
        hadFocus = false;
        refresh();
        if (stage.isShowing())
        {
            stage.setAlwaysOnTop(app.settings().petAlwaysOnTop);
            stage.toFront();
            stage.requestFocus();
            positionNearAvatar();
            return;
        }
        stage.show();
        app.applyToolWindow(stage);
        stage.setAlwaysOnTop(app.settings().petAlwaysOnTop);
        positionNearAvatar();
        stage.toFront();
        stage.requestFocus();
        // Apply CSS/layout once the transparent stage is visible, then refresh and re-anchor
        // with the final measured height. This keeps newly visible Agent rows from being
        // clipped when the first layout happened while the list was empty.
        Platform.runLater(() ->
        {
            if (!stage.isShowing())
            {
                return;
            }
            refresh();
            positionNearAvatar();
        });
    }

    /**
     * Keeps the panel anchored while the avatar is dragged.
     *
     * @param petX pet window x in DIP
     * @param petY pet window y in DIP
     */
    public void onPetMoved(double petX, double petY)
    {
        if (!stage.isShowing())
        {
            return;
        }
        positionNearAvatar();
    }

    private boolean hasOtherShowingWindow()
    {
        for (javafx.stage.Window window : javafx.stage.Window.getWindows())
        {
            if (window == stage || window == ownerStage || !window.isShowing())
            {
                continue;
            }
            // Hidden utility owners and zero-opacity helper windows are not user-visible
            // windows; counting them here prevented the panel from ever auto-hiding.
            if (window instanceof Stage other && other.getStyle() == StageStyle.UTILITY)
            {
                continue;
            }
            if (window.getOpacity() <= 0.01)
            {
                continue;
            }
            return true;
        }
        return false;
    }

    /**
     * Refreshes Agent rows from the same immutable projection used by the tray and renderer.
     */
    public void refresh()
    {
        if (!Platform.isFxApplicationThread())
        {
            Platform.runLater(this::refresh);
            return;
        }
        List<AgentSnapshot> agents = app.agentSnapshots();
        rows.getChildren().clear();
        for (AgentSnapshot agent : agents)
        {
            rows.getChildren().add(row(agent));
        }
        if (Boolean.getBoolean("roaderagent.renderer.diagnostics"))
        {
            System.out.println("[roaderagent] info rows=" + agents.size()
                    + " showing=" + stage.isShowing());
        }
        boolean isEmpty = agents.isEmpty();
        empty.setVisible(isEmpty);
        empty.setManaged(isEmpty);
        rows.setVisible(!isEmpty);
        rows.setManaged(!isEmpty);
        card.applyCss();
        card.layout();
        if (stage.isShowing())
        {
            positionNearAvatar();
        }
    }

    private HBox row(AgentSnapshot agent)
    {
        Label name = new Label(agent.displayName());
        name.setFont(Font.font("Microsoft YaHei", FontWeight.BOLD, 12));
        name.setTextFill(Color.web("#0f172a"));
        Label status = new Label(agent.panelStatusText());
        status.setFont(Font.font("Microsoft YaHei", 11));
        status.setTextFill(colorFor(agent));
        status.setWrapText(true);
        HBox box = new HBox(6, name, status);
        box.setAlignment(Pos.CENTER_LEFT);
        box.setPadding(new Insets(3, 2, 3, 2));
        return box;
    }

    private Color colorFor(AgentSnapshot agent)
    {
        if (agent.runningCount() > 0)
        {
            return Color.web("#0f766e");
        }
        if (agent.permissionPendingCount() > 0)
        {
            return Color.web("#b45309");
        }
        return colorFor(agent.status());
    }

    private Color colorFor(AgentStatus status)
    {
        return switch (status)
        {
            case EXECUTING -> Color.web("#0f766e");
            case PENDING -> Color.web("#b45309");
            case IDLE -> Color.web("#475569");
            case UNCONFIRMED -> Color.web("#64748b");
        };
    }

    private void positionNearAvatar()
    {
        if (!stage.isShowing() || applyingPosition)
        {
            return;
        }
        applyingPosition = true;
        try
        {
            AppController.AvatarBounds avatar = app.avatarBounds();
            Screen screen = Screen.getScreensForRectangle(avatar.x(), avatar.y(),
                            Math.max(1, avatar.width()), Math.max(1, avatar.height()))
                    .stream().findFirst().orElse(Screen.getPrimary());
            javafx.geometry.Rectangle2D bounds = screen.getVisualBounds();
            double desiredWidth = DEFAULT_WIDTH;
            card.applyCss();
            card.layout();
            double desiredHeight = Math.min(MAX_HEIGHT,
                    Math.max(72, card.prefHeight(desiredWidth) + BubbleGeometry.ARROW_SIZE));
            double belowReserve = Math.max(0, avatar.windowHeight() - avatar.height());
            BubbleGeometry.Placement placement = BubbleGeometry.placeCard(
                    avatar.x(), avatar.y(), avatar.width(), avatar.height(), belowReserve,
                    desiredWidth, desiredHeight,
                    bounds.getMinX(), bounds.getMinY(), bounds.getMaxX(), bounds.getMaxY());
            applyPlacement(placement);
            stage.setX(placement.x());
            stage.setY(placement.y());
        }
        finally
        {
            applyingPosition = false;
        }
    }

    private void applyPlacement(BubbleGeometry.Placement placement)
    {
        boolean arrowOnTop = placement.arrowEdge() == BubbleGeometry.ArrowEdge.TOP;
        shell.getChildren().setAll(arrowOnTop
                ? new javafx.scene.Node[]{arrowPane, card}
                : new javafx.scene.Node[]{card, arrowPane});
        double offset = Math.max(10,
                Math.min(placement.width() - 10, placement.arrowOffset()));
        arrow.setTranslateX(offset - BubbleGeometry.ARROW_SIZE);
        if (arrowOnTop)
        {
            arrow.getPoints().setAll(0.0, BubbleGeometry.ARROW_SIZE,
                    BubbleGeometry.ARROW_SIZE * 2, BubbleGeometry.ARROW_SIZE,
                    BubbleGeometry.ARROW_SIZE, 0.0);
        }
        else
        {
            arrow.getPoints().setAll(0.0, 0.0,
                    BubbleGeometry.ARROW_SIZE * 2, 0.0,
                    BubbleGeometry.ARROW_SIZE, BubbleGeometry.ARROW_SIZE);
        }
        shell.setPrefWidth(placement.width());
        shell.setPrefHeight(placement.height());
        stage.setWidth(placement.width());
        stage.setHeight(placement.height());
    }

    public boolean isShowing()
    {
        return stage.isShowing();
    }

    public void hide()
    {
        if (focusHide != null)
        {
            focusHide.stop();
        }
        boolean wasShowing = stage.isShowing();
        hadFocus = false;
        stage.hide();
        if (wasShowing)
        {
            onHidden.run();
        }
    }

    /**
     * Indicates whether the visible panel currently owns keyboard focus.
     *
     * @return true when focused
     */
    public boolean isFocused()
    {
        return stage.isShowing() && stage.isFocused();
    }

    /**
     * Applies the pet's continuous always-on-top preference to the panel as well. Without this
     * a topmost pet can open the panel behind a fullscreen foreground application.
     *
     * @param topmost true to keep the panel above normal windows
     */
    public void setAlwaysOnTop(boolean topmost)
    {
        stage.setAlwaysOnTop(topmost);
    }

    /**
     * Registers a callback invoked after the panel actually hides.
     *
     * @param callback callback
     */
    public void setOnHidden(Runnable callback)
    {
        onHidden = callback == null ? () ->
        {
        } : callback;
    }

    public Stage stage()
    {
        return stage;
    }
}
