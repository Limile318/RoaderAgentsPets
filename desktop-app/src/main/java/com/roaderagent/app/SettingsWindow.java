package com.roaderagent.app;

import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.AgentSnapshot;
import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.model.ModelEntry;
import com.roaderagent.core.model.ModelImportReport;
import com.roaderagent.core.role.RoleCard;
import com.roaderagent.core.role.RoleCardParseResult;
import com.roaderagent.core.role.RoleEventCategory;
import com.roaderagent.core.settings.AppSettings;
import com.roaderagent.core.settings.ConnectorConfig;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Separator;
import javafx.scene.control.Spinner;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Independent compact settings window. It is opened only from an explicit tray or information
 * window action, reuses one instance, and sits at the normal window level. Model import,
 * connectors, role cards, reminders and the pet model service live here.
 */
public final class SettingsWindow
{
    private final AppController app;
    private final Stage stage = new Stage();
    private final Label codexStatus = new Label();
    private final Label claudeStatus = new Label();
    private final Label openCodeStatus = new Label();
    private final Label connectorDiagnostics = new Label();
    private final TextField codexScopes = new TextField();
    private final TextField claudeScopes = new TextField();
    private final CheckBox claudeStatusLineBox =
            new CheckBox("同时添加状态栏观察（若已有状态栏则保留原配置）");
    private final TextField openCodeEndpoint = new TextField();
    private final PasswordField openCodePassword = new PasswordField();
    private final CheckBox dndBox = new CheckBox("免打扰（默认静默，仅显式例外可弹出）");
    private final CheckBox fullscreenBox = new CheckBox("全屏时只记录");
    private final CheckBox progressBox = new CheckBox("允许关键进度气泡");
    private final CheckBox petAlwaysOnTopBox =
            new CheckBox("桌宠始终置顶（即时生效；普通、最大化与无边框全屏保持最上层）");
    private final CheckBox permissionDndBox = new CheckBox("权限请求");
    private final CheckBox questionDndBox = new CheckBox("等待回答");
    private final CheckBox finishedDndBox = new CheckBox("本轮结束");
    private final CheckBox errorDndBox = new CheckBox("来源错误");
    private final CheckBox progressDndBox = new CheckBox("关键进度");
    private final Spinner<Integer> retentionSpinner = new Spinner<>(1, 365, 14);
    private final CheckBox contextThresholdBox = new CheckBox("上下文阈值提醒（默认关闭）");
    private final Spinner<Integer> contextThreshold = new Spinner<>(1, 100, 80);
    private final CheckBox quotaThresholdBox = new CheckBox("额度阈值提醒（默认关闭）");
    private final Spinner<Integer> quotaThreshold = new Spinner<>(1, 100, 80);
    private final Label latencyLabel = new Label();
    private final TextArea roleInput = new TextArea();
    private final TextArea rolePreview = new TextArea();
    private final Label roleStatus = new Label();
    private final ComboBox<String> modelChoice = new ComboBox<>();
    private final java.util.Map<String, ModelEntry> roleModelLabelEntries =
            new java.util.LinkedHashMap<>();
    private final ComboBox<Integer> petSizeChoice = new ComboBox<>();
    private final ComboBox<String> avatarChoice = new ComboBox<>();
    private final java.util.Map<String, ModelEntry> avatarLabelEntries =
            new java.util.LinkedHashMap<>();
    private final ImageView appearancePreview = new ImageView();
    private final Label appearanceStatus = new Label();
    private final ListView<String> modelList = new ListView<>();
    private final Label modelReport = new Label();
    private final Label modelDetail = new Label();
    private final ImageView modelPreview = new ImageView();
    private final ComboBox<Integer> previewPage = new ComboBox<>();
    private final Label previewPageLabel = new Label("静态贴图预览");
    private final CheckBox modelEnabledBox = new CheckBox("启用桌宠模型台词（默认关闭）");
    private final TextField modelEndpoint = new TextField();
    private final TextField modelId = new TextField();
    private final PasswordField modelKey = new PasswordField();
    private final Label modelReplyStatus = new Label();
    private final Label replyTestStatus = new Label();
    private final Label replyConnectionStatus = new Label();
    private final CheckBox testModeBox = new CheckBox("测试模式（只显示固定的安全处理类别）");
    private final CheckBox enhancementBox = new CheckBox("按事件生成更具体的台词（默认关闭）");
    private final Label enhancementStatus = new Label();
    private final Spinner<Integer> replyCharsSpinner = new Spinner<>(1, 20, 10);
    private final Spinner<Integer> replyLinesSpinner = new Spinner<>(1, 10, 2);
    private final TextArea replyFilterInput = new TextArea();
    private final Label replyFilterStatus = new Label();
    private final TextArea diagnosticsArea = new TextArea();
    private final CheckBox startupBox =
            new CheckBox("开机自启动（当前 Windows 用户，登录后静默进入托盘）");
    private final Label startupStatus = new Label();
    private final Button startupRepair = new Button("修复启动入口");
    private final Button startupRefresh = new Button("重新读取状态");

    private ModelEntry selectedModel;
    private RoleCard previewCard;
    private boolean updating;
    private boolean replyFilterDirty;

    public SettingsWindow(AppController app)
    {
        this.app = app;
        stage.setTitle("RoaderAgent 设置");
        AppIcons.apply(stage);
        stage.setWidth(900);
        stage.setHeight(720);
        stage.setMinWidth(780);
        stage.setMinHeight(560);
        stage.setAlwaysOnTop(false);
        stage.setOnCloseRequest(event ->
        {
            event.consume();
            stage.hide();
        });
        stage.focusedProperty().addListener((observable, previous, focused) ->
        {
            if (focused && !updating)
            {
                refreshStartupStatus();
            }
        });

        TabPane tabs = new TabPane();
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.getTabs().addAll(
                new Tab("外观", buildAppearanceTab()),
                new Tab("接入", buildConnectorsTab()),
                new Tab("提醒", buildAlertsTab()),
                new Tab("角色卡", buildRoleTab()),
                new Tab("模型", buildModelsTab()),
                new Tab("模型服务", buildModelServiceTab()),
                new Tab("AI 模型回复优化", buildReplyOptimizationTab()),
                new Tab("启动", buildStartupTab()),
                new Tab("诊断", buildDiagnosticsTab()));
        Scene scene = new Scene(tabs);
        stage.setScene(scene);
        roleInput.setText(app.roleSampleText());
        refresh();
    }

    /**
     * Shows and focuses the single settings instance.
     */
    public void show()
    {
        refresh();
        stage.show();
        stage.toFront();
        refreshStartupStatus();
    }

    public Stage stage()
    {
        return stage;
    }

    public boolean isShowing()
    {
        return stage.isShowing();
    }

    public void hide()
    {
        stage.hide();
    }

    private static final String BUILTIN_PIXEL_AVATAR_LABEL = "内置像素头像（默认）";

    /**
     * Indicates whether a combo value selects the built-in pixel avatar. The four bundled
     * dynamic avatars also start with "内置", so a prefix test would wrongly bind the default
     * pixel avatar instead of the selected animation.
     *
     * @param value combo label
     * @return true only for the exact built-in pixel label
     */
    static boolean isBuiltinPixelAvatarLabel(String value)
    {
        return BUILTIN_PIXEL_AVATAR_LABEL.equals(value);
    }

