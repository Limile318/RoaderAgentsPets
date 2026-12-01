package com.roaderagent.app;

import com.roaderagent.core.alert.AlertPriority;
import com.roaderagent.core.util.Ids;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Polygon;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.Text;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.util.Duration;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Non-focus-stealing reminder near the pet. v3.4 opens the bubble only after the final wording,
 * facts and layout are ready, so the first visible frame is complete and there is no empty role
 * area that is later replaced. The role area consumes validated logical lines directly; facts,
 * source, time and diagnostics are measured separately and only occupy space when present.
 */
public final class BubbleWindow
{
    /**
     * Bubble actions.
     */
    public interface Actions
    {
        void openPanel(ReplyDisplayContent content);

        /**
         * Opens the original Agent conversation bound to the event that produced this content.
         *
         * @param content current bubble content; only its display token is used
         */
        void view(ReplyDisplayContent content);

        void markRead(ReplyDisplayContent content);

        void collapse(ReplyDisplayContent content);

        void hidden(long token);
    }

    private static final double PADDING = 12;
    private static final double BORDER = 2;
    private static final double SECTION_GAP = 4;
    private static final double ROLE_LINE_GAP = 1;
    private static final double HORIZONTAL_SCROLLBAR = 14;
    private static final double VERTICAL_SCROLLBAR_RESERVE = 18;
    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault());

    private final WindowsDesktop windows;
    private final Actions actions;
    private final Stage stage = new Stage(StageStyle.TRANSPARENT);
    private final VBox card = new VBox(6);
    private final VBox roleBox = new VBox(ROLE_LINE_GAP);
    private final ScrollPane roleScroll = new ScrollPane(roleBox);
    private final Label factLabel = new Label();
    private final Label sourceLabel = new Label();
    private final Label diagnosticLabel = new Label();
    private final VBox body = new VBox(SECTION_GAP, roleScroll, factLabel, sourceLabel,
            diagnosticLabel);
    private final ScrollPane bodyScroll = new ScrollPane(body);
    private final FlowPane actionRow = new FlowPane(6, 4);
    private final Button viewButton;
    private final Polygon arrow = new Polygon();
    private final StackPane arrowPane = new StackPane(arrow);
    private final VBox shell = new VBox();
    private PauseTransition autoHide;
    private ReplyDisplayContent current;
    private long currentToken;
    private double lastAvatarX;
    private double lastAvatarY;
    private double lastAvatarWidth;
    private double lastAvatarHeight;
    private double lastBelowReserve;
    private boolean hasAvatarAnchor;
    private Screen lastScreen;

    public BubbleWindow(WindowsDesktop windows, Actions actions)
    {
        this.windows = windows;
        this.actions = actions;
        this.viewButton = button("查看", event -> act(actions::view));
        stage.setTitle("RoaderAgentBubble-" + Ids.random("b"));
        stage.setAlwaysOnTop(true);
        stage.setResizable(false);
        stage.initStyle(StageStyle.TRANSPARENT);

        for (Label label : List.of(factLabel, sourceLabel, diagnosticLabel))
        {
            label.setWrapText(true);
        }
        factLabel.setTextFill(Color.web("#cbd5e1"));
        factLabel.setFont(Font.font("Microsoft YaHei", 11));
        sourceLabel.setTextFill(Color.web("#94a3b8"));
        sourceLabel.setFont(Font.font("Segoe UI", 9));
        diagnosticLabel.setTextFill(Color.web("#fbbf24"));
        diagnosticLabel.setFont(Font.font("Microsoft YaHei", 10));

        roleBox.setFillWidth(false);
        roleBox.setPickOnBounds(false);
        roleBox.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        roleScroll.setFitToHeight(true);
        roleScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        roleScroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        roleScroll.setPannable(true);
        roleScroll.setStyle(transparentScrollStyle());
        roleScroll.setPadding(Insets.EMPTY);

        bodyScroll.setFitToWidth(true);
        bodyScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        bodyScroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        bodyScroll.setStyle(transparentScrollStyle());
        bodyScroll.setPadding(Insets.EMPTY);
        VBox.setVgrow(bodyScroll, Priority.ALWAYS);

        actionRow.setAlignment(Pos.CENTER_LEFT);
        actionRow.setPrefWrapLength(BubbleGeometry.BUBBLE_MAX_WIDTH - PADDING * 2);
        actionRow.getChildren().addAll(
                viewButton,
                button("查看 Agent 状态", event -> act(actions::openPanel)),
                button("已读", event ->
                {
                    act(actions::markRead);
                    hide();
                }),
                button("收起", event ->
                {
                    act(actions::collapse);
                    hide();
                }));

        card.getChildren().addAll(bodyScroll, actionRow);
        card.setPadding(new Insets(PADDING));
        card.setFillWidth(true);
        card.setStyle(normalCardStyle());

        arrowPane.setMinHeight(BubbleGeometry.ARROW_SIZE);
        arrowPane.setPrefHeight(BubbleGeometry.ARROW_SIZE);
        arrowPane.setMaxHeight(BubbleGeometry.ARROW_SIZE);
        arrowPane.setAlignment(Pos.TOP_LEFT);
        arrowPane.setPickOnBounds(false);
        arrow.setFill(Color.web("#111827"));
        arrow.setStroke(Color.web("#475569"));

        shell.setPickOnBounds(false);
        shell.getChildren().addAll(card, arrowPane);
        StackPane root = new StackPane(shell);
        root.setPickOnBounds(false);
        root.setStyle("-fx-background-color: transparent;");
        stage.setScene(new Scene(root, BubbleGeometry.BUBBLE_MAX_WIDTH, 120, Color.TRANSPARENT));
    }

    /**
     * Shows one complete display state near the avatar. All text, visibility flags and the
     * measured geometry are applied before {@code stage.show()}.
     *
     * @param content final content with validated logical lines
     * @param avatarX avatar x in DIP
     * @param avatarY avatar y in DIP
     * @param avatarWidth avatar width in DIP
     * @param avatarHeight avatar height in DIP
     * @param belowReserve count-block height to avoid when flipping below
     */
    public void show(ReplyDisplayContent content, double avatarX, double avatarY,
            double avatarWidth, double avatarHeight, double belowReserve)
    {
        current = content;
        currentToken = content.token();
        lastAvatarX = avatarX;
        lastAvatarY = avatarY;
        lastAvatarWidth = avatarWidth;
        lastAvatarHeight = avatarHeight;
        lastBelowReserve = belowReserve;
        hasAvatarAnchor = true;

        roleBox.getChildren().clear();
        for (String line : content.roleLines())
        {
            Label label = new Label(line);
            label.setFont(Font.font("Microsoft YaHei", FontWeight.BOLD, 13));
            label.setTextFill(Color.web("#f8fafc"));
            label.setWrapText(false);
            label.setTextOverrun(javafx.scene.control.OverrunStyle.CLIP);
            label.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
            label.setMaxWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
            roleBox.getChildren().add(label);
        }
        boolean hasRole = !roleBox.getChildren().isEmpty();
        roleScroll.setVisible(hasRole);
        roleScroll.setManaged(hasRole);

        setSectionText(factLabel, content.factLine());
        setSectionText(sourceLabel, content.sourceLine());
        setSectionText(diagnosticLabel, content.diagnostic());
        viewButton.setVisible(content.viewAvailable());
        viewButton.setManaged(content.viewAvailable());
        AppIcons.apply(stage);

        card.setStyle(content.priority() == AlertPriority.HIGH ? highCardStyle()
                : normalCardStyle());
        // The transparent stage is created with a provisional scene size. Keep it invisible
        // until the measured geometry is applied, so the first painted frame is already final.
        stage.setOpacity(0.0);
        layoutAndPlace();
        if (stage.getScene() != null && stage.getScene().getRoot() != null)
        {
            stage.getScene().getRoot().applyCss();
            stage.getScene().getRoot().layout();
        }
        stage.show();
        stage.toFront();
        windows.applyNoActivate(stage);
        windows.raiseNoActivateTopmost(stage);
        // Re-apply the measured geometry after the peer exists. This prevents a first frame at
        // the provisional scene size before the final content-driven size is committed.
        layoutAndPlace();
        Platform.runLater(() ->
        {
            if (stage.isShowing())
            {
                stage.setOpacity(1.0);
            }
        });
        if (autoHide != null)
        {
            autoHide.stop();
            autoHide = null;
        }
        if (content.priority() != AlertPriority.HIGH)
        {
            autoHide = new PauseTransition(Duration.seconds(8));
            autoHide.setOnFinished(event ->
            {
                ReplyDisplayContent shown = current;
                long token = currentToken;
                hide();
                if (shown != null)
                {
                    actions.collapse(shown);
                }
            });
            autoHide.play();
        }
    }

    /**
     * Updates only the safe diagnostic area of the current token. Words, facts, time, actions
     * and the auto-hide timer are untouched.
     *
     * @param token display token
     * @param text safe diagnostic text, blank hides the area
     * @return true when the bubble still shows this token
     */
    public boolean updateDiagnostic(long token, String text)
    {
        if (current == null || token != currentToken || !stage.isShowing())
        {
            return false;
        }
        setSectionText(diagnosticLabel, text);
        current = new ReplyDisplayContent(current.token(), current.eventKey(),
                current.priority(), current.agentLabel(), current.roleLines(),
                current.factLine(), current.sourceLine(), text, current.createdAt(),
                current.viewAvailable());
        layoutAndPlace();
        return true;
    }

    /**
     * Shows a short safe hint in the diagnostic area of the current token. Used when the view
     * action cannot verify the original conversation; wording, facts and the auto-hide timer
     * stay untouched.
     *
     * @param token display token
     * @param text short hint
     * @return true when the bubble still shows this token
     */
    public boolean showViewHint(long token, String text)
    {
        return updateDiagnostic(token, text);
    }

    /**
     * Repositions and re-measures a visible bubble when the avatar moves, the monitor or DPI
     * changes, or the count block grows. The wording and auto-hide timer stay untouched.
     *
     * @param avatarX avatar x in DIP
     * @param avatarY avatar y in DIP
     * @param avatarWidth avatar width in DIP
     * @param avatarHeight avatar height in DIP
     * @param belowReserve count-block height below the avatar
     */
    public void onAvatarMoved(double avatarX, double avatarY, double avatarWidth,
            double avatarHeight, double belowReserve)
    {
        if (!stage.isShowing())
        {
            return;
        }
        Screen target = screenFor(avatarX, avatarY, avatarWidth, avatarHeight);
        boolean screenChanged = lastScreen != null && !lastScreen.equals(target);
        lastAvatarX = avatarX;
        lastAvatarY = avatarY;
        lastAvatarWidth = avatarWidth;
        lastAvatarHeight = avatarHeight;
        lastBelowReserve = belowReserve;
        hasAvatarAnchor = true;
        if (screenChanged)
        {
            layoutAndPlace();
        }
        else
        {
            positionOnly();
        }
    }

    private void positionOnly()
    {
        Screen screen = screenFor(lastAvatarX, lastAvatarY, lastAvatarWidth, lastAvatarHeight);
        javafx.geometry.Rectangle2D bounds = screen.getVisualBounds();
        BubbleGeometry.Placement placement = BubbleGeometry.placeBubble(lastAvatarX,
                lastAvatarY, lastAvatarWidth, lastAvatarHeight, stage.getWidth(),
                stage.getHeight(), lastBelowReserve, bounds.getMinX(), bounds.getMinY(),
                bounds.getMaxX(), bounds.getMaxY());
        applyPlacement(placement);
        stage.setX(placement.x());
        stage.setY(placement.y());
    }

    /**
     * Returns the current display token, or 0 when hidden.
     *
     * @return current token
     */
    public long currentToken()
    {
        return stage.isShowing() ? currentToken : 0;
    }

    private void layoutAndPlace()
    {
        double horizontalPadding = PADDING * 2 + BORDER;
        Screen screen = screenFor(lastAvatarX, lastAvatarY, lastAvatarWidth, lastAvatarHeight);
        lastScreen = screen;
        javafx.geometry.Rectangle2D bounds = screen.getVisualBounds();
        double availableWidth = bounds.getWidth() - BubbleGeometry.EDGE_MARGIN * 2;
        double availableHeight = bounds.getHeight() - BubbleGeometry.EDGE_MARGIN * 2;

        // Measure natural widths from text probes and let each wrapping section compute its
        // height at the final content width. The visible window is resized only once, below.
        card.applyCss();
        card.layout();

        double roleWidth = 0;
        double roleHeight = 0;
        for (javafx.scene.Node node : roleBox.getChildren())
        {
            if (node instanceof Label label)
            {
                Text probe = new Text(label.getText());
                probe.setFont(label.getFont());
                roleWidth = Math.max(roleWidth, probe.getLayoutBounds().getWidth());
                roleHeight += label.getHeight() > 0 ? label.getHeight()
                        : probe.getLayoutBounds().getHeight();
            }
        }
        if (!roleBox.getChildren().isEmpty())
        {
            roleHeight += ROLE_LINE_GAP * (roleBox.getChildren().size() - 1);
        }
        double actionsWidth = naturalWidth(actionRow);
        double otherWidth = Math.max(actionsWidth, Math.max(naturalWidth(factLabel),
                Math.max(naturalWidth(sourceLabel), naturalWidth(diagnosticLabel))));
        double width = BubbleGeometry.bubbleWidth(
                roleWidth + horizontalPadding + VERTICAL_SCROLLBAR_RESERVE + 2,
                otherWidth + horizontalPadding + VERTICAL_SCROLLBAR_RESERVE, availableWidth);
        MeasuredLayout measured = measure(width, roleWidth, roleHeight, horizontalPadding,
                availableHeight);

        card.setPrefWidth(width);
        card.setMinWidth(width);
        card.setMaxWidth(width);
        stage.setWidth(width);
        bodyScroll.setPrefViewportHeight(Math.min(measured.bodyHeight(), measured.bodyBudget()));
        bodyScroll.setMinHeight(Math.min(measured.bodyHeight(), measured.bodyBudget()));
        bodyScroll.setMaxHeight(measured.bodyBudget());

        BubbleGeometry.Placement placement = BubbleGeometry.placeBubble(lastAvatarX,
                lastAvatarY, lastAvatarWidth, lastAvatarHeight, width, measured.height(),
                lastBelowReserve, bounds.getMinX(), bounds.getMinY(), bounds.getMaxX(),
                bounds.getMaxY());
        applyPlacement(placement);
        stage.setX(placement.x());
        stage.setY(placement.y());
    }

    private MeasuredLayout measure(double width, double roleWidth, double roleHeight,
            double horizontalPadding, double availableHeight)
    {
        double contentWidth = Math.max(1, width - horizontalPadding);
        // Always keep a right gutter for the vertical scrollbar. JavaFX may add the scrollbar
        // only after a later layout pass (fractional text height), so a conditional reservation
        // still allowed it to paint over the last character occasionally.
        double bodyWidth = Math.max(1, contentWidth - VERTICAL_SCROLLBAR_RESERVE);
        roleScroll.setPrefViewportWidth(bodyWidth);
        for (Label label : List.of(factLabel, sourceLabel, diagnosticLabel))
        {
            label.setPrefWidth(bodyWidth);
            label.setMaxWidth(bodyWidth);
        }
        actionRow.setPrefWrapLength(bodyWidth);
        actionRow.setMaxWidth(bodyWidth);
        card.setPrefWidth(width);
        card.applyCss();
        card.layout();

        boolean roleNeedsScrollbar = roleWidth > bodyWidth + 0.5;
        roleScroll.setHbarPolicy(roleNeedsScrollbar
                ? ScrollPane.ScrollBarPolicy.AS_NEEDED : ScrollPane.ScrollBarPolicy.NEVER);
        double roleAreaHeight = roleHeight + (roleNeedsScrollbar ? HORIZONTAL_SCROLLBAR : 0);
        roleScroll.setPrefViewportHeight(roleAreaHeight);
        roleScroll.setMinHeight(roleAreaHeight);
        roleScroll.setMaxHeight(roleAreaHeight);
        roleScroll.setPrefHeight(roleAreaHeight);

        double factHeight = factLabel.isVisible() ? factLabel.prefHeight(bodyWidth) : 0;
        double sourceHeight = sourceLabel.isVisible()
                ? sourceLabel.prefHeight(bodyWidth) : 0;
        double diagnosticHeight = diagnosticLabel.isVisible()
                ? diagnosticLabel.prefHeight(bodyWidth) : 0;
        double actionsHeight = actionRow.prefHeight(bodyWidth);
        double bodyHeight = roleAreaHeight;
        if (factLabel.isVisible())
        {
            bodyHeight += SECTION_GAP + factHeight;
        }
        if (sourceLabel.isVisible())
        {
            bodyHeight += SECTION_GAP + sourceHeight;
        }
        if (diagnosticLabel.isVisible())
        {
            bodyHeight += SECTION_GAP + diagnosticHeight;
        }
        double sections = bodyHeight + actionsHeight + (bodyHeight > 0 ? 6 : 0);
        double height = BubbleGeometry.bubbleHeight(sections, PADDING * 2 + BORDER,
                availableHeight);
        double bodyBudget = Math.max(roleAreaHeight,
                height - PADDING * 2 - BORDER - BubbleGeometry.ARROW_SIZE - actionsHeight - 6);
        boolean needsVerticalBar = bodyHeight > bodyBudget + 0.5;
        return new MeasuredLayout(contentWidth, bodyWidth, roleAreaHeight, bodyHeight,
                height, bodyBudget, needsVerticalBar, roleNeedsScrollbar);
    }

    private record MeasuredLayout(double contentWidth, double bodyWidth, double roleAreaHeight,
            double bodyHeight, double height, double bodyBudget, boolean needsVerticalBar,
            boolean roleNeedsScrollbar)
    {
    }

    private Screen screenFor(double avatarX, double avatarY, double avatarWidth,
            double avatarHeight)
    {
        return Screen.getScreensForRectangle(avatarX, avatarY,
                        Math.max(1, avatarWidth), Math.max(1, avatarHeight))
                .stream().findFirst().orElse(Screen.getPrimary());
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

    private double naturalWidth(javafx.scene.Node node)
    {
        if (!node.isVisible())
        {
            return 0;
        }
        if (node instanceof Label label)
        {
            Text probe = new Text(label.getText());
            probe.setFont(label.getFont());
            return probe.getLayoutBounds().getWidth();
        }
        return node.prefWidth(-1);
    }

    private void setSectionText(Label label, String text)
    {
        boolean visible = text != null && !text.isBlank();
        label.setText(visible ? text : "");
        label.setVisible(visible);
        label.setManaged(visible);
    }

    private void act(java.util.function.Consumer<ReplyDisplayContent> action)
    {
        if (current != null)
        {
            action.accept(current);
        }
    }

    private Button button(String text, javafx.event.EventHandler<javafx.event.ActionEvent> handler)
    {
        Button button = new Button(text);
        button.setStyle("-fx-background-color: rgba(59, 130, 246, 0.25); -fx-text-fill: #e2e8f0;"
                + " -fx-background-radius: 7; -fx-font-size: 10;");
        button.setOnAction(handler);
        return button;
    }

    private String normalCardStyle()
    {
        return "-fx-background-color: rgba(17, 24, 39, 0.97);"
                + " -fx-background-radius: 12; -fx-border-radius: 12;"
                + " -fx-border-color: rgba(148, 163, 184, 0.35); -fx-border-width: 1;";
    }

    private String highCardStyle()
    {
        return "-fx-background-color: rgba(17, 24, 39, 0.97);"
                + " -fx-background-radius: 12; -fx-border-radius: 12;"
                + " -fx-border-color: rgba(245, 158, 11, 0.9); -fx-border-width: 2;";
    }

    private String transparentScrollStyle()
    {
        return "-fx-background-color: transparent; -fx-background: transparent;"
                + " -fx-padding: 0;";
    }

    /**
     * Applies the same effective native level as the avatar and count window. The bubble must
     * lower when the shared temporary elevation expires and stay elevated only while the user's
     * continuous preference is on.
     *
     * @param topmost true for the topmost band
     */
    public void setTopmost(boolean topmost)
    {
        stage.setAlwaysOnTop(topmost);
        if (stage.isShowing())
        {
            windows.setNoActivateTopmost(stage, topmost);
        }
    }

    /**
     * Hides the bubble and rejects later diagnostic updates for the old token.
     */
    public void hide()
    {
        long token = currentToken;
        if (autoHide != null)
        {
            autoHide.stop();
            autoHide = null;
        }
        currentToken = 0;
        current = null;
        stage.hide();
        if (token != 0)
        {
            actions.hidden(token);
        }
    }

    /**
     * Returns whether the bubble is visible.
     *
     * @return true when visible
     */
    public boolean isVisible()
    {
        return stage.isShowing();
    }

    /**
     * Returns the current content for local acceptance diagnostics.
     *
     * @return content or null
     */
    public ReplyDisplayContent currentContent()
    {
        return current;
    }

    /**
     * Returns the formatted display time used in the source line.
     *
     * @param instant event time
     * @return HH:mm
     */
    public static String timeText(Instant instant)
    {
        return TIME_FORMAT.format(instant == null ? Instant.now() : instant);
    }

    /**
     * Builds role lines for a diagnostic preview without JavaFX.
     *
     * @param text wrapped text
     * @return non-empty lines
     */
    public static List<String> splitLines(String text)
    {
        List<String> lines = new ArrayList<>();
        if (text == null || text.isBlank())
        {
            return lines;
        }
        for (String line : text.split("\n", -1))
        {
            if (!line.isEmpty())
            {
                lines.add(line);
            }
        }
        return lines;
    }
}
