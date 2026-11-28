package client;

import java.awt.*;
import java.awt.event.*;
import javax.swing.*;


final class WindowChrome extends JLayeredPane {
    static final int PROFILE_HEIGHT = 88;
    private final JFrame frame;
    private final JPanel content;
    private final JPanel top = new JPanel(new BorderLayout());
    private final JPanel controls = new JPanel(new GridLayout(1, 0, 4, 0));
    private final JPanel grip = new JPanel();
    private final JPanel profileArea = new JPanel(new BorderLayout());
    private final JLabel profile = new JLabel();
    private final JLabel avatar = new JLabel();
    private final JLabel coins = new JLabel();
    private final JLabel firstPlaces = new JLabel();
    private final JPanel profileBadge = new JPanel(new BorderLayout());
    private final JPanel avatarBox = new JPanel(new BorderLayout());
    private final LoginPanel login;
    private ProfilePhoto photo;
    private UiSize uiSize = UiSize.NORMAL;
    private final JButton fullscreen;
    private final LoginSettings settingsOverlay;
    private final JButton settings;
    private final JButton shop;
    private final LoginMusic music;
    private final Icon enterFullscreen;
    private final Icon exitFullscreen = pixelIcon(
        "...########", "...#......#", "...#......#", "########..#", "#......#..#", "#......#..#",
        "#......#..#", "#......####", "#......#...", "#......#...", "########...");
    private static final String[] CLOSE_SHAPE = {
        "#.........#", ".#.......#.", "..#.....#..", "...#...#...", "....#.#....", ".....#.....",
        "....#.#....", "...#...#...", "..#.....#..", ".#.......#.", "#.........#"
    };

    static Icon closeIcon() { return pixelIcon(CLOSE_SHAPE); }

    private GraphicsDevice fullscreenDevice;
    private Dimension windowedSize;
    private Dimension windowedMinimum;