    private VBox buildAppearanceTab()
    {
        petSizeChoice.setItems(FXCollections.observableArrayList(40, 48, 56, 72));
        petSizeChoice.setPrefWidth(100);
        petSizeChoice.setOnAction(event ->
        {
            Integer size = petSizeChoice.getValue();
            if (!updating && size != null)
            {
                app.setPetSizeDip(size);
            }
        });
        avatarChoice.setPrefWidth(360);
        avatarChoice.setOnAction(event ->
        {
            if (updating)
            {
                return;
            }
            String value = avatarChoice.getValue();
            if (value == null)
            {
                return;
            }
            if (isBuiltinPixelAvatarLabel(value))
            {
                app.bindBuiltinAvatar();
            }
            else
            {
                ModelEntry selected = avatarLabelEntries.get(value);
                if (selected != null)
                {
                    app.bindModel(selected.key);
                }
            }
            refresh();
        });
        appearancePreview.setFitWidth(160);
        appearancePreview.setFitHeight(160);
        appearancePreview.setPreserveRatio(true);
        appearancePreview.setSmooth(false);
        appearanceStatus.setWrapText(true);
        appearanceStatus.setTextFill(javafx.scene.paint.Color.web("#475569"));

        Button importJson = new Button("导入头像清单 JSON…");
        importJson.setOnAction(event -> importAvatarManifest());
        Button importDirectory = new Button("导入头像目录…");
        importDirectory.setOnAction(event -> importModels(false));
        Button openModels = new Button("查看模型库详情");
        openModels.setOnAction(event ->
        {
            // The model tab carries the full per-action diagnostics.
            if (stage.getScene() != null && stage.getScene().getRoot() instanceof TabPane tabs)
            {
                tabs.getTabs().stream()
                        .filter(tab -> "模型".equals(tab.getText()))
                        .findFirst()
                        .ifPresent(tab -> tabs.getSelectionModel().select(tab));
            }
        });

        HBox sizeRow = new HBox(8, new Label("头像尺寸（DIP）："), petSizeChoice,
                new Label("默认 48；最大 72；透明区域可穿透，徽标在框内"));
        HBox avatarRow = new HBox(8, new Label("当前头像："), avatarChoice);
        HBox importRow = new HBox(8, importJson, importDirectory, openModels);
        HBox previewRow = new HBox(14, appearancePreview, new VBox(6, appearanceStatus));
        VBox box = new VBox(12,
                new Label("外观只改变像素头像与窗口尺寸，角色卡口吻和提醒规则保持独立。"),
                sizeRow,
                avatarRow,
                importRow,
                previewRow,
                new Label("导入将清单与 PNG 复制到当前用户受管模型目录；"
                        + "莱伊样例仅用于本机开发验收，公开发布包使用有分发权的内置像素头像。"),
                new Label("窗口平时为普通层级；只有主进程授权的可信提醒会短时无激活抬层。"));
        box.setPadding(new Insets(14));
        ScrollPane scroll = new ScrollPane(box);
        scroll.setFitToWidth(true);
        return new VBox(scroll);
    }

    private VBox buildConnectorsTab()
    {
        codexStatus.setWrapText(true);
        claudeStatus.setWrapText(true);
        openCodeStatus.setWrapText(true);
        connectorDiagnostics.setWrapText(true);
        connectorDiagnostics.setTextFill(javafx.scene.paint.Color.web("#475569"));
        Button enableCodex = new Button("启用 Codex CLI 接入…");
        enableCodex.setOnAction(event -> confirmEnable(true));
        Button enableClaude = new Button("启用 Claude Code 接入…");
        enableClaude.setOnAction(event -> confirmEnable(false));
        Button disableCodex = new Button("撤销 Codex 接入");
        disableCodex.setOnAction(event -> disable("codex"));
        Button disableClaude = new Button("撤销 Claude 接入");
        disableClaude.setOnAction(event -> disable("claude"));
        Button check = new Button("重新检查连接");
        check.setOnAction(event ->
        {
            app.refreshConnectorStatus();
            refresh();
        });
        Button applyCodexScopes = new Button("应用 Codex 工作区");
        applyCodexScopes.setOnAction(event -> applyScopes("codex", codexScopes.getText()));
        Button applyClaudeScopes = new Button("应用 Claude 工作区");
        applyClaudeScopes.setOnAction(event -> applyScopes("claude", claudeScopes.getText()));

        openCodeEndpoint.setPromptText("留空用 opencode service status 发现，或填 http://127.0.0.1:<port>");
        openCodePassword.setPromptText("用户授予的本机服务口令（DPAPI 保存）");
        Button bindOpenCode = new Button("绑定端点与口令");
        bindOpenCode.setOnAction(event ->
        {
            openCodeStatus.setText(app.enableOpenCode(openCodeEndpoint.getText(),
                    openCodePassword.getText()));
            openCodePassword.clear();
            refresh();
        });
        Button disableOpenCode = new Button("撤销 OpenCode 授权");
        disableOpenCode.setOnAction(event ->
        {
            openCodeStatus.setText(app.disableOpenCode());
            refresh();
        });

        VBox box = new VBox(10,
                new Label("接入必须由你显式启用；撤销只移除带 RoaderAgent 标记的条目。"),
                connectorDiagnostics,
                codexStatus,
                new HBox(8, new Label("Codex 工作区："), codexScopes, applyCodexScopes),
                new HBox(8, enableCodex, disableCodex),
                new Separator(),
                claudeStatus,
                new HBox(8, new Label("Claude 工作区："), claudeScopes, applyClaudeScopes),
                claudeStatusLineBox,
                new HBox(8, enableClaude, disableClaude),
                new Separator(),
                new Label("OpenCode 本机服务（仅回环端点，只读）"),
                openCodeStatus,
                new HBox(8, new Label("端点："), openCodeEndpoint),
                new HBox(8, new Label("口令："), openCodePassword, bindOpenCode, disableOpenCode),
                check,
                new Label("工作区留空表示全部；多个路径用分号分隔。Codex 仍需在原 CLI 的 /hooks "
                        + "中信任新增或变更条目。"));
        box.setPadding(new Insets(14));
        ScrollPane scroll = new ScrollPane(box);
        scroll.setFitToWidth(true);
        return new VBox(scroll);
    }

