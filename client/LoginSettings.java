package client;

import java.awt.*;
import java.awt.event.*;
import java.util.Comparator;
import java.util.List;
import javax.swing.*;
import javax.swing.plaf.basic.BasicSliderUI;

final class LoginSettings extends JPanel {
    private final LoginPanel login;
    private final JButton trigger;
    private final JPanel box;
    private final JPanel content = new JPanel(new BorderLayout(0, 12));
    private final JLabel title = new JLabel("Cài đặt");
    private final JLabel reloadNotice = new JLabel();
    private final JLabel volumeLabel = new JLabel("Âm lượng");
    private final JLabel sizeLabel = new JLabel("Kích cỡ giao diện");
    private final JTextField volumeValue = new JTextField(3);
    private final JLabel volumePercent = new JLabel("%");
    private final JLabel sizeValue = percentLabel();
    private final JLabel server = new JLabel() {
        @Override public Dimension getPreferredSize() {
            Dimension size = super.getPreferredSize();
            size.width = Math.min(size.width, getFont().getSize() * 24);
            return size;
        }
    };
    private final JLabel skyLabel = new JLabel("NỀN TRỜI");
    private final JCheckBox mute;
    private final JCheckBox pauseInactive;
    private final JCheckBox automaticSize;
    private final JSlider slider;
    private final JSlider sizes;
    private final List<LoginSky.Scene> scenes;
    private final JPanel preview;
    private final JLabel sceneLabel = new JLabel();
    private final JLabel sceneCounter = new JLabel();
    private final JButton apply;
    private int previewIndex;
    private final JButton random;
    private final JButton close;
    private final JButton leaveRoom;
    private UiSize appliedSize = UiSize.saved();
    private boolean syncingSize;

