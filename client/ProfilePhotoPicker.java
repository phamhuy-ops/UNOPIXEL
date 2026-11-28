package client;

import java.awt.*;
import java.awt.event.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.plaf.basic.BasicScrollBarUI;

final class ProfilePhotoPicker extends JPanel {
    private record Entry(Path path, boolean directory) {
        @Override public String toString() {
            Path name = path.getFileName();
            return (name == null ? path : name).toString();
        }
    }

    private final JTextField address = new JTextField();
    private final JLabel status = new JLabel(" ");
    private final DefaultListModel<Entry> entries = new DefaultListModel<>();
    private final JList<Entry> list = new JList<>(entries);
    private final JButton accept;
    private final JButton up;
    private final Consumer<Path> onChoose;
    private Path directory;
    private int navigation;
    private int previewRequest;
    private boolean updatingAddress;
    private ProfilePhoto previewPhoto;
    private final Timer suggestions = new Timer(180, event -> suggest());
    private JPanel preview;

    ProfilePhotoPicker(LoginPanel login, UiSize size, Consumer<Path> onChoose, Runnable onCancel) {
        super(new GridBagLayout());
        this.onChoose = onChoose;
        setOpaque(false);
        setFocusCycleRoot(true);
        setFocusTraversalPolicy(new LayoutFocusTraversalPolicy());
        addMouseListener(new MouseAdapter() {});
        var box = login.new StripedPanel(new BorderLayout(0, 9));
        box.setBackground(login.color(LoginPanel.Tone.PANEL));
        box.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(login.windowControlLine()), BorderFactory.createEmptyBorder(12, 14, 12, 14)));
        var header = new JPanel(new BorderLayout(0, 8));
        header.setOpaque(false);
        var title = new JLabel("CHỌN ẢNH HỒ SƠ");
        style(title, login);
        title.setFont(login.controlFont().deriveFont(16f));
        header.add(title, BorderLayout.NORTH);
        var navigationRow = new JPanel(new BorderLayout(6, 0));
        navigationRow.setOpaque(false);
        var shortcuts = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        shortcuts.setOpaque(false);
        up = button("Lên một cấp", login, () -> navigate(directory == null ? null : directory.getParent()));
        shortcuts.add(up);
        shortcuts.add(button("Ổ đĩa", login, () -> navigate(null)));
        shortcuts.add(button("Downloads", login, () -> navigate(downloads())));
        navigationRow.add(shortcuts, BorderLayout.WEST);
        style(address, login);
        address.setBackground(login.color(LoginPanel.Tone.INPUT));
        address.setCaretColor(login.color(LoginPanel.Tone.TEXT));
        address.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(login.windowControlLine()),
            BorderFactory.createEmptyBorder(3, 6, 3, 6)));
        address.getAccessibleContext().setAccessibleName("Đường dẫn thư mục hoặc ảnh");
        address.addActionListener(event -> openAddress());
        suggestions.setRepeats(false);
        address.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override public void insertUpdate(javax.swing.event.DocumentEvent event) { changed(); }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent event) { changed(); }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent event) { }
            private void changed() {
                if (!updatingAddress) suggestions.restart();
            }
        });
        navigationRow.add(address, BorderLayout.CENTER);
        navigationRow.add(button("Đi", login, this::openAddress), BorderLayout.EAST);
        header.add(navigationRow, BorderLayout.SOUTH);
        box.add(header, BorderLayout.NORTH);

        style(list, login);
        list.setBackground(login.color(LoginPanel.Tone.INPUT));
        list.setSelectionBackground(login.color(LoginPanel.Tone.STRIP));
        list.setSelectionForeground(login.color(LoginPanel.Tone.TEXT));
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setLayoutOrientation(JList.HORIZONTAL_WRAP);
        list.setVisibleRowCount(-1);
        list.setFixedCellWidth(size.pixels(202));
        list.setFixedCellHeight(Math.max(25, size.pixels(30)));
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> source, Object value, int index,
                    boolean selected, boolean focused) {
                super.getListCellRendererComponent(source, value, index, selected, focused);
                Entry entry = (Entry) value;
                putClientProperty("html.disable", true);
                setText(entry.toString());
                setIcon(fileIcon(entry));
                setIconTextGap(7);
                setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 6));
                if (!entry.directory() && !supported(entry.path())) {
                    setForeground(LoginSky.blend(source.getForeground(), getBackground(), 0.36));
                }
                return this;
            }
        });
        list.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent event) {
                if (event.getClickCount() != 2 || !SwingUtilities.isLeftMouseButton(event)) return;
                int row = list.locationToIndex(event.getPoint());
                if (row >= 0 && list.getCellBounds(row, row).contains(event.getPoint())) openSelected();
            }
        });
        list.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "openEntry");
        list.getActionMap().put("openEntry", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { openSelected(); }
        });
        var scroll = new JScrollPane(list);
        scroll.setPreferredSize(new Dimension(450, 210));
        scroll.setBorder(BorderFactory.createLineBorder(login.windowControlLine()));
        styleScrollBar(scroll.getVerticalScrollBar(), login);
        box.add(scroll, BorderLayout.CENTER);
        preview = makePreview(login);

        var footer = new JPanel(new BorderLayout(8, 0));
        footer.setOpaque(false);
        style(status, login);
        footer.add(status, BorderLayout.CENTER);
        var actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        actions.setOpaque(false);
        actions.add(button("Hủy", login, onCancel));
        accept = button("Mở", login, this::openSelected);
        accept.setEnabled(false);
        list.addListSelectionListener(event -> {
            accept.setEnabled(canOpenSelection());
            if (!event.getValueIsAdjusting()) previewSelected();
        });
        actions.add(accept);
        footer.add(actions, BorderLayout.EAST);
        box.add(footer, BorderLayout.SOUTH);
        var previewCell = new GridBagConstraints();
        previewCell.gridx = 0;
        previewCell.insets = new Insets(0, 0, 10, 10);
        var previewFrame = login.new StripedPanel(new BorderLayout());
        previewFrame.setBackground(login.color(LoginPanel.Tone.PANEL));
        previewFrame.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(login.windowControlLine()),
            BorderFactory.createEmptyBorder(8, 8, 8, 8)));
        previewFrame.add(preview);
        add(previewFrame, previewCell);
        var pickerCell = new GridBagConstraints();
        pickerCell.gridx = 1;
        add(box, pickerCell);
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
            .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "cancel");
        getActionMap().put("cancel", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { onCancel.run(); }
        });
        size.apply(this);
        preview.setPreferredSize(new Dimension(96, 96));
        navigate(downloads());
    }

    void focusPicker() { list.requestFocusInWindow(); }

    @Override protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        graphics.setColor(new Color(12, 10, 25, 145));
        graphics.fillRect(0, 0, getWidth(), getHeight());
    }

    private void navigate(Path target) {
        suggestions.stop();
        setAddress(target == null ? "" : target.toString());
        listPaths(target, "", false);
    }

    private void setAddress(String value) {
        updatingAddress = true;
        address.setText(value);
        updatingAddress = false;
    }

    private void listPaths(Path target, String prefix, boolean completing) {
        int attempt = ++navigation;
        list.setEnabled(false);
        accept.setEnabled(false);
        status.setText(completing ? "Đang tìm đường dẫn…" : "Đang mở thư mục…");
        up.setEnabled(false);
        new SwingWorker<List<Entry>, Void>() {
            @Override protected List<Entry> doInBackground() throws IOException {
                if (target == null)
                    return java.util.stream.StreamSupport.stream(FileSystems.getDefault().getRootDirectories().spliterator(), false)
                        .map(path -> new Entry(path, true)).toList();
                try (var children = Files.list(target)) {
                    return children.filter(ProfilePhotoPicker::visible)
                        .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).startsWith(prefix))
                        .map(path -> new Entry(path, Files.isDirectory(path)))
                        .sorted(Comparator.comparing(Entry::directory).reversed()
                            .thenComparing(Entry::toString, String.CASE_INSENSITIVE_ORDER))
                        .toList();
                }
            }

            @Override protected void done() {
                if (attempt != navigation) return;
                try {
                    List<Entry> loaded = get();
                    if (!completing) directory = target;
                    entries.clear();
                    loaded.forEach(entries::addElement);
                    if (completing) status.setText(loaded.isEmpty() ? "Không có mục phù hợp." : "Chọn một mục gợi ý.");
                    else status.setText(loaded.isEmpty() ? "Không có tệp trong thư mục." : "PNG, JPG hoặc GIF");
                } catch (ExecutionException ex) {
                    status.setText("Không mở được thư mục này.");
                    if (!completing) setAddress(directory == null ? "" : directory.toString());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } finally {
                    list.setEnabled(true);
                    accept.setEnabled(canOpenSelection());
                    up.setEnabled(directory != null);
                }
            }
        }.execute();
    }

    private void suggest() {
        String typed = address.getText().strip();
        int split = Math.max(typed.lastIndexOf('/'), typed.lastIndexOf(java.io.File.separatorChar));
        try {
            Path parent = split >= 0 ? Path.of(typed.substring(0, split + 1)) : directory;
            if (parent != null && !parent.isAbsolute() && directory != null) parent = directory.resolve(parent);
            if (parent == null) return;
            String prefix = typed.substring(split + 1).toLowerCase(Locale.ROOT);
            listPaths(parent.normalize(), prefix, true);
        } catch (InvalidPathException ex) {
            status.setText("Đường dẫn không hợp lệ.");
        }
    }

    private JPanel makePreview(LoginPanel login) {
        var panel = new JPanel() {
            @Override protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                if (previewPhoto != null) {
                    int side = Math.min(getWidth(), getHeight()) - 2;
                    previewPhoto.paint(graphics, this, (getWidth() - side) / 2, (getHeight() - side) / 2, side);
                } else {
                    String label = "Ảnh";
                    graphics.setFont(getFont());
                    graphics.setColor(login.color(LoginPanel.Tone.ACCENT));
                    var metrics = graphics.getFontMetrics();
                    graphics.drawString(label, (getWidth() - metrics.stringWidth(label)) / 2,
                        (getHeight() - metrics.getHeight()) / 2 + metrics.getAscent());
                }
            }
        };
        style(panel, login);
        panel.setBackground(login.color(LoginPanel.Tone.INPUT));
        panel.setBorder(BorderFactory.createLineBorder(login.windowControlLine()));
        panel.setPreferredSize(new Dimension(118, 118));
        panel.getAccessibleContext().setAccessibleName("Xem trước ảnh hồ sơ");
        return panel;
    }

    private void previewSelected() {
        int request = ++previewRequest;
        previewPhoto = null;
        preview.repaint();
        Entry entry = list.getSelectedValue();
        if (entry == null || entry.directory() || !supported(entry.path())) return;
        new SwingWorker<ProfilePhoto, Void>() {
            @Override protected ProfilePhoto doInBackground() throws IOException {
                return ProfilePhoto.read(entry.path());
            }
            @Override protected void done() {
                if (request != previewRequest) return;
                try {
                    previewPhoto = get();
                    preview.repaint();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException ex) {
                    status.setText("Không xem trước được ảnh.");
                }
            }
        }.execute();
    }

    private void openAddress() {
        suggestions.stop();
        String value = address.getText().strip();
        if (value.isEmpty()) {
            navigate(null);
            return;
        }
        try {
            Path path = Path.of(value);
            if (!path.isAbsolute() && directory != null) path = directory.resolve(path);
            path = path.toAbsolutePath().normalize();
            if (Files.isDirectory(path)) navigate(path);
            else if (Files.isRegularFile(path) && supported(path)) onChoose.accept(path);
            else status.setText("Đường dẫn không hợp lệ.");
        } catch (InvalidPathException ex) {
            status.setText("Đường dẫn không hợp lệ.");
        }
    }

    private void openSelected() {
        if (!list.isEnabled()) return;
        Entry selected = list.getSelectedValue();
        if (selected == null) return;
        if (selected.directory()) navigate(selected.path());
        else if (supported(selected.path())) onChoose.accept(selected.path());
        else status.setText("Chỉ chọn được ảnh PNG, JPG hoặc GIF.");
    }

    private boolean canOpenSelection() {
        Entry entry = list.getSelectedValue();
        return list.isEnabled() && entry != null && (entry.directory() || supported(entry.path()));
    }

    private static boolean visible(Path path) {
        try {
            return !path.getFileName().toString().startsWith(".") && !Files.isHidden(path);
        } catch (IOException ex) {
            return true;
        }
    }

    private static Icon fileIcon(Entry entry) {
        return new Icon() {
            @Override public int getIconWidth() { return 18; }
            @Override public int getIconHeight() { return 16; }
            @Override public void paintIcon(Component component, Graphics graphics, int x, int y) {
                var g = graphics.create(x, y, 18, 16);
                if (entry.directory()) {
                    g.setColor(new Color(0x916022));
                    g.fillRect(1, 3, 7, 4);
                    g.fillRect(1, 5, 16, 10);
                    g.setColor(new Color(0xffcf60));
                    g.fillRect(2, 4, 5, 2);
                    g.fillRect(2, 6, 14, 8);
                    g.setColor(new Color(0xffe7a1));
                    g.fillRect(2, 7, 14, 2);
                } else {
                    g.setColor(new Color(0x526488));
                    g.fillRect(4, 1, 10, 14);
                    g.setColor(new Color(0xe8efff));
                    g.fillRect(5, 2, 8, 12);
                    g.setColor(supported(entry.path()) ? new Color(0x4c957b) : new Color(0x8b9db9));
                    g.fillRect(6, 7, 6, 2);
                    g.fillRect(6, 10, 5, 2);
                }
                g.dispose();
            }
        };
    }

    private static boolean supported(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".gif");
    }

    private static Path downloads() {
        Path home = Path.of(System.getProperty("user.home"));
        Path downloads = home.resolve("Downloads");
        return Files.isDirectory(downloads) ? downloads : home;
    }

    private static void style(JComponent component, LoginPanel login) {
        component.setFont(login.controlFont());
        component.setForeground(login.color(LoginPanel.Tone.TEXT));
        component.putClientProperty(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
    }

    private static void styleScrollBar(JScrollBar bar, LoginPanel login) {
        bar.setPreferredSize(new Dimension(17, 44));
        bar.setUnitIncrement(24);
        bar.setUI(new BasicScrollBarUI() {
            @Override protected JButton createDecreaseButton(int orientation) { return scrollArrow(true, login); }
            @Override protected JButton createIncreaseButton(int orientation) { return scrollArrow(false, login); }

            @Override protected void paintTrack(Graphics graphics, JComponent component, Rectangle bounds) {
                graphics.setColor(login.color(LoginPanel.Tone.INPUT));
                graphics.fillRect(bounds.x, bounds.y, bounds.width, bounds.height);
                graphics.setColor(login.windowControlLine());
                graphics.drawLine(bounds.x, bounds.y, bounds.x, bounds.y + bounds.height - 1);
            }

            @Override protected void paintThumb(Graphics graphics, JComponent component, Rectangle bounds) {
                if (bounds.isEmpty() || !component.isEnabled()) return;
                var g = graphics.create(bounds.x, bounds.y, bounds.width, bounds.height);
                g.setColor(login.color(LoginPanel.Tone.STRIP));
                g.fillRect(2, 1, bounds.width - 3, bounds.height - 2);
                g.setColor(login.windowControlLine());
                g.drawRect(2, 1, bounds.width - 4, bounds.height - 3);
                int center = bounds.height / 2;
                g.drawLine(5, center - 2, bounds.width - 5, center - 2);
                g.drawLine(5, center + 1, bounds.width - 5, center + 1);
                g.dispose();
            }
        });
    }

    private static JButton scrollArrow(boolean up, LoginPanel login) {
        var arrow = new JButton() {
            @Override protected void paintComponent(Graphics graphics) {
                Color fill = getModel().isPressed() ? login.color(LoginPanel.Tone.STRIP) : login.windowControlFill();
                graphics.setColor(fill);
                graphics.fillRect(0, 0, getWidth(), getHeight());
                graphics.setColor(login.windowControlLine());
                graphics.drawRect(0, 0, getWidth() - 1, getHeight() - 1);
                graphics.setColor(LoginPanel.readableText(fill));
                for (int row = 0; row < 3; row++) {
                    int width = 1 + 2 * row;
                    int y = getHeight() / 2 + (up ? row - 1 : 1 - row);
                    graphics.fillRect((getWidth() - width) / 2, y, width, 1);
                }
            }
        };
        arrow.setPreferredSize(new Dimension(17, 14));
        arrow.setFocusable(false);
        arrow.setContentAreaFilled(false);
        arrow.setBorderPainted(false);
        return arrow;
    }

    private static JButton button(String text, LoginPanel login, Runnable action) {
        var button = new JButton(text) {
            @Override protected void paintComponent(Graphics graphics) {
                graphics.setColor(getModel().isRollover() || hasFocus()
                    ? login.color(LoginPanel.Tone.STRIP) : login.windowControlFill());
                graphics.fillRect(0, 0, getWidth(), getHeight());
                super.paintComponent(graphics);
            }
        };
        style(button, login);
        button.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(login.windowControlLine()),
            BorderFactory.createEmptyBorder(4, 8, 4, 8)));
        button.setContentAreaFilled(false);
        button.setFocusPainted(false);
        button.setRolloverEnabled(true);
        button.addActionListener(event -> action.run());
        return button;
    }
}