    private VBox buildAlertsTab()
    {
        dndBox.setOnAction(event -> updateFlag(() -> app.settings().dndEnabled = dndBox.isSelected()));
        fullscreenBox.setText("无边框全屏提醒已启用（不再按全屏几何自动抑制）");
        fullscreenBox.setSelected(false);
        fullscreenBox.setDisable(true);
        fullscreenBox.setOnAction(event -> updateFlag(() ->
                app.settings().suppressInFullscreen = false));
        progressBox.setOnAction(event ->
                updateFlag(() -> app.settings().progressAlerts = progressBox.isSelected()));
        petAlwaysOnTopBox.setOnAction(event ->
        {
            if (!updating)
            {
                app.setPetAlwaysOnTop(petAlwaysOnTopBox.isSelected());
            }
        });
        permissionDndBox.setOnAction(event -> saveDndClasses());
        questionDndBox.setOnAction(event -> saveDndClasses());
        finishedDndBox.setOnAction(event -> saveDndClasses());
        errorDndBox.setOnAction(event -> saveDndClasses());
        progressDndBox.setOnAction(event -> saveDndClasses());
        retentionSpinner.valueProperty().addListener((observable, previous, current) ->
        {
            if (!updating)
            {
                app.settings().retentionDays = current;
                app.saveSettings();
            }
        });
        contextThresholdBox.setOnAction(event -> updateThresholds());
        quotaThresholdBox.setOnAction(event -> updateThresholds());
        contextThreshold.valueProperty().addListener((observable, previous, current) ->
        {
            if (!updating)
            {
                app.settings().contextThresholdPercent = current;
                app.saveSettings();
                app.resetThresholdBaselines();
            }
        });
        quotaThreshold.valueProperty().addListener((observable, previous, current) ->
        {
            if (!updating)
            {
                app.settings().quotaThresholdPercent = current;
                app.saveSettings();
                app.resetThresholdBaselines();
            }
        });
        Button clear = new Button("清除近期记录（保留未处理请求）");
        clear.setOnAction(event ->
        {
            javafx.scene.control.Alert confirm = new javafx.scene.control.Alert(
                    javafx.scene.control.Alert.AlertType.CONFIRMATION,
                    "清除近期事件与已结束请求；未处理请求会保留。继续？");
            confirm.showAndWait().ifPresent(result ->
            {
                if (result == javafx.scene.control.ButtonType.OK)
                {
                    app.clearHistory();
                }
            });
        });
        VBox dnd = new VBox(6,
                new Label("免打扰精细规则（全屏优先；事件始终本地记录并保留 Agent 待处理标记）"),
                dndBox,
                new Label("免打扰时仍可弹出的事件类："),
                new HBox(10, permissionDndBox, questionDndBox, finishedDndBox, errorDndBox,
                        progressDndBox));
        VBox thresholds = new VBox(6,
                new Label("可信指标阈值（首个快照仅建立基线；未知指标不告警）"),
                new HBox(8, contextThresholdBox, new Label("上下文达到"), contextThreshold,
                        new Label("%")),
                new HBox(8, quotaThresholdBox, new Label("额度已用达到"), quotaThreshold,
                        new Label("%")),
                new Label("上下文按会话、指标和阈值去重；额度按来源账户、指标、阈值和窗口去重。"));
        VBox general = new VBox(6,
                fullscreenBox,
                progressBox,
                petAlwaysOnTopBox,
                new HBox(8, new Label("保留近期记录天数："), retentionSpinner),
                clear,
                latencyLabel,
                new Label("冷却提示：延迟为本地链路统计，来源生成和模型生成耗时单独计量。"));
        VBox box = new VBox(14, dnd, new Separator(), thresholds, new Separator(), general);
        box.setPadding(new Insets(14));
        ScrollPane scroll = new ScrollPane(box);
        scroll.setFitToWidth(true);
        return new VBox(scroll);
    }

    private void saveDndClasses()
    {
        Set<String> classes = new LinkedHashSet<>();
        if (permissionDndBox.isSelected())
        {
            classes.add(EventKind.PERMISSION_REQUEST.name());
        }
        if (questionDndBox.isSelected())
        {
            classes.add(EventKind.USER_QUESTION.name());
        }
        if (finishedDndBox.isSelected())
        {
            classes.add(EventKind.TURN_STOPPED.name());
        }
        if (errorDndBox.isSelected())
        {
            classes.add(EventKind.ERROR.name());
        }
        if (progressDndBox.isSelected())
        {
            classes.add(EventKind.PROGRESS.name());
        }
        app.settings().dndAllowedEventClasses = new ArrayList<>(classes);
        app.settings().allowPermissionInDnd = permissionDndBox.isSelected()
                || questionDndBox.isSelected();
        app.saveSettings();
        app.refresh();
    }

    private void updateThresholds()
    {
        app.settings().contextThresholdEnabled = contextThresholdBox.isSelected();
        app.settings().quotaThresholdEnabled = quotaThresholdBox.isSelected();
        app.settings().contextThresholdPercent = contextThreshold.getValue();
        app.settings().quotaThresholdPercent = quotaThreshold.getValue();
        app.saveSettings();
        app.resetThresholdBaselines();
    }

    private VBox buildRoleTab()
    {
        roleInput.setPrefRowCount(14);
        roleInput.setWrapText(false);
        rolePreview.setEditable(false);
        rolePreview.setPrefRowCount(12);
        rolePreview.setWrapText(true);
        roleStatus.setWrapText(true);
        Button parse = new Button("解析并预览");
        parse.setOnAction(event -> parseRole(false));
        Button importButton = new Button("导入 Markdown / JSON / 文本…");
        importButton.setOnAction(event -> importRole());
        Button save = new Button("保存并启用");
        save.setOnAction(event -> parseRole(true));
        Button reset = new Button("载入内置模板");
        reset.setOnAction(event ->
        {
            roleInput.setText(app.roleSampleText());
            roleStatus.setText("已载入模板；保存后才会启用。");
        });
        HBox actions = new HBox(8, parse, importButton, save, reset);
        modelChoice.setPrefWidth(360);
        Button bind = new Button("绑定所选模型（只换视觉）");
        bind.setOnAction(event ->
        {
            ModelEntry selected = roleModelLabelEntries.get(modelChoice.getValue());
            if (selected != null)
            {
                app.bindModel(selected.key);
            }
        });
        HBox bindRow = new HBox(8, new Label("视觉模型："), modelChoice, bind);
        bindRow.setAlignment(Pos.CENTER_LEFT);
        VBox box = new VBox(8,
                new Label("角色卡只改变台词，不改变事件事实、权限摘要或操作入口。"),
                roleInput, actions, roleStatus,
                new Label("四类固定事件预览（事实区固定，来自结构化事件）"),
                rolePreview, bindRow);
        box.setPadding(new Insets(12));
        VBox.setVgrow(rolePreview, Priority.ALWAYS);
        return box;
    }

    private VBox buildModelsTab()
    {
        modelReport.setWrapText(true);
        modelDetail.setWrapText(true);
        modelPreview.setFitWidth(200);
        modelPreview.setFitHeight(230);
        modelPreview.setPreserveRatio(true);
        modelList.setPrefWidth(440);
        modelList.getSelectionModel().selectedIndexProperty().addListener(
                (observable, previous, current) -> selectModel(current.intValue()));
        previewPage.setPrefWidth(160);
        previewPage.setOnAction(event -> showPreviewPage());
        Button importDirectory = new Button("导入模型目录…");
        importDirectory.setOnAction(event -> importModels(false));
        Button importZip = new Button("导入模型 ZIP…");
        importZip.setOnAction(event -> importModels(true));
        Button bind = new Button("绑定到当前角色");
        bind.setOnAction(event ->
        {
            if (selectedModel != null && selectedModel.key != null)
            {
                app.bindModel(selectedModel.key);
                modelDetail.setText(modelDetail.getText() + "\n已绑定；角色口吻保持不变。");
            }
        });
        HBox actions = new HBox(8, importDirectory, importZip, bind);
        VBox previewBox = new VBox(6, modelPreview, previewPageLabel,
                new HBox(6, new Label("贴图页："), previewPage));
        HBox previewRow = new HBox(12, previewBox, new VBox(6, modelDetail));
        VBox box = new VBox(8,
                new Label("逐帧包：根级 roader-model.json + 透明 PNG 序列或精灵图集。"
                        + "旧 ArkPets/Spine 3.8 包仅做静态贴图预览。"),
                new Label("内置原创角色随渲染 jar 分发；第三方素材只走用户自备导入，"
                        + "请自行确认再分发授权。坏动作按皮肤/动作单独报告。"),
                actions, modelReport, new Separator(), new HBox(12, modelList, previewRow));
        box.setPadding(new Insets(12));
        HBox.setHgrow(modelList, Priority.ALWAYS);
        return box;
    }

