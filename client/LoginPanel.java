package client;

import java.awt.*;
import java.awt.geom.AffineTransform;

import java.awt.event.HierarchyEvent;
import java.io.IOException;
import java.nio.file.Path;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.prefs.Preferences;
import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.plaf.basic.BasicSpinnerUI;

final class LoginPanel extends JPanel {
    enum Tone { PANEL, STRIP, INPUT, TEXT, ACCENT, LINE, HEADER, PRIMARY, SECONDARY }
    private static final Color[] LOGO = {
        new Color(0xff494c), new Color(0xffcf35), new Color(0x63db70), new Color(0x6e9fff)
    };

    private final java.util.List<LoginSky.Scene> skies;
    private final java.util.List<Runnable> themeUpdates = new java.util.ArrayList<>();
    private final java.util.List<String> cardColors = new java.util.ArrayList<>(java.util.List.of("R", "B", "G", "Y"));
    private int skyIndex = -1;
    private UiSize uiSize = UiSize.NORMAL;
    private LoginSky.Scene sky;


    private final Font pixelFont;
    private final JTextField host;
    private final JSpinner port;
    private final JTextField username;
    private ProfilePhoto pendingPhoto;
    private boolean photoChanged;
    private boolean photoLoading;
    private final JLabel feedback = new JLabel() {
        @Override public JToolTip createToolTip() { return pixelTooltip(this); }
    };
    private final JLabel latency = new JLabel("— ms", SwingConstants.RIGHT);
    private boolean measuringLatency;
    private Timer latencyTimer;
    private boolean connected;
    private String connectionStatus = "";
    private final JCheckBox remember = new JCheckBox("Ghi nhớ máy chủ và tài khoản");
    private final Preferences preferences = Preferences.userNodeForPackage(LoginPanel.class);

