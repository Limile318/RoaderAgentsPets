package com.roaderagent.app;

import com.roaderagent.core.domain.AgentSnapshot;
import com.roaderagent.core.settings.AppSettings;
import javafx.application.Platform;

import javax.swing.JCheckBoxMenuItem;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.JWindow;
import javax.swing.MenuSelectionManager;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import java.awt.AWTEvent;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.Image;
import java.awt.KeyboardFocusManager;
import java.awt.MouseInfo;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.SystemTray;
import java.awt.Toolkit;
import java.awt.TrayIcon;
import java.awt.event.AWTEventListener;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Windows tray entry. The tray remains usable when the renderer process is unavailable.
 *
 * <p>The AWT {@code PopupMenu} renders Unicode labels as squares on some Windows/JDK
 * combinations because the native menu does not use Java font fallback. The popup is therefore
 * a Swing {@link JPopupMenu} shown from the tray icon's mouse events, which keeps CJK labels
 * on the normal Java2D font pipeline.</p>
 */
public final class TrayController
{
    private static final Font TRAY_FONT = new Font("Microsoft YaHei UI", Font.PLAIN, 12);

    private final AppController app;
    private final WindowsDesktop desktop = new WindowsDesktop();
    private TrayIcon trayIcon;
    private JPopupMenu menu;
    private JWindow popupHost;
    private JCheckBoxMenuItem dndItem;
    private JCheckBoxMenuItem topItem;
    private JMenuItem petItem;
    private JMenuItem hidePetItem;
    private JMenuItem rendererItem;
    private JMenuItem agentItem;
    private javax.swing.Timer outsideWatcher;
    private boolean installed;
    private boolean updating;
    private boolean popupButtonWasDown;
    private long menuOpenedAt;
    private long lastHiddenAt;
    private long lastPopupTriggerAt;
    private int menuForegroundPid = -1;

    public TrayController(AppController app)
    {
        this.app = app;
    }

    /**
     * Installs the tray icon if supported.
     *
     * @return true when installed
     */
    public boolean install()
    {
        if (!SystemTray.isSupported())
        {
            return false;
        }
        AtomicReference<Exception> failure = new AtomicReference<>();
        try
        {
            SwingUtilities.invokeAndWait(() ->
            {
                try
                {
                    installOnEdt();
                }
                catch (Exception exception)
                {
                    failure.set(exception);
                }
            });
        }
        catch (Exception exception)
        {
            return false;
        }
        if (failure.get() != null)
        {
            return false;
        }
        installed = true;
        return true;
    }