    private VBox buildModelServiceTab()
    {
        modelReplyStatus.setWrapText(true);
        modelEndpoint.setPromptText("https://api.example.com/chat/completions");
        modelId.setPromptText("模型标识");
        modelKey.setPromptText("新 Key（留空表示保留现有 Key）");
        Button saveModel = new Button("保存模型设置");
        saveModel.setOnAction(event ->
        {
            modelReplyStatus.setText(app.saveModelReply(modelEnabledBox.isSelected(),
                    modelEndpoint.getText(), modelId.getText(), modelKey.getText()));
            modelKey.clear();
            refresh();
        });
        Button testModel = new Button("连接测试");
        testModel.setOnAction(event ->
        {
            Button source = (Button) event.getSource();
            source.setDisable(true);
            modelReplyStatus.setText("连接测试中…");
            app.testModelReplyAsync(modelEndpoint.getText(), modelId.getText(),
                    modelKey.getText(), status -> Platform.runLater(() ->
                    {
                        modelReplyStatus.setText(status);
                        source.setDisable(false);
                        refreshReplyStatus();
                    }));
        });
        Button deleteKey = new Button("删除 Key 并关闭");
        deleteKey.setOnAction(event ->
        {
            modelReplyStatus.setText(app.deleteModelReplyKey());
            refresh();
        });
        VBox box = new VBox(8,
                new Label("桌宠模型台词（事实与徽标始终由本地事件决定）"),
                modelReplyStatus,
                modelEnabledBox,
                new HBox(8, new Label("HTTPS 端点："), modelEndpoint),
                new HBox(8, new Label("模型："), modelId),
                new HBox(8, new Label("Key："), modelKey),
                new HBox(8, saveModel, testModel, deleteKey),
                new Label("端点修改必须重新输入 Key；旧 Key 不会发送到新主机。"
                        + "基础请求仅包含角色卡文本字段、事件类型和状态枚举；开启事件上下文"
                        + "增强后只增加设置页列出的白名单事实。"));
        box.setPadding(new Insets(14));
        ScrollPane scroll = new ScrollPane(box);
        scroll.setFitToWidth(true);
        return new VBox(scroll);
    }

    private VBox buildReplyOptimizationTab()
    {
        enhancementBox.setOnAction(event ->
        {
            if (updating)
            {
                return;
            }
            if (!enhancementBox.isSelected())
            {
                enhancementStatus.setText(app.saveEnhancement(false));
                refreshReplyStatus();
                return;
            }
            String endpoint = app.settings().modelReply == null
                    ? "未配置" : String.valueOf(app.settings().modelReply.endpoint);
            javafx.scene.control.Alert confirm = new javafx.scene.control.Alert(
                    javafx.scene.control.Alert.AlertType.CONFIRMATION,
                    "开启后，桌宠可能向当前 API 端点发送以下白名单事实：\n"
                            + "Agent 类型、事件类别、公开状态、已验证的权限动作/问题类别/"
                            + "当前轮主题或阶段；以及必要的角色称呼、语气和输出约束。\n\n"
                            + "不会发送会话正文、提示词、命令及输出、路径、请求标识、"
                            + "表单标题或凭据。\n\n端点：" + endpoint + "\n\n确认开启？");
            confirm.setTitle("确认事件上下文增强");
            confirm.setHeaderText("增强绑定当前端点");
            confirm.showAndWait().ifPresent(result ->
            {
                boolean enabled = result == javafx.scene.control.ButtonType.OK;
                enhancementStatus.setText(app.saveEnhancement(enabled));
                refreshReplyStatus();
            });
        });
        testModeBox.setOnAction(event ->
        {
            if (updating)
            {
                return;
            }
            String status = app.setTestMode(testModeBox.isSelected());
            replyTestStatus.setText(status);
            testModeBox.setSelected(app.settings().testMode);
            refreshReplyStatus();
        });
        replyCharsSpinner.setEditable(false);
        replyCharsSpinner.setPrefWidth(80);
        replyLinesSpinner.setEditable(false);
        replyLinesSpinner.setPrefWidth(80);
        Button applyLimits = new Button("应用输出上限");
        applyLimits.setOnAction(event ->
        {
            String status = app.saveReplyLimits(replyCharsSpinner.getValue(),
                    replyLinesSpinner.getValue());
            replyFilterStatus.setText(status);
            refreshReplyStatus();
        });
        replyFilterInput.setPrefRowCount(18);
        replyFilterInput.setWrapText(false);
        replyFilterInput.setPromptText("按 Markdown 结构编辑：三个二级标题与四个固定事件键");
        replyFilterInput.textProperty().addListener((observable, previous, current) ->
        {
            if (!updating)
            {
                replyFilterDirty = true;
            }
        });
        Button parse = new Button("解析并预览");
        parse.setOnAction(event -> parseReplyFilterDraft(false));
        Button importButton = new Button("导入 Markdown…");
        importButton.setOnAction(event -> importReplyFilter());
        Button save = new Button("保存过滤器");
        save.setOnAction(event -> parseReplyFilterDraft(true));
        Button defaults = new Button("恢复内置默认（草稿）");
        defaults.setOnAction(event ->
        {
            setUpdatingReplyDocument(app.replyFilterDefaultDocument());
            replyFilterDirty = true;
            replyFilterStatus.setText("已载入内置默认草稿；点击“保存过滤器”后才生效。");
        });
        replyFilterStatus.setWrapText(true);
        replyFilterStatus.setTextFill(javafx.scene.paint.Color.web("#475569"));
        replyTestStatus.setWrapText(true);
        replyConnectionStatus.setWrapText(true);
        replyConnectionStatus.setTextFill(javafx.scene.paint.Color.web("#b45309"));
        enhancementStatus.setWrapText(true);
        enhancementStatus.setTextFill(javafx.scene.paint.Color.web("#475569"));

        VBox enhancement = new VBox(6,
                new Label("事件上下文增强（仅白名单事实；单事件最多一次生成）"),
                enhancementBox,
                enhancementStatus,
                new Label("开启前需已保存有效 HTTPS 端点、模型与凭据；更换端点或撤销授权会"
                        + "同时停用增强。输入上限 480 tokens（可选上下文 80），输出上限 96，"
                        + "供应商硬上限无法核实时使用本地台词。"));
        VBox limits = new VBox(6,
                new Label("输出上限（对模型、预设、角色卡与内置句子统一生效）"),
                new HBox(8, new Label("每行字数："), replyCharsSpinner,
                        new Label("最大行数："), replyLinesSpinner, applyLimits),
                new Label("1–20 字 × 1–10 行；标点符号不计入每行字数，组合字符与 ZWJ 表情算一个；"
                        + "默认 10 × 2。事实、计数与固定标签不计入。"));
        VBox testMode = new VBox(6,
                new Label("测试模式（默认为关；需已保存端点、模型和可用 DPAPI 凭据）"),
                testModeBox,
                replyTestStatus,
                new Label("普通模式只显示 60 秒超时诊断；测试模式只显示固定处理类别，"
                        + "不显示被拒原文、提示词、报文、路径或 Key。"));
        VBox filter = new VBox(6,
                new Label("输出过滤器（与 Markdown 编辑器使用同一数据模型）"),
                new Label("结构：## 通用禁用表达 / ## 按事件禁用表达 / ## 预设回答；"
                        + "事件键固定为 PERMISSION、TURN_END、PROGRESS、FAILURE。"
                        + "禁用词一行一个，预设每事件至多一个条目，续行缩进两个空格。"),
                replyFilterInput,
                new HBox(8, parse, importButton, save, defaults),
                replyFilterStatus,
                new Label("导入与恢复默认只生成草稿；无效内容会显示行号与原因，并保留上一次有效配置。"));
        VBox diagnostics = new VBox(6,
                new Label("最近一次连接诊断（每个配置代次最多一个在途探测）"),
                replyConnectionStatus);
        VBox box = new VBox(14, enhancement, new Separator(), limits, new Separator(), testMode,
                new Separator(), filter, new Separator(), diagnostics);
        box.setPadding(new Insets(14));
        ScrollPane scroll = new ScrollPane(box);
        scroll.setFitToWidth(true);
        return new VBox(scroll);
    }