    LoginPanel(Path assets, Sprites sprites, JTextField host, JSpinner port, JTextField username,
               JPasswordField password, Consumer<String> authenticate) {
        super(new GridBagLayout());
        this.host = host;
        this.port = port;
        this.username = username;
        pixelFont = load(assets);
        skies = LoginSky.load(assets);
        nextSky();
        restore();

        var content = new JPanel(new BorderLayout(0, 14));
        content.setOpaque(false);
        var header = new JPanel(new BorderLayout());
        background(header, Tone.HEADER);
        theme(() -> header.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(color(Tone.LINE)), padding(9, 13))));
        JLabel title = label("UNOPIXEL  /  CHƠI QUA MẠNG", Tone.TEXT, 12);
        JLabel protocol = label("TCP", Tone.TEXT, 12);
        theme(() -> {
            Color text = readableText(color(Tone.HEADER));
            title.setForeground(text);
            protocol.setForeground(text);
        });
        header.add(title, BorderLayout.WEST);
        header.add(protocol, BorderLayout.EAST);
        content.add(header, BorderLayout.NORTH);

        var columns = new JPanel(new BorderLayout(15, 0));
        columns.setOpaque(false);
        var art = new Artwork(sprites);
        art.setPreferredSize(new Dimension(268, 360));
        columns.add(art, BorderLayout.WEST);
        columns.add(form(password, authenticate), BorderLayout.CENTER);
        content.add(columns, BorderLayout.CENTER);

        var constraints = new GridBagConstraints();
        constraints.insets = new Insets(16, 20, 16, 20);
        add(content, constraints);
        applyPixelText(this);
        monitorLatency(((JSpinner.DefaultEditor) port.getEditor()).getTextField());
        setFeedback("Sẵn sàng kết nối");
    }

    private JPanel form(JPasswordField password, Consumer<String> authenticate) {
        var form = new StripedPanel(new GridBagLayout());
        background(form, Tone.PANEL);
        form.setPreferredSize(new Dimension(412, 372));
        theme(() -> form.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(color(Tone.LINE)), padding(13, 15))));
        var row = new GridBagConstraints();
        row.gridx = 0;
        row.weightx = 1;
        row.fill = GridBagConstraints.HORIZONTAL;
        row.insets = new Insets(0, 0, 8, 0);
        row.gridy = 0;
        form.add(section("MÁY CHỦ TRÒ CHƠI"), row);
        styleField(host, Tone.TEXT, true);
        host.setColumns(0);
        port.setUI(new BasicSpinnerUI() {
            @Override protected Component createNextButton() {
                JButton button = portArrow(true);
                installNextButtonListeners(button);
                return button;
            }

            @Override protected Component createPreviousButton() {
                JButton button = portArrow(false);
                installPreviousButtonListeners(button);
                return button;
            }
        });
        var portEditor = new JSpinner.NumberEditor(port, "0");
        port.setEditor(portEditor);
        var portInput = portEditor.getTextField();
        styleField(portInput, Tone.TEXT, true);
        portInput.setHorizontalAlignment(JTextField.CENTER);
        port.setBorder(BorderFactory.createEmptyBorder());
        port.setOpaque(false);
        port.setPreferredSize(new Dimension(92, host.getPreferredSize().height));
        port.putClientProperty("fitPort", true);

        var address = new JPanel(new BorderLayout(9, 0));
        address.setOpaque(false);
        address.add(field("ĐỊA CHỈ MÁY CHỦ", host, host), BorderLayout.CENTER);
        address.add(field("CỔNG", port, portInput), BorderLayout.EAST);
        row.gridy++;
        row.insets = new Insets(0, 0, 16, 0);
        form.add(address, row);

        row.gridy++;
        row.insets = new Insets(0, 0, 10, 0);
        var fields = new JPanel(new GridBagLayout());
        fields.setOpaque(false);
        var accountRow = new GridBagConstraints();
        accountRow.gridx = 0;
        accountRow.weightx = 1;
        accountRow.weighty = 1;
        accountRow.fill = GridBagConstraints.BOTH;
        accountRow.insets = new Insets(0, 0, 10, 0);
        fields.add(section("THÔNG TIN TÀI KHOẢN"), accountRow);
        styleField(username, Tone.TEXT, true);
        username.setColumns(0);
        accountRow.gridy = 1;
        accountRow.insets = new Insets(0, 0, 8, 0);
        username.getAccessibleContext().setAccessibleName("TÊN ĐĂNG NHẬP");
        fields.add(username, accountRow);

        styleField(password, Tone.TEXT, false);
        password.setColumns(0);
        char hidden = password.getEchoChar();
        var openEye = pixels("...###...", ".##...##.", "##..#..##", ".##...##.", "...###...");
        var closedEye = pixels(".........", "#.......#", ".##...##.", "...###...", "..#.#.#..");
        JButton visibility = iconButton(closedEye, "Hiện mật khẩu", new Dimension(32, 24), false, 0);
        visibility.addActionListener(event -> {
            boolean show = password.echoCharIsSet();
            password.setEchoChar(show ? (char) 0 : hidden);
            visibility.setIcon(show ? openEye : closedEye);
            String label = show ? "Ẩn mật khẩu" : "Hiện mật khẩu";
            visibility.setToolTipText(label);
            visibility.getAccessibleContext().setAccessibleName(label);
        });
        var passwordRow = new JPanel(new BorderLayout());
        background(passwordRow, Tone.INPUT);
        theme(() -> passwordRow.setBorder(BorderFactory.createLineBorder(color(Tone.LINE))));
        passwordRow.add(password, BorderLayout.CENTER);
        passwordRow.add(visibility, BorderLayout.EAST);
        accountRow.gridy = 2;
        accountRow.weighty = 0;
        accountRow.insets = new Insets(0, 0, 0, 0);
        password.getAccessibleContext().setAccessibleName("MẬT KHẨU");
        fields.add(passwordRow, accountRow);

        var account = new JPanel(new BorderLayout(9, 0));
        account.setOpaque(false);
        account.add(fields, BorderLayout.CENTER);
        account.add(photoColumn(passwordRow), BorderLayout.EAST);
        row.insets = new Insets(0, 0, 12, 0);
        form.add(account, row);

        remember.setOpaque(false);
        remember.setFocusPainted(false);
        theme(() -> remember.setForeground(color(Tone.TEXT)));
        remember.setFont(pixelFont.deriveFont(12f));
        row.gridy++;
        row.insets = new Insets(0, 0, 12, 0);
        form.add(remember, row);

        var actions = new JPanel(new GridLayout(1, 2, 9, 0));
        actions.setOpaque(false);
        JButton register = action("ĐĂNG KÝ", Tone.SECONDARY);
        JButton login = action("ĐĂNG NHẬP", Tone.PRIMARY);
        register.addActionListener(event -> authenticate.accept("REGISTER"));
        login.addActionListener(event -> authenticate.accept("LOGIN"));
        password.addActionListener(event -> login.doClick());
        username.addActionListener(event -> password.requestFocusInWindow());
        actions.add(register);
        actions.add(login);
        row.gridy++;
        row.insets = new Insets(0, 0, 10, 0);
        form.add(actions, row);

        var status = new JPanel(new BorderLayout(8, 0));
        background(status, Tone.INPUT);
        status.setBorder(padding(6, 8));
        status.setPreferredSize(new Dimension(200, 29));
        theme(() -> {
            feedback.setForeground(color(Tone.ACCENT));
            latency.setForeground(color(Tone.ACCENT));
        });
        feedback.setFont(pixelFont.deriveFont(12f));
        latency.setFont(pixelFont.deriveFont(12f));
        latency.getAccessibleContext().setAccessibleName("Độ trễ TCP tới máy chủ");
        status.add(feedback, BorderLayout.CENTER);
        status.add(latency, BorderLayout.EAST);
        row.gridy++;
        row.insets = new Insets(0, 0, 0, 0);
        form.add(status, row);
        return form;
    }

    private JPanel photoColumn(JPanel passwordRow) {
        var preview = new JPanel() {
            @Override public Dimension getPreferredSize() {
                int edge = port.getPreferredSize().width;
                return new Dimension(edge, edge);
            }

            @Override protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                int edge = Math.min(getWidth(), getHeight());
                if (edge < 2) return;
                int x = (getWidth() - edge) / 2, y = (getHeight() - edge) / 2;
                graphics.setColor(color(Tone.INPUT));
                graphics.fillRect(x, y, edge, edge);
                ProfilePhoto image = pendingPhoto;
                if (image != null) {
                    image.paint(graphics, this, x + 1, y + 1, edge - 2);
                } else ProfilePhoto.paintPlaceholder(graphics, this, x, y, edge);
                graphics.setColor(color(Tone.LINE));
                graphics.drawRect(x, y, edge - 1, edge - 1);
            }
        };
        preview.setOpaque(false);
        preview.setPreferredSize(new Dimension(88, 88));
        preview.getAccessibleContext().setAccessibleName("Ảnh hồ sơ");
        var upload = action("Tải ảnh", Tone.SECONDARY);
        theme(() -> upload.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(color(Tone.LINE)), padding(3, 7))));
        upload.addActionListener(event -> choosePhoto(upload, preview));
        var uploadRow = new JPanel(new BorderLayout()) {
            @Override public Dimension getPreferredSize() {
                return new Dimension(port.getPreferredSize().width, passwordRow.getPreferredSize().height);
            }
        };
        uploadRow.setOpaque(false);
        uploadRow.add(upload);
        var column = new JPanel(new BorderLayout(0, 4));
        column.setOpaque(false);
        column.add(preview, BorderLayout.CENTER);
        column.add(uploadRow, BorderLayout.SOUTH);
        pendingPhoto = ProfilePhoto.load(username.getText().strip());
        username.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override public void insertUpdate(javax.swing.event.DocumentEvent event) { refresh(); }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent event) { refresh(); }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent event) { refresh(); }
            private void refresh() {
                if (!photoChanged && !photoLoading) pendingPhoto = ProfilePhoto.load(username.getText().strip());
                preview.repaint();
            }
        });
        return column;
    }

    private void choosePhoto(JButton upload, JPanel preview) {
        JRootPane root = getRootPane();
        if (root == null) return;
        Component previousGlass = root.getGlassPane();
        Runnable dismiss = () -> {
            root.getGlassPane().setVisible(false);
            root.setGlassPane(previousGlass);
            upload.requestFocusInWindow();
        };
        var picker = new ProfilePhotoPicker(this, uiSize, path -> {
            dismiss.run();
            photoLoading = true;
            upload.setEnabled(false);
            new SwingWorker<ProfilePhoto, Void>() {
                @Override protected ProfilePhoto doInBackground() throws IOException {
                    return ProfilePhoto.read(path);
                }
                @Override protected void done() {
                    photoLoading = false;
                    upload.setEnabled(true);
                    try {
                        pendingPhoto = get();
                        photoChanged = true;
                        preview.repaint();
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    } catch (ExecutionException ex) {
                        setFeedback("Không đọc được ảnh hồ sơ.");
                    }
                }
            }.execute();
        }, dismiss);
        root.setGlassPane(picker);
        picker.setVisible(true);
        picker.focusPicker();
    }

    boolean photoLoading() { return photoLoading; }

    ProfilePhoto profilePhoto(String player) {
        if (!photoChanged) return ProfilePhoto.load(player);
        photoChanged = false;
        try {
            ProfilePhoto.save(player, pendingPhoto);
        } catch (IOException ex) {
            System.err.println("Could not save profile photo: " + ex.getMessage());
        }
        return pendingPhoto;
    }

    @Override public void paint(Graphics graphics) {
        var g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
            super.paint(g);
        } finally {
            g.dispose();
        }
    }

    private static void applyPixelText(Component component) {
        if (component instanceof JComponent swing) {
            swing.putClientProperty(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) applyPixelText(child);
        }
    }

    private JToolTip pixelTooltip(JComponent owner) {
        var tooltip = new JToolTip();
        tooltip.setComponent(owner);
        tooltip.setFont(pixelFont.deriveFont(12f));
        tooltip.setBackground(color(Tone.INPUT));
        tooltip.setForeground(color(Tone.TEXT));
        tooltip.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(color(Tone.LINE)), padding(4, 7)));
        applyPixelText(tooltip);
        return tooltip;
    }

    void nextSky() {
        int preferred = preferredSky();
        int next = (skyIndex + 1) % skies.size();
        for (int i = 0; preferred != 0 && i < skies.size(); i++) {
            if (skies.get(i).id() == preferred) {
                next = i;
                break;
            }
        }
        setSky(next);
    }

    java.util.List<LoginSky.Scene> availableSkies() { return java.util.List.copyOf(skies); }

    void setUiSize(UiSize size) {
        uiSize = size;
        size.apply(this);
    }

    int currentSky() { return sky.id(); }

    int preferredSky() { return preferences.getInt("loginSky", 0); }

    void chooseSky(int id) {
        preferences.putInt("loginSky", id);
        nextSky();
    }

    private void setSky(int index) {
        skyIndex = index;
        sky = skies.get(index);
        java.util.Collections.shuffle(cardColors);
        setBackground(sky.skyColor());
        themeUpdates.forEach(Runnable::run);
        if (getComponentCount() > 0) uiSize.apply(this);
        repaint();
    }

    @Override protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        paintSky(graphics, getWidth(), getHeight());
    }

    void paintSky(Graphics graphics, int width, int height) {
        sky.paint(graphics, width, height);
    }

    private void theme(Runnable update) {
        themeUpdates.add(update);
        update.run();
    }

    private void background(JComponent component, Tone tone) {
        theme(() -> component.setBackground(color(tone)));
    }

    Color color(Tone tone) {
        Color base = sky.skyColor();
        boolean light = (base.getRed() * 299 + base.getGreen() * 587 + base.getBlue() * 114) >= 108_000;
        return switch (tone) {
            case PANEL -> LoginSky.blend(base, light ? Color.WHITE : new Color(0x151423), light ? 0.72 : 0.59);
            case STRIP -> LoginSky.blend(base, light ? Color.WHITE : new Color(0x30283a), 0.47);
            case INPUT -> LoginSky.blend(base, light ? Color.WHITE : new Color(0x10101b), light ? 0.88 : 0.74);
            case TEXT -> light ? new Color(0x1a2031) : new Color(0xf3efff);
            case ACCENT -> LoginSky.blend(base, light ? new Color(0x171628) : Color.WHITE, light ? 0.77 : 0.73);
            case LINE -> LoginSky.blend(base, light ? Color.BLACK : Color.WHITE, light ? 0.35 : 0.28);
            case HEADER -> LoginSky.blend(color(Tone.PANEL), Color.WHITE, 0.23);
            case PRIMARY -> LoginSky.blend(color(Tone.PANEL), Color.WHITE, 0.34);
            case SECONDARY -> LoginSky.blend(color(Tone.PANEL), Color.WHITE, 0.17);
        };
    }

    private void monitorLatency(JTextField portInput) {
        latencyTimer = new Timer(4000, event -> measureLatency(portInput));
        latencyTimer.setInitialDelay(0);
        var refresh = new Timer(350, event -> measureLatency(portInput));
        refresh.setRepeats(false);
        var edits = new javax.swing.event.DocumentListener() {
            @Override public void insertUpdate(javax.swing.event.DocumentEvent event) { changed(); }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent event) { changed(); }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent event) { }

            private void changed() {
                reportLatency(null);
                refresh.restart();
            }
        };
        host.getDocument().addDocumentListener(edits);
        portInput.getDocument().addDocumentListener(edits);
    }

    void monitorServer(boolean active, boolean connected) {
        boolean changed = this.connected != connected;
        this.connected = connected;
        if (!active) {
            latencyTimer.stop();
            return;
        }
        if (changed || !latencyTimer.isRunning()) reportLatency(null);
        if (!latencyTimer.isRunning()) latencyTimer.start();
    }

    String serverStatus() { return connectionStatus; }

    private void reportLatency(String value) {
        latency.setText(value == null ? "— ms" : value);
        String hostText = host.getText().strip();
        String portText = ((JSpinner.DefaultEditor) port.getEditor()).getTextField().getText().strip();
        String state = value == null ? (connected ? "Đã kết nối" : "Đang kiểm tra")
            : value.equals("— ms") ? "Không phản hồi"
            : (connected ? "Đã kết nối" : "Máy chủ phản hồi") + " · " + value;
        String updated = "Máy chủ  " + hostText + ":" + portText + "  •  " + state;
        String previous = connectionStatus;
        connectionStatus = updated;
        firePropertyChange("serverStatus", previous, updated);
    }

    private void measureLatency(JTextField portInput) {
        if (!latencyTimer.isRunning() || measuringLatency) return;
        String address = host.getText().strip();
        String portText = portInput.getText().strip();
        int serverPort;
        try {
            serverPort = Integer.parseInt(portText);
        } catch (NumberFormatException ex) {
            reportLatency("— ms");
            return;
        }
        if (address.isBlank() || serverPort < 1 || serverPort > 65535) {
            reportLatency("— ms");
            return;
        }

        measuringLatency = true;
        new SwingWorker<String, Void>() {
            @Override protected String doInBackground() {
                try (var probe = new Socket()) {
                    var endpoint = new InetSocketAddress(address, serverPort);
                    long start = System.nanoTime();
                    probe.connect(endpoint, 900);
                    return Math.max(1, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)) + " ms";
                } catch (IOException ex) {
                    return "— ms";
                }
            }

            @Override protected void done() {
                measuringLatency = false;
                if (!latencyTimer.isRunning()) return;
                if (!address.equals(host.getText().strip()) || !portText.equals(portInput.getText().strip())) {
                    measureLatency(portInput);
                    return;
                }
                try {
                    reportLatency(get());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException ex) {
                    reportLatency("— ms");
                }
            }
        }.execute();
    }

    void setFeedback(String text) {
        feedback.setText(text);
        feedback.setToolTipText(text);
    }

    void savePreferences() {
        if (remember.isSelected()) {
            preferences.put("host", host.getText().strip());
            preferences.putInt("port", (Integer) port.getValue());
            preferences.put("username", username.getText().strip());
        } else {
            preferences.remove("host");
            preferences.remove("port");
            preferences.remove("username");
        }
    }

    private void restore() {
        String savedHost = preferences.get("host", null);
        if (savedHost == null) return;
        if (host.getText().equals("127.0.0.1") && port.getValue().equals(5050)) {
            host.setText(savedHost);
            int savedPort = preferences.getInt("port", 5050);
            if (savedPort >= 1 && savedPort <= 65535) port.setValue(savedPort);
        }
        username.setText(preferences.get("username", ""));
        remember.setSelected(true);
    }

    private JPanel field(String title, JComponent field, JComponent input) {
        var group = new JPanel(new BorderLayout(0, 3));
        group.setOpaque(false);
        JLabel caption = label(title, Tone.ACCENT, 11);
        caption.setLabelFor(input);
        input.getAccessibleContext().setAccessibleName(title);
        group.add(caption, BorderLayout.NORTH);
        group.add(field, BorderLayout.CENTER);
        return group;
    }

    private JLabel section(String title) {
        JLabel section = label(title, Tone.TEXT, 12);
        section.setOpaque(true);
        background(section, Tone.STRIP);
        section.setBorder(padding(4, 8));
        return section;
    }

    private JLabel label(String value, Tone tone, int size) {
        var label = new JLabel(value);
        label.setFont(pixelFont.deriveFont((float) size));
        theme(() -> label.setForeground(color(tone)));
        return label;
    }

    static void paintHint(Graphics graphics, JTextField field, String hint) {
        if (field.getDocument().getLength() != 0) return;
        var g = graphics.create();
        g.setFont(field.getFont());
        g.setColor(LoginSky.blend(field.getForeground(), field.getBackground(), 0.34));
        var metrics = g.getFontMetrics();
        g.drawString(hint, field.getInsets().left + 2,
            (field.getHeight() - metrics.getHeight()) / 2 + metrics.getAscent());
        g.dispose();
    }

    private void styleField(JTextField field, Tone tone, boolean outlined) {
        field.setFont(pixelFont.deriveFont(13f));
        theme(() -> {
            field.setForeground(color(tone));
            field.setCaretColor(color(Tone.TEXT));
            field.setBackground(color(Tone.INPUT));
            field.setBorder(outlined ? BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(color(Tone.LINE)), padding(4, 7)) : padding(4, 7));
        });
    }

    private JButton portArrow(boolean increase) {
        Icon arrow = increase ? pixels("..#..", ".###.", "#####") : pixels("#####", ".###.", "..#..");
        String label = increase ? "Tăng cổng" : "Giảm cổng";
        JButton button = iconButton(arrow, label, new Dimension(26, 14), true, 4);
        button.setFocusable(false);
        theme(() -> button.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createEmptyBorder(0, 4, 0, 0),
            BorderFactory.createMatteBorder(1, 1, increase ? 0 : 1, 1, color(Tone.LINE)))));
        return button;
    }

    private JButton iconButton(Icon icon, String label, Dimension size, boolean highlight, int leftGap) {
        JButton button = new JButton(icon) {
            @Override public JToolTip createToolTip() { return pixelTooltip(this); }

            @Override protected void paintComponent(Graphics graphics) {
                var model = getModel();
                graphics.setColor(highlight && (model.isPressed() || model.isRollover() || hasFocus())
                    ? color(Tone.STRIP) : color(Tone.INPUT));
                graphics.fillRect(leftGap, 0, getWidth() - leftGap, getHeight());
                super.paintComponent(graphics);
            }
        };
        button.setContentAreaFilled(false);
        button.setFocusPainted(false);
        button.setRolloverEnabled(true);
        button.setBorder(padding(0, 0));
        button.setPreferredSize(size);
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        button.setToolTipText(label);
        button.getAccessibleContext().setAccessibleName(label);
        theme(() -> button.repaint());
        return button;
    }

    private Icon pixels(String... rows) {
        return new Icon() {
            @Override public int getIconWidth() { return rows[0].length() * 2; }
            @Override public int getIconHeight() { return rows.length * 2; }
            @Override public void paintIcon(Component component, Graphics graphics, int x, int y) {
                graphics.setColor(color(component.isEnabled() ? Tone.TEXT : Tone.LINE));
                for (int row = 0; row < rows.length; row++) {
                    for (int col = 0; col < rows[row].length(); col++) {
                        if (rows[row].charAt(col) == '#') graphics.fillRect(x + col * 2, y + row * 2, 2, 2);
                    }
                }
            }
        };
    }

    Color windowControlFill() { return color(Tone.HEADER); }

    Color windowControlLine() { return color(Tone.LINE); }

    Font controlFont() { return pixelFont.deriveFont(12f); }

    static Color readableText(Color fill) {
        return luminance(fill) >= 0.179 ? Color.BLACK : Color.WHITE;
    }

    static Color coinText(Color fill) {
        Color cardYellow = new Color(0xffca02);
        Color endpoint = readableText(fill);
        double background = luminance(fill) + .05;
        for (int step = 0; step < 50; step++) {
            Color candidate = LoginSky.blend(cardYellow, endpoint, step / 50.0);
            double foreground = luminance(candidate) + .05;
            if (Math.max(background, foreground) / Math.min(background, foreground) >= 4.5)
                return candidate;
        }
        return endpoint;
    }

    private static double luminance(Color color) {
        return 0.2126 * linear(color.getRed()) + 0.7152 * linear(color.getGreen())
            + 0.0722 * linear(color.getBlue());
    }

    private static double linear(int value) {
        double channel = value / 255.0;
        return channel <= 0.04045 ? channel / 12.92 : Math.pow((channel + 0.055) / 1.055, 2.4);
    }

    private JButton action(String text, Tone tone) {
        var button = new JButton(text) {
            @Override protected void paintComponent(Graphics graphics) {
                graphics.setColor(getBackground());
                graphics.fillRect(0, 0, getWidth(), getHeight());
                super.paintComponent(graphics);
            }
        };
        button.setFont(pixelFont.deriveFont(12f));
        button.setContentAreaFilled(false);
        button.setFocusPainted(false);
        button.setRolloverEnabled(true);
        Runnable updateColors = () -> {
            Color base = color(tone);
            Color fill = button.getModel().isRollover() || button.getModel().isPressed()
                ? LoginSky.blend(base, color(Tone.STRIP), 0.72) : base;
            button.setForeground(readableText(fill));
            button.setBackground(fill);
        };
        button.getModel().addChangeListener(event -> updateColors.run());
        theme(() -> {
            updateColors.run();
            button.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(color(Tone.LINE)), padding(9, 10)));
        });
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return button;
    }

    private static Border padding(int vertical, int horizontal) {
        return BorderFactory.createEmptyBorder(vertical, horizontal, vertical, horizontal);
    }

    private static Font load(Path assets) {
        try {
            Path fontPath = assets.resolve("fonts/space-mono-bold.ttf");
            if (!java.nio.file.Files.isRegularFile(fontPath)) fontPath = assets.resolve("fonts/SpaceMono-Bold.ttf");
            Font font = Font.createFont(Font.TRUETYPE_FONT, fontPath.toFile());
            if (font.canDisplayUpTo("ĐĂNG NHẬP • MẬT KHẨU") == -1) return font;
        } catch (IOException | FontFormatException ignored) {
            // The logical font keeps the form usable with incomplete asset packs.
        }
        return new Font(Font.MONOSPACED, Font.BOLD, 12);
    }

    class StripedPanel extends JPanel {
        StripedPanel(LayoutManager layout) { super(layout); }

        @Override protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            graphics.setColor(LoginSky.blend(color(Tone.PANEL), color(Tone.LINE), 0.12));
            for (int x = 2; x < getWidth() - 1; x += 4)
                graphics.drawLine(x, 1, x, getHeight() - 2);
        }
    }

    void paintBrand(Graphics2D g, int left, int baseline, int centeredWidth) {
        boolean centered = centeredWidth > 0;
        g.setFont(pixelFont.deriveFont((float) uiSize.pixels(centered ? 34 : 28)));
        String brand = "PIXELUNO";
        int x = centered ? left + (centeredWidth - g.getFontMetrics().stringWidth(brand)) / 2 : left;
        for (int i = 0; i < brand.length(); i++) {
            char letter = brand.charAt(i);
            g.setColor(new Color(0x18, 0x15, 0x26, 195));
            g.drawString(String.valueOf(letter), x + 2, baseline + 2);
            g.setColor(LOGO[i % LOGO.length]);
            g.drawString(String.valueOf(letter), x, baseline);
            x += g.getFontMetrics().charWidth(letter);
        }
        Font caption = pixelFont.deriveFont((float) uiSize.pixels(13));
        String tagline = "UNO nhưng LowPixel";
        int captionX = centered ? left + (centeredWidth - g.getFontMetrics(caption).stringWidth(tagline)) / 2 : left;
        int captionY = baseline + uiSize.pixels(centered ? 23 : 18);
        g.setFont(caption);
        g.setColor(color(centered ? Tone.TEXT : Tone.INPUT));
        g.drawString(tagline, captionX, captionY);
    }

    private final class Artwork extends StripedPanel {
        private final Sprites sprites;

        Artwork(Sprites sprites) {
            super(new FlowLayout());
            this.sprites = sprites;
            background(this, Tone.PANEL);
            theme(() -> setBorder(BorderFactory.createLineBorder(color(Tone.LINE))));
        }

        @Override protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g = (Graphics2D) graphics.create();
            int width = getWidth(), height = getHeight();
            for (int index = 0; index < LOGO.length; index++) {
                g.setColor(LOGO[index]);
                g.fillRect(index % 2 == 0 ? 5 : width - 10, index < 2 ? 5 : height - 10, 5, 5);
            }

            paintBrand(g, 0, uiSize.pixels(62), width);

            int center = width / 2, y = height / 2 + uiSize.pixels(32);
            card(g, cardColors.get(0) + "_3", center - uiSize.pixels(54), y - uiSize.pixels(17), -13);
            card(g, cardColors.get(3) + "_7", center + uiSize.pixels(53), y - uiSize.pixels(13), 13);
            card(g, cardColors.get(1) + "_6", center - uiSize.pixels(22), y + uiSize.pixels(5), -5);
            card(g, cardColors.get(2) + "_6", center + uiSize.pixels(17), y + uiSize.pixels(13), 6);
            g.dispose();
        }

        private void card(Graphics2D g, String art, int x, int y, int degrees) {
            AffineTransform original = g.getTransform();
            g.translate(x, y);
            g.rotate(Math.toRadians(degrees));
            g.setColor(new Color(0x18, 0x15, 0x26, 140));
            double scale = 4 * uiSize.factor();
            int halfWidth = (int) Math.round(11 * scale), halfHeight = (int) Math.round(17 * scale);
            g.fillRect(-halfWidth + 2, -halfHeight + 2, halfWidth * 2, halfHeight * 2);
            sprites.paint(g, art, -halfWidth, -halfHeight, scale);
            g.setTransform(original);
        }
    }
}