    private void installOnEdt() throws Exception
    {
        UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        popupHost = new JWindow();
        popupHost.setSize(1, 1);
        popupHost.setLocation(0, 0);
        // The menu must be able to take focus; otherwise Windows never reports a focus loss
        // and the popup stays on screen until an item is chosen.
        popupHost.setFocusableWindowState(true);
        popupHost.setVisible(true);

        menu = new JPopupMenu();
        menu.setFont(TRAY_FONT);
        menu.setLightWeightPopupEnabled(false);
        menu.addPopupMenuListener(new PopupMenuListener()
        {
            @Override
            public void popupMenuWillBecomeVisible(PopupMenuEvent event)
            {
                menuOpenedAt = System.currentTimeMillis();
            }

            @Override
            public void popupMenuWillBecomeInvisible(PopupMenuEvent event)
            {
                finishMenuClose();
            }

            @Override
            public void popupMenuCanceled(PopupMenuEvent event)
            {
                hideMenu();
            }
        });
        MenuSelectionManager.defaultManager().addChangeListener(event ->
        {
            if (menu != null && menu.isVisible()
                    && MenuSelectionManager.defaultManager().getSelectedPath().length == 0)
            {
                hideMenu();
            }
        });
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(event ->
        {
            if (event.getID() == KeyEvent.KEY_PRESSED
                    && event.getKeyCode() == KeyEvent.VK_ESCAPE
                    && menu != null && menu.isVisible())
            {
                hideMenu();
                return true;
            }
            return false;
        });
        Toolkit.getDefaultToolkit().addAWTEventListener(event ->
        {
            if (menu == null || !menu.isVisible() || !(event instanceof MouseEvent mouse)
                    || mouse.getID() != MouseEvent.MOUSE_PRESSED
                    || mouse.getSource() instanceof TrayIcon)
            {
                return;
            }
            Point point = mouse.getLocationOnScreen();
            Rectangle bounds = new Rectangle(menu.getLocationOnScreen(), menu.getSize());
            if (!bounds.contains(point))
            {
                hideMenu();
            }
        }, AWTEvent.MOUSE_EVENT_MASK);

        JMenuItem summary = new JMenuItem("查看 Agent 状态");
        summary.setFont(TRAY_FONT);
        summary.addActionListener(event -> Platform.runLater(app::showInfo));

        agentItem = new JMenuItem("后台 Agent：暂无");
        agentItem.setFont(TRAY_FONT);
        agentItem.setEnabled(false);

        JMenuItem settings = new JMenuItem("设置");
        settings.setFont(TRAY_FONT);
        settings.addActionListener(event -> Platform.runLater(app::showSettings));

        dndItem = new JCheckBoxMenuItem("免打扰");
        dndItem.setFont(TRAY_FONT);
        dndItem.addItemListener(event ->
        {
            boolean selected = dndItem.isSelected();
            Platform.runLater(() ->
            {
                if (updating || app.settings().dndEnabled == selected)
                {
                    return;
                }
                app.settings().dndEnabled = selected;
                app.saveSettings();
                app.refresh();
            });
        });

        petItem = new JMenuItem("显示桌宠");
        petItem.setFont(TRAY_FONT);
        petItem.addActionListener(event -> Platform.runLater(() -> app.setPetVisible(true)));

        topItem = new JCheckBoxMenuItem("桌宠始终置顶");
        topItem.setFont(TRAY_FONT);
        topItem.addItemListener(event ->
        {
            boolean selected = topItem.isSelected();
            Platform.runLater(() ->
            {
                if (updating || app.settings().petAlwaysOnTop == selected)
                {
                    return;
                }
                app.setPetAlwaysOnTop(selected);
            });
        });

        hidePetItem = new JMenuItem("隐藏桌宠");
        hidePetItem.setFont(TRAY_FONT);
        hidePetItem.addActionListener(event -> Platform.runLater(() -> app.setPetVisible(false)));

        rendererItem = new JMenuItem("渲染状态：未知");
        rendererItem.setFont(TRAY_FONT);
        rendererItem.setEnabled(false);

        JMenuItem exit = new JMenuItem("退出");
        exit.setFont(TRAY_FONT);
        exit.addActionListener(event -> Platform.runLater(app::exit));

        menu.add(summary);
        menu.add(agentItem);
        menu.add(settings);
        menu.addSeparator();
        menu.add(dndItem);
        menu.add(topItem);
        menu.add(petItem);
        menu.add(hidePetItem);
        menu.add(rendererItem);
        menu.addSeparator();
        menu.add(exit);

        trayIcon = new TrayIcon(icon(), "RoaderAgent", null);
        trayIcon.setImageAutoSize(true);
        trayIcon.addActionListener(event -> Platform.runLater(app::showInfo));
        trayIcon.addMouseListener(new MouseAdapter()
        {
            @Override
            public void mousePressed(MouseEvent event)
            {
                if (event.isPopupTrigger())
                {
                    showMenu();
                }
            }

            @Override
            public void mouseReleased(MouseEvent event)
            {
                if (event.isPopupTrigger())
                {
                    showMenu();
                }
            }
        });
        SystemTray.getSystemTray().add(trayIcon);
    }