    private void parseReplyFilterDraft(boolean save)
    {
        com.roaderagent.core.role.ReplyMarkdown.Result result =
                app.previewReplyFilter(replyFilterInput.getText());
        if (!result.valid())
        {
            replyFilterStatus.setText("过滤器未通过：" + result.summary()
                    + "；当前生效配置保持不变。");
            return;
        }
        if (!save)
        {
            replyFilterStatus.setText("解析成功：" + result.summary()
                    + "；点击“保存过滤器”后生效。");
            return;
        }
        replyFilterStatus.setText(app.saveReplyFilter(result.rules()));
        replyFilterDirty = false;
        setUpdatingReplyDocument(app.replyFilterDocument());
        refreshReplyStatus();
    }

    private void importReplyFilter()
    {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("导入过滤器 Markdown");
        chooser.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("Markdown", "*.md", "*.markdown"),
                new FileChooser.ExtensionFilter("全部文件", "*.*"));
        File file = chooser.showOpenDialog(stage);
        if (file == null)
        {
            return;
        }
        replyFilterStatus.setText("正在读取…");
        Path path = file.toPath();
        app.submitBackground(() ->
        {
            String text;
            String error = null;
            try
            {
                if (Files.size(path) > com.roaderagent.core.role.ReplyMarkdown.MAX_IMPORT_CHARS)
                {
                    error = "文件超过 20000 字符上限";
                    text = "";
                }
                else
                {
                    byte[] bytes = Files.readAllBytes(path);
                    java.nio.charset.CharsetDecoder decoder =
                            StandardCharsets.UTF_8.newDecoder()
                                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                                    .onUnmappableCharacter(
                                            java.nio.charset.CodingErrorAction.REPORT);
                    text = decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString();
                }
            }
            catch (java.nio.charset.CharacterCodingException exception)
            {
                error = "文件不是有效的 UTF-8";
                text = "";
            }
            catch (Exception exception)
            {
                error = "读取失败：" + exception.getClass().getSimpleName();
                text = "";
            }
            String finalError = error;
            String finalText = text;
            Platform.runLater(() ->
            {
                if (finalError != null)
                {
                    replyFilterStatus.setText(finalError + "；当前生效配置保持不变。");
                    return;
                }
                com.roaderagent.core.role.ReplyMarkdown.Result result =
                        app.previewReplyFilter(finalText);
                setUpdatingReplyDocument(finalText);
                replyFilterDirty = true;
                replyFilterStatus.setText(result.valid()
                        ? "已导入并预览：" + result.summary() + "；点击“保存过滤器”后生效。"
                        : "导入内容未通过：" + result.summary() + "；当前生效配置保持不变。");
            });
        });
    }

    private void setUpdatingReplyDocument(String text)
    {
        boolean wasUpdating = updating;
        updating = true;
        try
        {
            replyFilterInput.setText(text);
        }
        finally
        {
            updating = wasUpdating;
        }
    }

    private VBox buildStartupTab()
    {
        startupStatus.setWrapText(true);
        startupStatus.setTextFill(javafx.scene.paint.Color.web("#475569"));
        startupBox.setOnAction(event ->
        {
            if (updating)
            {
                return;
            }
            boolean wanted = startupBox.isSelected();
            startupBox.setDisable(true);
            app.setStartupEnabledAsync(wanted, outcome ->
            {
                startupBox.setDisable(false);
                applyStartupOutcome(outcome);
            });
        });
        startupRepair.setOnAction(event ->
        {
            startupBox.setDisable(true);
            app.setStartupEnabledAsync(true, outcome ->
            {
                startupBox.setDisable(false);
                applyStartupOutcome(outcome);
            });
        });
        startupRefresh.setOnAction(event -> refreshStartupStatus());
        VBox box = new VBox(12,
                new Label("开机自启动只在当前 Windows 用户登录后启动桌宠，"
                        + "静默进入托盘并恢复已保存的头像、置顶与免打扰偏好。"),
                startupBox,
                startupStatus,
                new HBox(10, startupRepair, startupRefresh),
                new Label("启动项固定为当前用户启动文件夹中的 RoaderAgent.lnk，"
                        + "指向当前成品 RoaderAgent.exe 并带 --startup 参数。"
                        + "重复启用只保留一个条目；关闭时只删除本应用条目。"),
                new Label("被 Windows 设置禁用时应用不会绕过系统禁用记录；"
                        + "入口失效或成品移动后，需要用户在此显式修复。"),
                new Label("手动启动与登录启动重叠时只运行一个实例，另一份静默退出。"));
        box.setPadding(new Insets(14));
        ScrollPane scroll = new ScrollPane(box);
        scroll.setFitToWidth(true);
        return new VBox(scroll);
    }

    private void refreshStartupStatus()
    {
        if (startupStatus.getScene() == null)
        {
            // Not attached yet; the first show() and focus return retry.
            return;
        }
        app.refreshStartupStatusAsync(this::applyStartupOutcome);
    }

    private void applyStartupOutcome(AppController.StartupOutcome outcome)
    {
        if (outcome == null || outcome.status() == null)
        {
            startupStatus.setText("状态不可确认");
            return;
        }
        updating = true;
        try
        {
            startupBox.setSelected(outcome.status().selected());
            startupBox.setDisable(false);
        }
        finally
        {
            updating = false;
        }
        String label = outcome.status().label();
        String detail = outcome.detail();
        if (detail != null && !detail.isBlank() && !label.contains(detail))
        {
            label = label + " · " + detail;
        }
        startupStatus.setText(label);
    }

    private VBox buildDiagnosticsTab()    {
        diagnosticsArea.setEditable(false);
        diagnosticsArea.setWrapText(true);
        Button refresh = new Button("刷新诊断");
        refresh.setOnAction(event -> diagnosticsArea.setText(app.diagnosticsText()));
        Button copy = new Button("复制");
        copy.setOnAction(event -> app.copy(diagnosticsArea.getText()));
        VBox box = new VBox(8,
                new Label("诊断只包含非敏感分类、计数和耗时，不包含提示词、命令或凭据。"),
                new HBox(8, refresh, copy), diagnosticsArea);
        box.setPadding(new Insets(12));
        VBox.setVgrow(diagnosticsArea, Priority.ALWAYS);
        return box;
    }

    /**
     * Refreshes all controls from settings and committed facts.
     */
    public void refresh()
    {
        AppSettings settings = app.settings();
        updating = true;
        try
        {
            dndBox.setSelected(settings.dndEnabled);
            fullscreenBox.setSelected(false);
            progressBox.setSelected(settings.progressAlerts);
            petAlwaysOnTopBox.setSelected(settings.petAlwaysOnTop);
            permissionDndBox.setSelected(settings.dndAllowedEventClasses.contains(
                    EventKind.PERMISSION_REQUEST.name()) || settings.allowPermissionInDnd);
            questionDndBox.setSelected(settings.dndAllowedEventClasses.contains(
                    EventKind.USER_QUESTION.name()) || settings.allowPermissionInDnd);
            finishedDndBox.setSelected(settings.dndAllowedEventClasses.contains(
                    EventKind.TURN_STOPPED.name()));
            errorDndBox.setSelected(settings.dndAllowedEventClasses.contains(
                    EventKind.ERROR.name()));
            progressDndBox.setSelected(settings.dndAllowedEventClasses.contains(
                    EventKind.PROGRESS.name()));
            retentionSpinner.getValueFactory().setValue(settings.retentionDays);
            contextThresholdBox.setSelected(settings.contextThresholdEnabled);
            contextThreshold.getValueFactory().setValue(
                    Math.max(1, Math.min(100, settings.contextThresholdPercent)));
            quotaThresholdBox.setSelected(settings.quotaThresholdEnabled);
            quotaThreshold.getValueFactory().setValue(
                    Math.max(1, Math.min(100, settings.quotaThresholdPercent)));
            latencyLabel.setText("高优先级提醒延迟（本地）：" + app.latencySummary());

            ConnectorConfig codex = settings.findConnectorForAgent("codex").orElse(null);
            ConnectorConfig claude = settings.findConnectorForAgent("claude").orElse(null);
            codexStatus.setText("Codex CLI：" + (codex == null ? "待配置"
                    : (codex.hookEnabled ? "已启用" : "已撤销"))
                    + " · 文件 " + app.connectors().codexHooksPath()
                    + " · 工作区：" + scopeText(codex)
                    + (codex == null || codex.limitation == null ? "" : " · " + codex.limitation));
            claudeStatus.setText("Claude Code：" + (claude == null ? "待配置"
                    : (claude.hookEnabled ? "已启用" : "已撤销"))
                    + " · 文件 " + app.connectors().claudeSettingsPath()
                    + " · 工作区：" + scopeText(claude)
                    + (claude == null || claude.limitation == null ? "" : " · " + claude.limitation));
            if (!codexScopes.isFocused())
            {
                codexScopes.setText(codex == null || codex.workspaceScopes == null
                        ? "" : String.join(";", codex.workspaceScopes));
            }
            if (!claudeScopes.isFocused())
            {
                claudeScopes.setText(claude == null || claude.workspaceScopes == null
                        ? "" : String.join(";", claude.workspaceScopes));
            }
            ConnectorConfig openCode = settings.findConnectorForAgent("opencode").orElse(null);
            OpenCodeService.Status status = app.openCode() == null ? null : app.openCode().status();
            openCodeStatus.setText("状态："
                    + (status == null ? "未启动" : status.state() + " · " + status.detail())
                    + " · 接入：" + (openCode == null ? "未配置"
                    : (openCode.hookEnabled ? openCode.authStatus : "已停用"))
                    + (status == null || status.version() == null
                    ? "" : " · 版本 " + status.version()));
            if (!openCodeEndpoint.isFocused())
            {
                openCodeEndpoint.setText(openCode == null || openCode.endpoint == null
                        ? "" : openCode.endpoint);
            }
            List<AgentSnapshot> agents = app.agentSnapshots();
            long executing = agents.stream().filter(AgentSnapshot::hasPending).count();
            int executionCount = agents.stream().mapToInt(AgentSnapshot::runningCount).sum();
            int permissionCount = agents.stream()
                    .mapToInt(AgentSnapshot::permissionPendingCount).sum();
            StringBuilder agentText = new StringBuilder("Agent 接入诊断：后台 ")
                    .append(agents.size()).append(" 类");
            for (AgentSnapshot agent : agents)
            {
                agentText.append(" · ").append(agent.displayName()).append(' ')
                        .append(agent.panelStatusText());
            }
            agentText.append(" · 执行数合计 ").append(executionCount)
                    .append(" · 权限待审批 ").append(permissionCount)
                    .append(" · 有待处理 ").append(executing)
                    .append(" · 进程候选 ").append(app.processCandidates().size())
                    .append("（仅 Agent 级诊断，不创建会话）");
            connectorDiagnostics.setText(agentText.toString());

            com.roaderagent.core.settings.ModelReplySettings model = settings.modelReply;
            if (model != null)
            {
                modelEnabledBox.setSelected(model.enabled);
                if (!modelEndpoint.isFocused())
                {
                    modelEndpoint.setText(model.endpoint == null ? "" : model.endpoint);
                }
                if (!modelId.isFocused())
                {
                    modelId.setText(model.model == null ? "" : model.model);
                }
                modelReplyStatus.setText((model.status == null ? "未配置" : model.status)
                        + (model.credentialRef == null ? " · 未绑定 Key" : " · 已绑定 Key")
                        + (model.lastError == null ? "" : " · " + model.lastError));
            }
            testModeBox.setSelected(settings.testMode);
            replyCharsSpinner.getValueFactory().setValue(settings.replyLimits().charsPerLine());
            replyLinesSpinner.getValueFactory().setValue(settings.replyLimits().maxLines());
            if (!replyFilterDirty && !replyFilterInput.isFocused())
            {
                setUpdatingReplyDocument(app.replyFilterDocument());
            }
            refreshReplyStatus();
            if (replyFilterStatus.getText().isBlank())
            {
                replyFilterStatus.setText("当前生效：" + app.replyLimits()
                        + "；编辑或导入后点击“保存过滤器”才切换快照。");
            }
            diagnosticsArea.setText(app.diagnosticsText());
            refreshRoleModelChoice();
            refreshModelList();
            refreshAppearance();
            refreshRolePreview(previewCard);
        }
        finally
        {
            updating = false;
        }
    }

    /**
     * Refreshes only the safe reply-processing diagnostics. Used by the reply coordinator so a
     * test-mode update never overwrites an unsaved filter draft or re-reads large panels.
     */
    public void refreshReplyStatus()
    {
        if (!Platform.isFxApplicationThread())
        {
            Platform.runLater(this::refreshReplyStatus);
            return;
        }
        boolean wasUpdating = updating;
        updating = true;
        try
        {
            testModeBox.setSelected(app.settings().testMode);
            enhancementBox.setSelected(app.settings().modelReply != null
                    && app.settings().modelReply.enhancementEnabled);
            enhancementStatus.setText(app.enhancementStatusText());
            String testStatus = app.replyTestStatusText();
            replyTestStatus.setText(testStatus.isBlank()
                    ? "测试模式关闭；普通模式只显示 60 秒超时诊断" : testStatus);
            String connection = app.replyConnectionDiagnosticText();
            replyConnectionStatus.setText(connection.isBlank()
                    ? "暂无 60 秒超时诊断" : connection);
        }
        finally
        {
            updating = wasUpdating;
        }
    }

    private void refreshAppearance()
    {
        petSizeChoice.setValue(app.settings().petSizeDip);
        List<String> labels = new ArrayList<>();
        avatarLabelEntries.clear();
        labels.add(BUILTIN_PIXEL_AVATAR_LABEL);
        for (ModelEntry entry : app.modelEntries())
        {
            if (entry.loadable)
            {
                String label = entry.displayLabel();
                String candidate = label;
                int suffix = 2;
                while (avatarLabelEntries.containsKey(candidate))
                {
                    candidate = label + "（" + suffix + "）";
                    suffix++;
                }
                avatarLabelEntries.put(candidate, entry);
                labels.add(candidate);
            }
        }
        avatarChoice.setItems(FXCollections.observableArrayList(labels));
        ModelEntry active = app.modelEntries().stream()
                .filter(entry -> entry.key.equals(app.settings().activeModelKey))
                .findFirst()
                .orElse(null);
        if (active == null)
        {
            avatarChoice.setValue(labels.get(0));
            appearancePreview.setImage(null);
            appearanceStatus.setText("内置像素头像：随渲染 jar 分发，CC0-1.0；"
                    + "当前窗口 " + app.settings().petSizeDip + " DIP。");
        }
        else
        {
            String activeLabel = labels.get(0);
            for (java.util.Map.Entry<String, ModelEntry> entry : avatarLabelEntries.entrySet())
            {
                if (entry.getValue().key.equals(active.key))
                {
                    activeLabel = entry.getKey();
                    break;
                }
            }
            avatarChoice.setValue(activeLabel);
            loadAppearancePreview(active);
        }
    }

    private void loadAppearancePreview(ModelEntry entry)
    {
        try
        {
            if (entry.previewImage == null)
            {
                appearancePreview.setImage(null);
                appearanceStatus.setText(entry.displayLabel() + "\n"
                        + safe(entry.validationNote));
                return;
            }
            Image image = new Image(Path.of(entry.previewImage).toUri().toString(), true);
            appearancePreview.setImage(image);
            if (entry.previewFrame != null)
            {
                appearancePreview.setViewport(new javafx.geometry.Rectangle2D(
                        entry.previewFrame.x(), entry.previewFrame.y(),
                        entry.previewFrame.width(), entry.previewFrame.height()));
            }
            else
            {
                appearancePreview.setViewport(null);
            }
            String capability = entry.isAnimationCapable() ? "动画可用"
                    : entry.isStaticPreview() ? "仅首帧" : "不可用";
            appearanceStatus.setText(entry.displayLabel()
                    + "\n状态：" + capability
                    + "\n" + safe(entry.validationNote)
                    + "\n当前窗口 " + app.settings().petSizeDip + " DIP");
        }
        catch (Exception exception)
        {
            appearancePreview.setImage(null);
            appearanceStatus.setText("预览读取失败；仍可切换回内置头像。");
        }
    }

    private void refreshRoleModelChoice()
    {
        List<ModelEntry> models = app.modelEntries();
        List<String> labels = new ArrayList<>();
        roleModelLabelEntries.clear();
        for (ModelEntry entry : models)
        {
            if (entry.loadable)
            {
                String label = entry.displayLabel();
                String candidate = label;
                int suffix = 2;
                while (roleModelLabelEntries.containsKey(candidate))
                {
                    candidate = label + "（" + suffix + "）";
                    suffix++;
                }
                roleModelLabelEntries.put(candidate, entry);
                labels.add(candidate);
            }
        }
        String current = modelChoice.getValue();
        modelChoice.setItems(FXCollections.observableArrayList(labels));
        if (current != null && labels.contains(current))
        {
            modelChoice.setValue(current);
        }
        else if (app.settings().activeModelKey != null)
        {
            models.stream().filter(entry -> entry.loadable
                            && entry.key.equals(app.settings().activeModelKey))
                    .findFirst()
                    .ifPresent(entry ->
                    {
                        for (java.util.Map.Entry<String, ModelEntry> candidate
                                : roleModelLabelEntries.entrySet())
                        {
                            if (candidate.getValue().key.equals(entry.key))
                            {
                                modelChoice.setValue(candidate.getKey());
                                break;
                            }
                        }
                    });
        }
    }

    private void refreshModelList()
    {
        List<ModelEntry> entries = app.modelEntries();
        String current = modelList.getSelectionModel().getSelectedItem();
        List<String> labels = new ArrayList<>();
        for (ModelEntry entry : entries)
        {
            String capability = entry.isAnimationCapable() ? "动画可播放"
                    : entry.isStaticPreview() ? "静态贴图预览" : "不可加载";
            labels.add((entry.loadable ? "✓ " : "× ") + entry.displayLabel()
                    + "（" + capability + "）");
        }
        modelList.setItems(FXCollections.observableArrayList(labels));
        if (current != null && labels.contains(current))
        {
            modelList.getSelectionModel().select(current);
        }
        int animation = (int) entries.stream().filter(ModelEntry::isAnimationCapable).count();
        int staticPreview = (int) entries.stream().filter(ModelEntry::isStaticPreview).count();
        modelReport.setText(entries.isEmpty() ? "未导入模型；产品默认使用内置原创角色。"
                : "已导入 " + entries.size() + " 条，动画可播放 " + animation
                + " 条，静态贴图预览 " + staticPreview + " 条。");
    }

    private void selectModel(int index)
    {
        List<ModelEntry> entries = app.modelEntries();
        selectedModel = index >= 0 && index < entries.size() ? entries.get(index) : null;
        if (selectedModel == null)
        {
            modelDetail.setText("");
            modelPreview.setImage(null);
            previewPage.setItems(FXCollections.observableArrayList());
            previewPageLabel.setText("静态贴图预览");
            return;
        }
        String capability = selectedModel.isAnimationCapable() ? "动画可播放"
                : selectedModel.isStaticPreview() ? "静态贴图预览" : "不可加载";
        modelDetail.setText(selectedModel.displayLabel()
                + "\n格式：" + selectedModel.effectiveFormat()
                + "\n分组：" + safe(selectedModel.group)
                + "\n皮肤：" + safe(selectedModel.skin)
                + "\n状态：" + capability
                + "\n原因：" + safe(selectedModel.validationNote)
                + "\n动画：" + safe(selectedModel.animationNote)
                + "\n来源：" + safe(selectedModel.source)
                + "\n许可：" + safe(selectedModel.licenseNote));
        List<String> pages = new ArrayList<>();
        if (selectedModel.previewImage != null)
        {
            pages.add(selectedModel.previewImage);
        }
        for (String page : selectedModel.textureFiles)
        {
            if (page != null && !pages.contains(page))
            {
                pages.add(page);
            }
        }
        for (String frame : selectedModel.frameFiles)
        {
            if (frame != null && !pages.contains(frame))
            {
                pages.add(frame);
            }
        }
        List<Integer> indexes = new ArrayList<>();
        for (int page = 0; page < pages.size(); page++)
        {
            indexes.add(page);
        }
        previewPage.setItems(FXCollections.observableArrayList(indexes));
        if (!indexes.isEmpty())
        {
            previewPage.getSelectionModel().select(0);
        }
        showPreviewPage();
    }

    private void showPreviewPage()
    {
        if (selectedModel == null)
        {
            return;
        }
        List<String> pages = new ArrayList<>();
        if (selectedModel.previewImage != null)
        {
            pages.add(selectedModel.previewImage);
        }
        for (String page : selectedModel.textureFiles)
        {
            if (page != null && !pages.contains(page))
            {
                pages.add(page);
            }
        }
        for (String frame : selectedModel.frameFiles)
        {
            if (frame != null && !pages.contains(frame))
            {
                pages.add(frame);
            }
        }
        Integer page = previewPage.getValue();
        int index = page == null ? 0 : Math.max(0, Math.min(page, pages.size() - 1));
        if (pages.isEmpty())
        {
            modelPreview.setImage(null);
            previewPageLabel.setText(selectedModel.isAnimationCapable()
                    ? "动画可播放（无静态页）" : "静态贴图预览");
            return;
        }
        try
        {
            modelPreview.setImage(new Image(Path.of(pages.get(index)).toUri().toString(), true));
            previewPageLabel.setText(selectedModel.isAnimationCapable()
                    ? "动画可播放；当前为第 " + (index + 1) + " 页静态预览"
                    : "静态贴图预览（第 " + (index + 1) + "/" + pages.size() + " 页）");
        }
        catch (Exception exception)
        {
            modelPreview.setImage(null);
            previewPageLabel.setText("贴图读取失败");
        }
    }

    private void parseRole(boolean save)
    {
        RoleCardParseResult result = app.parseRoleCard(roleInput.getText(), null);
        if (!result.valid())
        {
            roleStatus.setText("角色卡未通过： " + result.errorSummary()
                    + "；当前可用角色保持不变。");
            return;
        }
        previewCard = result.card();
        refreshRolePreview(previewCard);
        roleStatus.setText("解析成功：" + previewCard.name + "；预览下方为固定事实区。");
        if (save)
        {
            app.saveRoleCard(previewCard);
            roleStatus.setText("已保存并启用：" + previewCard.name + "。事实区与操作入口不变。");
        }
    }

    private void refreshRolePreview(RoleCard card)
    {
        RoleCard effective = card == null ? app.engine().activeRoleCard() : card;
        StringBuilder builder = new StringBuilder();
        for (RoleEventCategory category : RoleEventCategory.values())
        {
            builder.append("【").append(category.displayName()).append("】\n");
            builder.append(app.previewRoleLine(effective, category)).append('\n');
            builder.append("事实（固定）：").append(factFor(category)).append("\n\n");
        }
        rolePreview.setText(builder.toString());
    }

    private String factFor(RoleEventCategory category)
    {
        return switch (category)
        {
            case PERMISSION -> "Codex · 权限请求（仅 Agent 级，无会话信息）";
            case TURN_END -> "OpenCode · 本轮结束（整体结果未知）";
            case PROGRESS -> "Codex · 关键进度（不单独证明执行）";
            case FAILURE -> "OpenCode · 报告错误";
        };
    }

    private void importRole()
    {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("导入角色卡");
        chooser.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("角色卡", "*.json", "*.md", "*.markdown", "*.txt"),
                new FileChooser.ExtensionFilter("全部文件", "*.*"));
        File file = chooser.showOpenDialog(stage);
        if (file == null)
        {
            return;
        }
        try
        {
            if (file.length() > 20000)
            {
                roleStatus.setText("文件过大，角色卡上限为 20000 字符。");
                return;
            }
            String text = Files.readString(file.toPath(), StandardCharsets.UTF_8);
            roleInput.setText(text);
            String name = file.getName().toLowerCase(Locale.ROOT);
            String format = name.endsWith(".json") ? "json" : name.endsWith(".md")
                    || name.endsWith(".markdown") ? "markdown" : "text";
            RoleCardParseResult result = app.parseRoleCard(text, format);
            if (result.valid())
            {
                previewCard = result.card();
                refreshRolePreview(previewCard);
                roleStatus.setText("已导入并预览：" + previewCard.name
                        + "；点击“保存并启用”后才生效。");
            }
            else
            {
                roleStatus.setText("导入失败：" + result.errorSummary() + "；当前角色保持不变。");
            }
        }
        catch (Exception exception)
        {
            roleStatus.setText("读取失败：" + exception.getClass().getSimpleName());
        }
    }

    private void importAvatarManifest()
    {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("导入 v2.8 像素头像清单");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("JSON", "*.json"));
        File file = chooser.showOpenDialog(stage);
        if (file == null)
        {
            return;
        }
        try
        {
            ModelImportReport report = app.importModelManifest(file.toPath());
            StringBuilder details = new StringBuilder(report.summary());
            details.append('\n');
            report.importDiagnostics.forEach(line -> details.append(line).append('\n'));
            if (!report.failures.isEmpty())
            {
                details.append("失败条目：\n");
                report.failures.stream().limit(12).forEach(line -> details.append(line).append('\n'));
            }
            appearanceStatus.setText(details.toString());
            refresh();
        }
        catch (Exception exception)
        {
            appearanceStatus.setText("导入失败：" + exception.getMessage());
        }
    }

    private void importModels(boolean zip)
    {
        Path path;
        if (zip)
        {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("导入模型 ZIP");
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("ZIP", "*.zip"));
            File file = chooser.showOpenDialog(stage);
            if (file == null)
            {
                return;
            }
            path = file.toPath();
        }
        else
        {
            DirectoryChooser chooser = new DirectoryChooser();
            chooser.setTitle("选择模型目录（含 roader-model.json 或 .atlas）");
            File directory = chooser.showDialog(stage);
            if (directory == null)
            {
                return;
            }
            path = directory.toPath();
        }
        try
        {
            ModelImportReport report = app.importModels(path);
            StringBuilder details = new StringBuilder(report.summary());
            details.append('\n');
            report.importDiagnostics.forEach(line -> details.append(line).append('\n'));
            if (!report.failures.isEmpty())
            {
                details.append("失败条目：\n");
                report.failures.stream().limit(12).forEach(line -> details.append(line).append('\n'));
            }
            modelReport.setText(details.toString());
            refreshModelList();
        }
        catch (Exception exception)
        {
            modelReport.setText("导入失败：" + exception.getMessage());
        }
    }

    private void confirmEnable(boolean codex)
    {
        String agent = codex ? "Codex CLI" : "Claude Code";
        Path file = codex ? app.connectors().codexHooksPath() : app.connectors().claudeSettingsPath();
        javafx.scene.control.Alert confirm = new javafx.scene.control.Alert(
                javafx.scene.control.Alert.AlertType.CONFIRMATION);
        confirm.setTitle("启用 " + agent + " 接入");
        confirm.setHeaderText("将写入 " + file);
        String scope = (codex ? codexScopes.getText() : claudeScopes.getText());
        String scopeText = scope == null || scope.isBlank() ? "全部项目（未限制工作区）"
                : "工作区 " + scope;
        confirm.setContentText((codex
                ? "仅向 Codex hooks.json 添加只读观察 Hook；不修改 config.toml、审批策略或既有 Hook。"
                + "Codex 仍需在 /hooks 中信任新增或变更条目。"
                : "仅向 Claude settings.json 添加只读 Hook，并保留已有 Hook、审批设置；"
                + (claudeStatusLineBox.isSelected()
                ? "若已有状态栏则保留原配置，不替换。" : "不添加状态栏。"))
                + "\n拟修改文件：" + file
                + "\n配置作用域：" + scopeText
                + "\n授权范围：只读会话/事件元数据；撤销只移除 RoaderAgent 标记条目。");
        confirm.showAndWait().ifPresent(result ->
        {
            if (result == javafx.scene.control.ButtonType.OK)
            {
                app.enableConnector(codex ? AgentKind.CODEX_CLI : AgentKind.CLAUDE_CODE,
                        !codex && claudeStatusLineBox.isSelected());
                refresh();
            }
        });
    }

    private void disable(String agentWire)
    {
        ConnectorConfig config = app.settings().findConnectorForAgent(agentWire).orElse(null);
        if (config == null)
        {
            app.showMessage("未启用", "该 Agent 没有连接实例。");
            return;
        }
        javafx.scene.control.Alert confirm = new javafx.scene.control.Alert(
                javafx.scene.control.Alert.AlertType.CONFIRMATION,
                "撤销后只移除带 RoaderAgent 标记的条目；其他 Hook、状态栏和审批设置保持原样。继续？");
        confirm.showAndWait().ifPresent(result ->
        {
            if (result == javafx.scene.control.ButtonType.OK)
            {
                app.disableConnector(config.connectorId);
                refresh();
            }
        });
    }

    private void applyScopes(String agentWire, String text)
    {
        ConnectorConfig config = app.settings().findConnectorForAgent(agentWire).orElse(null);
        if (config == null)
        {
            app.showMessage("未启用", "请先启用该 Agent 接入，再设置工作区范围。");
            return;
        }
        List<String> scopes = new ArrayList<>();
        for (String part : text.split("[;\\n]"))
        {
            String trimmed = part.strip();
            if (!trimmed.isEmpty())
            {
                scopes.add(trimmed);
            }
        }
        config.workspaceScopes = scopes;
        app.saveSettings();
        app.onAuthorizationScopeChanged();
        app.showMessage("工作区范围已更新",
                scopes.isEmpty() ? "当前为全部工作区。"
                        : "仅接受以下路径内的事件：\n" + String.join("\n", scopes));
    }

    private void updateFlag(Runnable action)
    {
        if (!updating)
        {
            action.run();
            app.saveSettings();
            app.refresh();
        }
    }

    private String scopeText(ConnectorConfig config)
    {
        if (config == null || config.workspaceScopes == null || config.workspaceScopes.isEmpty())
        {
            return "全部（当前未按项目限制）";
        }
        return String.join("；", config.workspaceScopes);
    }

    private String safe(String value)
    {
        return value == null || value.isBlank() ? "未提供" : value;
    }
}