    LoginSettings(LoginPanel login, LoginMusic music, JButton trigger,
                  java.util.function.Consumer<UiSize> changeUiSize,
                  java.util.function.Consumer<java.util.function.Consumer<String>> reload, Runnable leaveGame) {
        super(new GridBagLayout());
        this.login = login;
        this.trigger = trigger;
        box = login.new StripedPanel(new BorderLayout(0, 12));
        scenes = login.availableSkies().stream().sorted(Comparator.comparingInt(LoginSky.Scene::id)).toList();
        setOpaque(false);
        setFocusCycleRoot(true);
        setFocusTraversalPolicy(new LayoutFocusTraversalPolicy());
        addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent event) {
                if (!box.getBounds().contains(event.getPoint())) dismiss();
            }
        });
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
            .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "dismiss");
        getActionMap().put("dismiss", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { dismiss(); }
        });

        var header = new JPanel(new BorderLayout(12, 0));
        header.setOpaque(false);
        style(title);
        title.setFont(login.controlFont().deriveFont(18f));
        close = iconButton(WindowChrome.closeIcon(), "Đóng", this::dismiss);
        header.add(title, BorderLayout.WEST);
        var headerActions = new JPanel(new BorderLayout(7, 0));
        headerActions.setOpaque(false);
        headerActions.add(server, BorderLayout.CENTER);
        headerActions.add(close, BorderLayout.EAST);
        header.add(headerActions, BorderLayout.EAST);
        box.add(header, BorderLayout.NORTH);
        content.setOpaque(false);
        box.add(content, BorderLayout.CENTER);

        slider = markedSlider(0, 100, music.volume(), "Âm lượng nhạc nền", false);
        sizes = markedSlider(75, 125, UiSize.saved().pixels(100), "Kích cỡ giao diện", true);
        automaticSize = audioToggle("Tự động", UiSize.automatic());
        automaticSize.setToolTipText("Chọn cỡ giao diện theo kích thước cửa sổ game");
        automaticSize.addActionListener(event -> {
            boolean automatic = automaticSize.isSelected();
            UiSize.setAutomatic(automatic);
            changeUiSize.accept(automatic ? UiSize.forViewport(getWidth(), getHeight()) : UiSize.saved());
        });
        sizes.setEnabled(!automaticSize.isSelected());
        style(volumeLabel);
        style(sizeLabel);
        style(volumeValue);
        style(volumePercent);
        volumePercent.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 3));
        style(sizeValue);
        sizeValue.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 3));
        volumeLabel.setLabelFor(slider);
        sizeLabel.setLabelFor(sizes);
        volumeValue.setText(Integer.toString(slider.getValue()));
        sizeValue.setText(sizes.getValue() + "%");
        slider.addChangeListener(event -> {
            volumeValue.setText(Integer.toString(slider.getValue()));
            if (slider.getValueIsAdjusting()) music.previewVolume(slider.getValue());
            else music.setVolume(slider.getValue());
        });
        sizes.addChangeListener(event -> {
            if (syncingSize || automaticSize.isSelected()) return;
            UiSize size = UiSize.values()[Math.round((sizes.getValue() - 75) / 25f)];
            sizeValue.setText(size.pixels(100) + "%");
            if (!sizes.getValueIsAdjusting() && size != UiSize.saved()) {
                size.save();
                changeUiSize.accept(size);
            }
        });

        mute = audioToggle("Tắt nhạc", music.muted());
        mute.addActionListener(event -> music.setMuted(mute.isSelected()));
        pauseInactive = audioToggle("Tạm dừng nhạc khi rời cửa sổ", music.pauseWhenInactive());
        pauseInactive.addActionListener(event -> music.setPauseWhenInactive(pauseInactive.isSelected()));

        style(server);
        server.setOpaque(true);
        server.setBorder(BorderFactory.createEmptyBorder(5, 8, 5, 8));
        updateServer(login.serverStatus());
        login.addPropertyChangeListener("serverStatus", event -> updateServer((String) event.getNewValue()));

        var preferences = new JPanel(new GridBagLayout());
        preferences.setOpaque(false);
        addSliderRow(preferences, 0, volumeLabel, slider, volumeEditor());
        addSliderRow(preferences, 1, sizeLabel, sizes, sizeValue);
        var autoCell = new GridBagConstraints();
        autoCell.gridx = 1;
        autoCell.gridy = 2;
        autoCell.anchor = GridBagConstraints.WEST;
        preferences.add(automaticSize, autoCell);
        var muteRow = new GridBagConstraints();
        muteRow.gridy = 3;
        muteRow.gridwidth = 3;
        muteRow.anchor = GridBagConstraints.WEST;
        muteRow.insets = new Insets(2, 0, 7, 0);
        var toggles = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        toggles.setOpaque(false);
        toggles.add(mute);
        toggles.add(Box.createHorizontalStrut(16));
        toggles.add(pauseInactive);
        preferences.add(toggles, muteRow);
        var reloadRow = new JPanel(new BorderLayout(7, 0));
        reloadRow.setOpaque(false);
        style(reloadNotice);
        reloadRow.add(reloadNotice, BorderLayout.CENTER);
        JButton refresh = button("Làm mới client", null);
        refresh.setToolTipText("Build và mở lại client, giữ đăng nhập. Nếu đang ở phòng chờ, bạn sẽ về sảnh.");
        refresh.addActionListener(event -> {
            refresh.setEnabled(false);
            reloadNotice.setText("Đang build client…");
            reload.accept(error -> {
                reloadNotice.setText(error);
                reloadNotice.setToolTipText(error);
                refresh.setEnabled(true);
            });
        });
        reloadRow.add(refresh, BorderLayout.WEST);
        leaveRoom = button("Rời phòng", () -> {
            dismiss();
            leaveGame.run();
        });
        leaveRoom.setVisible(false);
        reloadRow.add(leaveRoom, BorderLayout.EAST);
        var reloadCell = new GridBagConstraints();
        reloadCell.gridy = 4;
        reloadCell.gridwidth = 3;
        reloadCell.weightx = 1;
        reloadCell.fill = GridBagConstraints.HORIZONTAL;
        preferences.add(reloadRow, reloadCell);
        content.add(preferences, BorderLayout.NORTH);

        var backgrounds = new JPanel(new BorderLayout(0, 7));
        backgrounds.setOpaque(false);
        var heading = new JPanel(new GridBagLayout());
        heading.setOpaque(false);
        style(skyLabel);
        random = button("Ngẫu nhiên", () -> {
            login.chooseSky(0);
            syncPreview();
            updateTheme();
        });
        style(sceneLabel);
        style(sceneCounter);
        var headingCell = new GridBagConstraints();
        headingCell.gridx = 0;
        headingCell.gridy = 0;
        headingCell.weightx = 1;
        headingCell.anchor = GridBagConstraints.WEST;
        heading.add(skyLabel, headingCell);
        headingCell.anchor = GridBagConstraints.CENTER;
        heading.add(sceneCounter, headingCell);
        headingCell.anchor = GridBagConstraints.EAST;
        heading.add(sceneLabel, headingCell);
        backgrounds.add(heading, BorderLayout.NORTH);
        preview = scenePreview();
        backgrounds.add(preview, BorderLayout.CENTER);

        apply = button("Chọn cảnh", () -> {
            login.chooseSky(scenes.get(previewIndex).id());
            updateTheme();
        });
        var actions = new JPanel();
        actions.setLayout(new BoxLayout(actions, BoxLayout.X_AXIS));
        actions.setOpaque(false);
        actions.add(Box.createHorizontalGlue());
        actions.add(random);
        actions.add(Box.createHorizontalStrut(6));
        actions.add(apply);
        backgrounds.add(actions, BorderLayout.SOUTH);
        content.add(backgrounds, BorderLayout.CENTER);
        add(box);
        updateTheme();
        setVisible(false);
    }

    void setInGame(boolean playing) {
        if (leaveRoom.isVisible() != playing) dismiss();
        leaveRoom.setVisible(playing);
    }

    void setUiSize(UiSize size) {
        appliedSize = size;
        syncingSize = true;
        sizes.setEnabled(!automaticSize.isSelected());
        sizes.setValue(size.pixels(100));
        sizeValue.setText(size.pixels(100) + "%");
        syncingSize = false;
        size.apply(this);
    }

    void open() {
        syncPreview();
        updateTheme();
        setVisible(true);
        close.requestFocusInWindow();
    }

    void dismiss() {
        if (!isVisible()) return;
        setVisible(false);
        if (trigger.isShowing()) trigger.requestFocusInWindow();
    }

    @Override protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        graphics.setColor(new Color(12, 10, 25, 145));
        graphics.fillRect(0, 0, getWidth(), getHeight());
    }

    private void syncPreview() {
        for (int i = 0; i < scenes.size(); i++) {
            if (scenes.get(i).id() == login.currentSky()) {
                previewIndex = i;
                break;
            }
        }
    }

    private void browse(int direction) {
        previewIndex = Math.floorMod(previewIndex + direction, scenes.size());
        updatePreview();
    }

    private void updatePreview() {
        int id = scenes.get(previewIndex).id();
        boolean selected = id != 0 && login.preferredSky() == id;
        sceneLabel.setText(id == 0 ? "Chưa có ảnh nền" : "Cảnh " + id);
        sceneCounter.setText(id == 0 ? "" : (previewIndex + 1) + " / " + scenes.size());
        apply.setEnabled(id != 0 && !selected);
        apply.setText(selected ? "Đã chọn" : "Chọn cảnh");
        preview.repaint();
    }

    private void updateServer(String detail) {
        server.setText(detail.replaceFirst("^Máy chủ  ", ""));
        server.setToolTipText(detail);
    }

    private void updateTheme() {
        Color fill = login.color(LoginPanel.Tone.PANEL);
        Color text = login.color(LoginPanel.Tone.TEXT);
        box.setBackground(fill);
        box.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(login.windowControlLine()),
            BorderFactory.createEmptyBorder(14, 16, 15, 16)));
        title.setForeground(text);
        reloadNotice.setForeground(text);
        volumeLabel.setForeground(text);
        sizeLabel.setForeground(text);
        volumeValue.setForeground(text);
        volumeValue.setCaretColor(text);
        volumePercent.setForeground(text);
        sizeValue.setForeground(text);
        server.setForeground(text);
        server.setBackground(login.color(LoginPanel.Tone.INPUT));
        skyLabel.setForeground(text);
        sceneLabel.setForeground(text);
        sceneCounter.setForeground(text);
        mute.setForeground(text);
        pauseInactive.setForeground(text);
        automaticSize.setForeground(text);
        slider.setBackground(fill);
        sizes.setBackground(fill);
        random.setText(login.preferredSky() == 0 ? "[ Ngẫu nhiên ]" : "Ngẫu nhiên");
        updatePreview();
        appliedSize.apply(this);
        repaint();
    }

    private JPanel scenePreview() {
        var canvas = new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                scenes.get(previewIndex).paint(graphics, getWidth(), getHeight());
                graphics.setColor(login.windowControlLine());
                graphics.drawRect(0, 0, getWidth() - 1, getHeight() - 1);
            }
        };
        canvas.setPreferredSize(new Dimension(492, 192));
        canvas.setBorder(BorderFactory.createEmptyBorder(0, 9, 0, 9));
        var left = WindowChrome.pixelIcon("...........", "......#....", ".....#.....", "....#......",
            "...#.......", "..#........", "...#.......", "....#......", ".....#.....", "......#....", "...........");
        var right = WindowChrome.pixelIcon("...........", "....#......", ".....#.....", "......#....",
            ".......#...", "........#..", ".......#...", "......#....", ".....#.....", "....#......", "...........");
        canvas.add(arrow(left, "Cảnh trước", -1), BorderLayout.WEST);
        canvas.add(arrow(right, "Cảnh tiếp theo", 1), BorderLayout.EAST);
        return canvas;
    }

    private JPanel arrow(Icon icon, String description, int direction) {
        var side = new JPanel(new GridBagLayout());
        side.setOpaque(false);
        var arrow = iconButton(icon, description, () -> browse(direction));
        arrow.setEnabled(scenes.size() > 1);
        side.add(arrow);
        return side;
    }

    private JButton iconButton(Icon icon, String description, Runnable action) {
        var button = button("", action);
        button.setIcon(icon);
        button.setPreferredSize(new Dimension(30, 28));
        button.setToolTipText(description);
        button.getAccessibleContext().setAccessibleName(description);
        return button;
    }

    private JButton button(String text, Runnable action) {
        var button = new JButton(text) {
            @Override protected void paintComponent(Graphics graphics) {
                boolean hover = getModel().isRollover() || hasFocus();
                Color fill = login.windowControlFill();
                if (hover) fill = LoginSky.blend(fill, login.windowControlLine(), 0.14);
                setForeground(LoginPanel.readableText(fill));
                graphics.setColor(fill);
                graphics.fillRect(0, 0, getWidth(), getHeight());
                graphics.setColor(login.windowControlLine());
                graphics.drawRect(0, 0, getWidth() - 1, getHeight() - 1);
                super.paintComponent(graphics);
            }
        };
        style(button);
        button.setBorder(BorderFactory.createEmptyBorder(5, 7, 5, 7));
        button.setContentAreaFilled(false);
        button.setFocusPainted(false);
        button.setRolloverEnabled(true);
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        if (action != null) button.addActionListener(event -> action.run());
        return button;
    }

    private void style(JComponent component) {
        component.setFont(login.controlFont());
        component.putClientProperty(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
    }

    private JCheckBox audioToggle(String text, boolean selected) {
        var checkbox = new JCheckBox(text, selected);
        style(checkbox);
        checkbox.setOpaque(false);
        checkbox.setFocusPainted(false);
        checkbox.setHorizontalTextPosition(SwingConstants.LEADING);
        checkbox.setIconTextGap(8);
        return checkbox;
    }

    private JPanel volumeEditor() {
        volumeValue.setOpaque(false);
        volumeValue.setBorder(BorderFactory.createEmptyBorder());
        volumeValue.setHorizontalAlignment(JTextField.RIGHT);
        volumeValue.getAccessibleContext().setAccessibleName("Nhập phần trăm âm lượng");
        ((javax.swing.text.AbstractDocument) volumeValue.getDocument())
            .setDocumentFilter(new javax.swing.text.DocumentFilter() {
                @Override public void insertString(FilterBypass bypass, int offset, String text,
                        javax.swing.text.AttributeSet attributes) throws javax.swing.text.BadLocationException {
                    replace(bypass, offset, 0, text, attributes);
                }

                @Override public void replace(FilterBypass bypass, int offset, int length, String text,
                        javax.swing.text.AttributeSet attributes) throws javax.swing.text.BadLocationException {
                    var document = bypass.getDocument();
                    String value = document.getText(0, document.getLength());
                    String edited = value.substring(0, offset) + (text == null ? "" : text)
                        + value.substring(offset + length);
                    if (edited.matches("[0-9]{0,3}")) super.replace(bypass, offset, length, text, attributes);
                }
            });
        Runnable restore = () -> volumeValue.setText(Integer.toString(slider.getValue()));
        Runnable commit = () -> {
            String text = volumeValue.getText();
            if (!text.isEmpty()) slider.setValue(Math.min(100, Integer.parseInt(text)));
            restore.run();
        };
        volumeValue.addActionListener(event -> commit.run());
        volumeValue.addFocusListener(new FocusAdapter() {
            @Override public void focusGained(FocusEvent event) { SwingUtilities.invokeLater(volumeValue::selectAll); }
            @Override public void focusLost(FocusEvent event) { commit.run(); }
        });
        volumeValue.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "restoreVolume");
        volumeValue.getActionMap().put("restoreVolume", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) {
                restore.run();
                slider.requestFocusInWindow();
            }
        });
        var editor = new JPanel(new BorderLayout());
        editor.setOpaque(false);
        editor.add(volumeValue, BorderLayout.CENTER);
        editor.add(volumePercent, BorderLayout.EAST);
        return editor;
    }

    private static JLabel percentLabel() {
        return new JLabel("", SwingConstants.RIGHT) {
            @Override public Dimension getPreferredSize() {
                Dimension size = super.getPreferredSize();
                Insets insets = getInsets();
                size.width = Math.max(size.width,
                    getFontMetrics(getFont()).stringWidth("100%") + insets.left + insets.right);
                return size;
            }
        };
    }

    private void addSliderRow(JPanel parent, int index, JLabel title, JSlider control, JComponent value) {
        var cell = new GridBagConstraints();
        cell.gridy = index;
        cell.anchor = GridBagConstraints.NORTHWEST;
        cell.insets = new Insets(3, 0, 6, 8);
        parent.add(title, cell);
        cell.gridx = 1;
        cell.weightx = 1;
        cell.fill = GridBagConstraints.HORIZONTAL;
        cell.insets = new Insets(0, 0, 6, 0);
        parent.add(control, cell);
        cell.gridx = 2;
        cell.weightx = 0;
        cell.fill = GridBagConstraints.NONE;
        cell.anchor = GridBagConstraints.NORTHEAST;
        cell.insets = new Insets(3, 8, 6, 0);
        parent.add(value, cell);
    }

    private JSlider markedSlider(int min, int max, int initial, String name, boolean snap) {
        var control = new JSlider(min, max, initial);
        control.setOpaque(false);
        style(control);
        control.setPreferredSize(new Dimension(244, 32));
        control.getAccessibleContext().setAccessibleName(name);
        control.setMajorTickSpacing(25);
        control.setPaintTicks(true);
        control.setPaintLabels(false);
        control.setSnapToTicks(snap);
        control.setUI(new BasicSliderUI(control) {
            private Dimension paintedSize;

            @Override public void paint(Graphics graphics, JComponent component) {
                Dimension current = component.getSize();
                if (!current.equals(paintedSize)) {
                    paintedSize = current;
                    calculateGeometry();
                }
                super.paint(graphics, component);
            }

            @Override protected Dimension getThumbSize() { return new Dimension(10, 14); }
            @Override protected int getTickLength() { return 5; }
            @Override public void paintFocus(Graphics graphics) {
                // Keep keyboard focus without drawing a rectangle around the entire slider.
            }
            @Override public void paintTicks(Graphics graphics) {
                graphics.setColor(login.windowControlLine());
                for (int value = min; value <= max; value += 25) {
                    int x = xPositionForValue(value);
                    graphics.drawLine(x, tickRect.y, x, tickRect.y + 4);
                }
            }
            @Override public void setThumbLocation(int x, int y) {
                super.setThumbLocation(x, y);
                control.repaint();
            }
            @Override public void paintTrack(Graphics graphics) {
                int y = trackRect.y + (trackRect.height - 6) / 2;
                int width = trackRect.width;
                int progress = Math.max(0, Math.min(width, thumbRect.x + thumbRect.width / 2 - trackRect.x));
                Color line = login.windowControlLine();
                graphics.setColor(line);
                graphics.drawRect(trackRect.x, y, width - 1, 5);
                if (!snap) {
                    Color low = LoginSky.blend(control.getBackground(), line, 0.38);
                    Color high = LoginSky.blend(line, new Color(0x161023), 0.46);
                    graphics.setColor(LoginSky.blend(low, high, control.getValue() / 100.0));
                }
                graphics.fillRect(trackRect.x, y, progress, 6);
            }
            @Override public void paintThumb(Graphics graphics) {
                graphics.setColor(login.windowControlLine());
                graphics.fillRect(thumbRect.x, thumbRect.y, thumbRect.width, thumbRect.height);
                graphics.setColor(login.windowControlFill());
                graphics.fillRect(thumbRect.x + 1, thumbRect.y + 1, thumbRect.width - 2, thumbRect.height - 2);
                graphics.setColor(login.windowControlLine());
                graphics.fillRect(thumbRect.x + thumbRect.width / 2 - 1, thumbRect.y + 4, 2, thumbRect.height - 8);
            }
        });
        return control;
    }
}