    private void showMenu()
    {
        if (!SwingUtilities.isEventDispatchThread())
        {
            SwingUtilities.invokeLater(this::showMenu);
            return;
        }
        if (menu == null || popupHost == null || MouseInfo.getPointerInfo() == null)
        {
            return;
        }
        long now = System.currentTimeMillis();
        if (menu.isVisible())
        {
            // The same physical right-click may deliver both a pressed and a released popup
            // trigger. Only a later gesture may close the menu.
            if (now - menuOpenedAt < 250)
            {
                return;
            }
            hideMenu();
            return;
        }
        if (now - lastPopupTriggerAt < 180)
        {
            return;
        }
        lastPopupTriggerAt = now;
        Point point = MouseInfo.getPointerInfo().getLocation();
        Dimension size = menu.getPreferredSize();
        Rectangle work = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        int x = point.x;
        int y = point.y;
        if (x + size.width > work.x + work.width)
        {
            x = work.x + work.width - size.width;
        }
        if (y + size.height > work.y + work.height)
        {
            y = point.y - size.height;
        }
        if (y < work.y)
        {
            y = work.y;
        }
        popupHost.setFocusableWindowState(true);
        popupHost.setVisible(true);
        popupHost.setLocation(x, y);
        menu.show(popupHost, x, y);
        popupHost.requestFocus();
        menuOpenedAt = System.currentTimeMillis();
        int foreground = desktop.foregroundProcessId();
        menuForegroundPid = foreground == 0
                ? (int) ProcessHandle.current().pid() : foreground;
        popupButtonWasDown = true;
        startOutsideWatcher();
    }

    private void hideMenu()
    {
        if (menu != null && menu.isVisible())
        {
            menu.setVisible(false);
        }
        finishMenuClose();
    }

    private void finishMenuClose()
    {
        if (MenuSelectionManager.defaultManager().getSelectedPath().length > 0)
        {
            MenuSelectionManager.defaultManager().clearSelectedPath();
        }
        stopOutsideWatcher();
        if (popupHost != null)
        {
            // The host participates in focus only while the menu is open. Hiding it here keeps
            // other applications from losing input after the menu closes.
            popupHost.setFocusableWindowState(false);
            popupHost.setVisible(false);
        }
        lastHiddenAt = System.currentTimeMillis();
        lastPopupTriggerAt = lastHiddenAt;
    }

    private void startOutsideWatcher()
    {
        stopOutsideWatcher();
        outsideWatcher = new javax.swing.Timer(60, event -> pollOutsideMenu());
        outsideWatcher.start();
    }

    private void stopOutsideWatcher()
    {
        if (outsideWatcher != null)
        {
            outsideWatcher.stop();
            outsideWatcher = null;
        }
        popupButtonWasDown = false;
    }

    /**
     * Reads the foreground process and mouse state while the menu is visible. It never injects
     * input and never installs a global hook; an external application, the taskbar, a foreground
     * switch or a press outside the menu closes it through the same cancel path.
     */
    private void pollOutsideMenu()
    {
        if (menu == null || !menu.isVisible() || popupHost == null)
        {
            stopOutsideWatcher();
            return;
        }
        long now = System.currentTimeMillis();
        if (now - menuOpenedAt < 220)
        {
            return;
        }
        int foregroundPid = desktop.foregroundProcessId();
        long currentPid = ProcessHandle.current().pid();
        if (foregroundPid != 0 && foregroundPid != currentPid
                && foregroundPid != menuForegroundPid)
        {
            hideMenu();
            return;
        }
        java.awt.PointerInfo pointer = MouseInfo.getPointerInfo();
        if (pointer == null)
        {
            return;
        }
        Point point = pointer.getLocation();
        Rectangle bounds = new Rectangle(menu.getLocationOnScreen(), menu.getSize());
        boolean outside = !bounds.contains(point);
        boolean buttonDown = desktop.isMouseButtonDown(true)
                || desktop.isMouseButtonDown(false);
        if (outside && buttonDown && popupButtonWasDown)
        {
            hideMenu();
            return;
        }
        boolean inside = bounds.contains(point);
        if (inside || !buttonDown)
        {
            popupButtonWasDown = true;
        }
    }