    WindowChrome(JFrame frame, JPanel content, LoginPanel login, LoginMusic music,
                 java.util.function.Consumer<UiSize> changeUiSize,
                 java.util.function.Consumer<java.util.function.Consumer<String>> reload, Runnable leaveGame,
                 Runnable openShop) {
        this.frame = frame;
        this.content = content;
        this.login = login;
        this.music = music;
        music.setWindowActive(frame.isFocused());
        frame.addWindowFocusListener(new WindowAdapter() {
            @Override public void windowGainedFocus(WindowEvent event) { updateMusicFocus(); }
            @Override public void windowLostFocus(WindowEvent event) { music.setWindowActive(false); }
        });
        frame.addWindowStateListener(event -> updateMusicFocus());
        add(content, DEFAULT_LAYER);
        top.setOpaque(false);
        controls.setOpaque(false);
        settings = control(login, "Cài đặt", null,
            "...........", "...........", "...###.....", "####.######", "...###.....", "...........",
            "......###..", "#######.###", "......###..", "...........", "...........");
        settingsOverlay = new LoginSettings(login, music, settings, changeUiSize, reload, leaveGame);
        add(settingsOverlay, MODAL_LAYER);
        settings.addActionListener(event -> settingsOverlay.open());
        controls.add(settings);
        controls.add(control(login, "Thu nhỏ", () -> {
            leaveFullscreen();
            frame.setExtendedState(Frame.ICONIFIED);
        }, "...........", "...........", "...........", "...........", "...........", "###########",
            "...........", "...........", "...........", "...........", "..........."));
        fullscreen = control(login, "Toàn màn hình", this::toggleFullscreen,
            "###########", "#.........#", "#.........#", "#.........#", "#.........#", "#.........#",
            "#.........#", "#.........#", "#.........#", "#.........#", "###########");
        enterFullscreen = fullscreen.getIcon();
        controls.add(fullscreen);
        controls.add(control(login, "Đóng", () -> frame.dispatchEvent(new WindowEvent(frame, WindowEvent.WINDOW_CLOSING)),
            CLOSE_SHAPE));
        var controlArea = new JPanel(new BorderLayout());
        controlArea.setOpaque(false);
        controlArea.setBorder(BorderFactory.createEmptyBorder(6, 0, 4, 8));
        controlArea.add(controls, BorderLayout.NORTH);
        top.add(controlArea, BorderLayout.EAST);
        profileArea.setOpaque(false);
        profileArea.setBorder(BorderFactory.createEmptyBorder(6, 8, 4, 0));
        profileArea.setVisible(false);
        profile.putClientProperty(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
        profile.putClientProperty("html.disable", true);
        coins.putClientProperty(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
        firstPlaces.putClientProperty(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
        avatar.setPreferredSize(new Dimension(64, 64));
        avatar.setHorizontalAlignment(SwingConstants.CENTER);
        avatar.setOpaque(true);
        var details = new JPanel(new GridLayout(2, 1, 0, 2));
        details.setOpaque(false);
        details.add(profile);
        var stats = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        stats.setOpaque(false);
        stats.add(coins);
        stats.add(Box.createHorizontalStrut(14));
        stats.add(firstPlaces);
        details.add(stats);
        var center = new JPanel(new GridBagLayout());
        center.setOpaque(false);
        center.add(details);
        avatarBox.add(avatar, BorderLayout.CENTER);
        profileBadge.add(center, BorderLayout.CENTER);
        var profileRow = new JPanel(new BorderLayout(7, 0));
        profileRow.setOpaque(false);
        profileRow.add(avatarBox, BorderLayout.WEST);
        profileRow.add(profileBadge, BorderLayout.CENTER);
        shop = control(login, "Cửa hàng", openShop,
            "..#######..", "..#.#.#.#..", ".#.#.#.#.#.", ".#########.", ".#.#.#.#.#.",
            "..#######..", "..#.....#..", "..#...#.#..", "..#...#.#..", "..#######..", "...........");
        shop.putClientProperty("iconZoom", 2d);
        var shopSlot = new JPanel(new BorderLayout());
        shopSlot.setOpaque(false);
        shopSlot.add(shop, BorderLayout.NORTH);
        profileRow.add(shopSlot, BorderLayout.EAST);
        profileArea.add(profileRow, BorderLayout.NORTH);
        top.add(profileArea, BorderLayout.WEST);
        styleProfile();
        getInputMap(WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "exitFullscreen");
        getActionMap().put("exitFullscreen", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { leaveFullscreen(); }
            @Override public boolean isEnabled() { return isFullscreen(); }
        });
        frame.addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent event) { leaveFullscreen(); }
        });
        var dragArea = new JPanel();
        dragArea.setOpaque(false);
        installDrag(dragArea);
        top.add(dragArea, BorderLayout.CENTER);
        add(top, PALETTE_LAYER);
        grip.setOpaque(false);
        grip.setCursor(Cursor.getPredefinedCursor(Cursor.SE_RESIZE_CURSOR));
        installResize();
        add(grip, PALETTE_LAYER);
        login.addPropertyChangeListener("background", event -> {
            controls.repaint();
            styleProfile();
            shop.repaint();
        });
    }

    void setProfile(String player, ProfilePhoto photo, int balance, long wins, UiSize size) {
        this.photo = photo;
        profile.setText("Tên: " + player);
        updateBalance(balance);
        updateFirstPlaces(wins);
        resizeProfile(size);
    }

    void updateBalance(int balance) {
        coins.setText("Số dư: " + balance + "$");
    }

    void updateFirstPlaces(long count) {
        firstPlaces.setText("Ván về nhất: " + (count > 999 ? "999+" : Long.toString(count)));
    }

    void resizeProfile(UiSize size) {
        uiSize = size;
        settingsOverlay.setUiSize(size);
        size.apply(controls);
        ((GridLayout) controls.getLayout()).setHgap(size.pixels(4));
        revalidate();
        profile.setFont(login.controlFont().deriveFont((float) Math.max(13, size.pixels(17))));
        coins.setFont(login.controlFont().deriveFont((float) Math.max(12, size.pixels(14))));
        firstPlaces.setFont(coins.getFont());
        int avatarSize = size.pixels(64);
        avatar.setPreferredSize(new Dimension(avatarSize, avatarSize));
        int shopSide = (avatarBox.getPreferredSize().height + 1) / 2;
        shop.setPreferredSize(new Dimension(shopSide, shopSide));
        Icon icon = ProfilePhoto.icon(photo, avatarSize);
        if (icon == null) icon = ProfilePhoto.personIcon(Color.WHITE, size.pixels(22));
        avatar.setIcon(icon);
    }

    void showProfile(boolean visible) {
        profileArea.setVisible(visible);
        revalidate();
        repaint();
    }

    private void styleProfile() {
        Color fill = login.windowControlFill();
        profileBadge.setBackground(fill);
        avatarBox.setBackground(fill);
        avatarBox.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(login.windowControlLine()),
            BorderFactory.createEmptyBorder(4, 4, 4, 4)));
        avatar.setBackground(login.color(LoginPanel.Tone.INPUT));
        avatar.setForeground(LoginPanel.readableText(avatar.getBackground()));
        Color text = LoginPanel.readableText(fill);
        profile.setForeground(text);
        firstPlaces.setForeground(text);
        coins.setForeground(LoginPanel.coinText(fill));
        profileBadge.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(login.windowControlLine()),
            BorderFactory.createEmptyBorder(3, 9, 3, 9)));
    }

    private void updateMusicFocus() {
        music.setWindowActive(frame.isFocused() && (frame.getExtendedState() & Frame.ICONIFIED) == 0);
    }

    void setGameActive(boolean playing) {
        settingsOverlay.setInGame(playing);
        updateMusicFocus();
        music.setVisible(!playing);
    }

    @Override public void doLayout() {
        content.setBounds(0, 0, getWidth(), getHeight());
        settingsOverlay.setBounds(0, 0, getWidth(), getHeight());
        int margin = LobbyPanel.sideMargin(uiSize, getWidth());
        if (profileArea.getInsets().left != margin) {
            profileArea.setBorder(BorderFactory.createEmptyBorder(6, margin, 4, 0));
        }
        int controlHeight = controls.getPreferredSize().height + 10;
        top.setBounds(0, 0, getWidth(), profileArea.isVisible()
            ? Math.max(uiSize.pixels(PROFILE_HEIGHT), controlHeight) : controlHeight);
        grip.setBounds(getWidth() - 12, getHeight() - 12, 12, 12);
    }

    private void toggleFullscreen() {
        if (isFullscreen()) {
            leaveFullscreen();
        } else {
            enterFullscreen();
        }
    }

    void enterFullscreen() {
        if (isFullscreen()) return;
        windowedSize = frame.getSize();
        windowedMinimum = frame.getMinimumSize();
        fullscreenDevice = frame.getGraphicsConfiguration().getDevice();
        fullscreenDevice.setFullScreenWindow(frame);
        updateFullscreenControls();
    }

    private void leaveFullscreen() {
        if (!isFullscreen()) return;
        GraphicsConfiguration configuration = fullscreenDevice.getDefaultConfiguration();
        fullscreenDevice.setFullScreenWindow(null);
        fullscreenDevice = null;
        Rectangle screen = configuration.getBounds();
        Insets reserved = Toolkit.getDefaultToolkit().getScreenInsets(configuration);
        Dimension minimum = UiSize.automatic() ? windowedMinimum : frame.getMinimumSize();
        if (UiSize.automatic()) frame.setMinimumSize(minimum);
        frame.setBounds(centeredWindow(screen, reserved, windowedSize, minimum));
        updateFullscreenControls();
    }

    static Rectangle centeredWindow(Rectangle screen, Insets reserved, Dimension size, Dimension minimum) {
        screen = new Rectangle(screen);
        screen.x += reserved.left;
        screen.y += reserved.top;
        screen.width -= reserved.left + reserved.right;
        screen.height -= reserved.top + reserved.bottom;
        int width = Math.min(screen.width, Math.max(minimum.width, size.width));
        int height = Math.min(screen.height, Math.max(minimum.height, size.height));
        return new Rectangle(screen.x + (screen.width - width) / 2, screen.y + (screen.height - height) / 2,
            width, height);
    }

    private boolean isFullscreen() {
        return fullscreenDevice != null && fullscreenDevice.getFullScreenWindow() == frame;
    }

    private void updateFullscreenControls() {
        boolean active = isFullscreen();
        fullscreen.setIcon(active ? exitFullscreen : enterFullscreen);
        String label = active ? "Thoát toàn màn hình" : "Toàn màn hình";
        fullscreen.setToolTipText(label);
        fullscreen.getAccessibleContext().setAccessibleName(label);
        grip.setVisible(!active);
    }

    private void installDrag(JPanel handle) {
        var drag = new MouseAdapter() {
            private Point offset;

            @Override public void mousePressed(MouseEvent event) {
                offset = SwingUtilities.isLeftMouseButton(event) && !isFullscreen() ? SwingUtilities.convertPoint(handle, event.getPoint(), WindowChrome.this) : null;
            }

            @Override public void mouseDragged(MouseEvent event) {
                if (offset != null && !isFullscreen())
                    frame.setLocation(event.getXOnScreen() - offset.x, event.getYOnScreen() - offset.y);
            }

            @Override public void mouseClicked(MouseEvent event) {
                if (SwingUtilities.isLeftMouseButton(event) && event.getClickCount() == 2) toggleFullscreen();
            }
        };
        handle.addMouseListener(drag);
        handle.addMouseMotionListener(drag);
    }

    private void installResize() {
        var resize = new MouseAdapter() {
            private Point start;
            private Dimension size;

            @Override public void mousePressed(MouseEvent event) {
                start = SwingUtilities.isLeftMouseButton(event) ? event.getLocationOnScreen() : null;
                size = frame.getSize();
            }

            @Override public void mouseDragged(MouseEvent event) {
                if (start == null || isFullscreen()) return;
                Dimension minimum = frame.getMinimumSize();
                frame.setSize(Math.max(minimum.width, size.width + event.getXOnScreen() - start.x),
                    Math.max(minimum.height, size.height + event.getYOnScreen() - start.y));
            }
        };
        grip.addMouseListener(resize);
        grip.addMouseMotionListener(resize);
    }

    private JButton control(LoginPanel login, String label, Runnable action, String... shape) {
        var button = new JButton(pixelIcon(shape)) {
            @Override protected void paintComponent(Graphics graphics) {
                graphics.setColor(login.windowControlFill());
                graphics.fillRect(0, 0, getWidth(), getHeight());
                graphics.setColor(login.windowControlLine());
                graphics.drawRect(0, 0, getWidth() - 1, getHeight() - 1);
                var iconGraphics = (Graphics2D) graphics.create();
                double factor = uiSize.factor();
                if (getClientProperty("iconZoom") instanceof Double zoom) factor *= zoom;
                iconGraphics.translate((getWidth() - getIcon().getIconWidth() * factor) / 2,
                    (getHeight() - getIcon().getIconHeight() * factor) / 2);
                iconGraphics.scale(factor, factor);
                getIcon().paintIcon(this, iconGraphics, 0, 0);
                iconGraphics.dispose();
            }

            @Override public Color getForeground() {
                return LoginPanel.readableText(login.windowControlFill());
            }
        };
        button.setPreferredSize(new Dimension(32, 26));
        button.setFocusPainted(false);
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        button.setContentAreaFilled(false);
        button.setBorderPainted(false);
        button.setToolTipText(label);
        button.getAccessibleContext().setAccessibleName(label);
        if (action != null) button.addActionListener(event -> action.run());
        return button;
    }

    static Icon pixelIcon(String... rows) {
        return new Icon() {
            @Override public int getIconWidth() { return 11; }
            @Override public int getIconHeight() { return 11; }
            @Override public void paintIcon(Component component, Graphics graphics, int x, int y) {
                graphics.setColor(component.getForeground());
                for (int row = 0; row < rows.length; row++) {
                    for (int col = 0; col < rows[row].length(); col++) {
                        if (rows[row].charAt(col) == '#') graphics.fillRect(x + col, y + row, 1, 1);
                    }
                }
            }
        };
    }
}