    private Image icon()
    {
        try (java.io.InputStream input = TrayController.class.getResourceAsStream(
                AppIcons.RESOURCE))
        {
            if (input != null)
            {
                java.awt.image.BufferedImage loaded = javax.imageio.ImageIO.read(input);
                if (loaded != null && loaded.getWidth() > 0)
                {
                    return loaded;
                }
            }
        }
        catch (Exception ignored)
        {
            // Fall through to the drawn placeholder; the tray must stay usable.
        }
        BufferedImage image = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        graphics.setColor(new Color(0x5b, 0x8d, 0xef));
        graphics.fillRoundRect(2, 2, 28, 28, 12, 12);
        graphics.setColor(Color.WHITE);
        graphics.fillOval(9, 8, 6, 7);
        graphics.fillOval(18, 8, 6, 7);
        graphics.fillRoundRect(9, 19, 15, 4, 4, 4);
        graphics.dispose();
        return image;
    }

    /**
     * Updates tray state from the Agent-level projection. No session title, id or project is
     * available to this method.
     *
     * @param settings settings
     * @param agents ordered agent snapshots
     * @param rendererState renderer state label
     * @param replyStatus test-mode request status, empty when test mode is off
     */
    public void refresh(AppSettings settings, java.util.List<AgentSnapshot> agents,
            String rendererState, String replyStatus)
    {
        if (!installed || trayIcon == null)
        {
            return;
        }
        boolean dnd = settings.dndEnabled;
        boolean alwaysOnTop = settings.petAlwaysOnTop;
        String rendererLabel = "渲染状态：" + rendererState;
        int pending = 0;
        int executions = 0;
        int permissionPending = 0;
        for (AgentSnapshot agent : agents)
        {
            if (agent.hasPending())
            {
                pending++;
            }
            executions += agent.runningCount();
            permissionPending += agent.permissionPendingCount();
        }
        String agentSummary = agentSummary(agents);
        String tooltip = "RoaderAgent · 后台 " + agents.size() + " 类 · 执行 "
                + executions + " · 权限待审批 " + permissionPending + " · 待处理 " + pending
                + " · " + rendererState
                + (replyStatus == null || replyStatus.isBlank() ? "" : " · " + replyStatus);
        SwingUtilities.invokeLater(() ->
        {
            updating = true;
            try
            {
                dndItem.setSelected(dnd);
                topItem.setSelected(alwaysOnTop);
            }
            finally
            {
                updating = false;
            }
            rendererItem.setText(rendererLabel);
            agentItem.setText(agentSummary);
            trayIcon.setToolTip(tooltip);
        });
    }

    private String agentSummary(java.util.List<AgentSnapshot> agents)
    {
        if (agents.isEmpty())
        {
            return "后台 Agent：暂无";
        }
        StringBuilder builder = new StringBuilder("后台 Agent：");
        for (int index = 0; index < agents.size(); index++)
        {
            AgentSnapshot agent = agents.get(index);
            if (index > 0)
            {
                builder.append("；");
            }
            builder.append(agent.displayName()).append(' ').append(agent.panelStatusText());
            if (agent.runningCount() > 0)
            {
                builder.append(" 执行数 ").append(agent.runningCount());
            }
            if (agent.permissionPendingCount() > 0)
            {
                builder.append(" 权限待审批 ").append(agent.permissionPendingCount());
            }
        }
        return builder.toString();
    }

    /**
     * Removes the tray icon.
     */
    public void dispose()
    {
        if (!installed)
        {
            return;
        }
        installed = false;
        stopOutsideWatcher();
        if (trayIcon != null)
        {
            SystemTray.getSystemTray().remove(trayIcon);
            trayIcon = null;
        }
        SwingUtilities.invokeLater(() ->
        {
            if (menu != null)
            {
                menu.setVisible(false);
                menu = null;
            }
            if (popupHost != null)
            {
                popupHost.dispose();
                popupHost = null;
            }
        });
    }
}
