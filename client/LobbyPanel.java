package client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import shared.Wire;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.*;
import java.util.ArrayList;
import java.util.List;
import javax.swing.*;
import javax.swing.plaf.basic.BasicSpinnerUI;
import javax.swing.plaf.basic.BasicComboBoxUI;
import javax.swing.plaf.basic.BasicComboPopup;
import javax.swing.plaf.basic.ComboPopup;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;

final class LobbyPanel extends JPanel {
    private static final int AVATAR_SIZE = 32;
    private static final int HOST_PHOTO_WIDTH = AVATAR_SIZE + 10;
    private static final int ROOM_ACTION_COLUMN = 5;
    private static final int OCCUPANCY_WIDTH = 54;
    private static final int OCCUPANCY_GAP = 5;
    private static final Icon PERSON_ICON = ProfilePhoto.personIcon(Color.WHITE, 16);
    private final Color text, muted;
    private final Color base, panel, strip, line, selection;
    private final LoginPanel login;
    private final Font font;
    private final GamePanel.Sender send;
    private final java.util.function.Function<String, ProfilePhoto> avatars;
    private final JLabel notice = new JLabel();
    private final JLabel count = new JLabel();
    private final JLabel roomTitle = new JLabel();
    private final JLabel roomCount = new JLabel() {
        @Override protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            paintOccupancy(graphics, getWidth() - uiSize.pixels(OCCUPANCY_WIDTH), getHeight(),
                uiSize.pixels(OCCUPANCY_WIDTH), waitingPlayers, waitingCapacity);
        }
    };
    private int waitingPlayers;
    private int waitingCapacity;
    private final JLabel roomNote = new JLabel();
    private final JLabel empty = new JLabel();
    private final JTextField code = new JTextField();
    private final JComboBox<String> filter = new JComboBox<>(new String[] {"Tất cả", "Còn chỗ"});
    private final JPanel views = new JPanel(new CardLayout());
    private final JPanel slots = new JPanel(new GridLayout(0, 1, 0, 7));
    private final JTextPane chatLog = new JTextPane();
    private final JTextField chatInput = new JTextField();
    private final java.util.ArrayDeque<String> chatLines = new java.util.ArrayDeque<>();
    private final Rooms model = new Rooms();
    private final int[] columnWidths = new int[6];
    private int tableMinWidth;
    private final JTable table = new JTable(model) {
        @Override public boolean getScrollableTracksViewportWidth() {
            return getParent() instanceof JViewport viewport && viewport.getExtentSize().width >= tableMinWidth;
        }
        @Override public void doLayout() {
            layoutRoomColumns(Math.max(0, getWidth() - tableMinWidth));
            if (isEditing()) getEditorComponent().setBounds(getCellRect(getEditingRow(), getEditingColumn(), false));
        }
    };
    private final JPanel roomBody = new JPanel(new CardLayout());
    private final JPanel browserActions = new JPanel(new CardLayout());
    private final JPanel browserJoin = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
    private final JButton start;
    private final JButton browseLobby;
    private List<Room> rooms = List.of();
    private String player;
    private ProfilePhoto photo;
    private boolean waiting;
    private boolean browsingFromRoom;
    private Runnable dismissRoomDialog;
    private JsonObject currentRoom;
    private UiSize uiSize = UiSize.NORMAL;

    private record Room(String id, String name, String host, String avatarId, int players, int capacity,
                        boolean privateRoom, boolean passwordRequired) {
        boolean available() { return players < capacity; }
    }

    LobbyPanel(LoginPanel login, GamePanel.Sender send, java.util.function.Function<String, ProfilePhoto> avatars) {
        super(new BorderLayout(0, 10));
        this.send = send;
        this.avatars = avatars;
        this.login = login;
        font = login.controlFont().deriveFont(13f);
        text = login.color(LoginPanel.Tone.TEXT);
        muted = login.color(LoginPanel.Tone.ACCENT);
        base = login.color(LoginPanel.Tone.INPUT);
        panel = login.color(LoginPanel.Tone.PANEL);
        strip = login.color(LoginPanel.Tone.STRIP);
        line = login.color(LoginPanel.Tone.LINE);
        selection = LoginSky.blend(strip, line, .12);
        setBackground(base);
        updateMargins();
        addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent event) { updateMargins(); }
        });

        start = button("Bắt đầu ván", text, () -> send.send("START_GAME"));
        browseLobby = button("Ra sảnh", text, () -> {
            showLobbyView(true);
            send.send("LIST_ROOMS");
        });
        views.setOpaque(false);
        views.add(browser(), "browser");
        views.add(waitingRoom(), "waiting");
        add(views, BorderLayout.CENTER);
        style(notice, muted);
        notice.setHorizontalAlignment(SwingConstants.CENTER);
        bind(KeyEvent.VK_F5, "refresh", () -> { if (!waiting || browsingFromRoom) send.send("LIST_ROOMS"); });
        bind(KeyEvent.VK_ENTER, "join", this::joinSelected);
        showBrowser();
    }

    @Override protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        login.paintSky(graphics, getWidth(), getHeight());
    }

    private JPanel browser() {
        var page = new JPanel(new BorderLayout(0, 9));
        page.setOpaque(false);
        var tools = box(new BorderLayout(8, 0), panel, 7, 8);
        var left = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        left.setOpaque(false);
        left.add(toolbarTile(button("+ Tạo phòng", text, () -> send.send("REQUEST_ROOM_CODE"))));
        left.add(toolbarTile(button("Vào nhanh", text, () -> rooms.stream()
            .filter(room -> room.available() && !room.privateRoom() && !room.passwordRequired()).findFirst()
            .ifPresentOrElse(room -> join(room.id()), () -> feedback("Chưa có phòng công khai trống và không cần mật khẩu.")))));
        left.add(toolbarTile(button("Làm mới", text, () -> send.send("LIST_ROOMS"))));
        var returnTools = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        returnTools.setOpaque(false);
        returnTools.add(toolbarTile(button("Về phòng", text, this::showWaitingRoom)));
        returnTools.add(toolbarTile(button("Làm mới", text, () -> send.send("LIST_ROOMS"))));
        browserActions.setOpaque(false);
        browserActions.add(left, "normal");
        browserActions.add(returnTools, "in-room");
        tools.add(browserActions, BorderLayout.WEST);
        var right = browserJoin;
        right.setOpaque(false);
        input(code);
        code.getAccessibleContext().setAccessibleName("Mã phòng");
        code.addActionListener(event -> joinCode());
        right.add(label("Mã phòng", muted));
        right.add(toolbarTile(code));
        var enter = button("Vào", text, this::joinCode);
        enter.setPreferredSize(new Dimension(49, 30));
        right.add(enter);
        styleRoomFilter();
        filter.getAccessibleContext().setAccessibleName("Lọc phòng");
        filter.addActionListener(event -> updateRows());
        filter.setToolTipText("Bấm để chọn bộ lọc phòng");
        right.add(toolbarTile(filter));
        tools.add(right, BorderLayout.EAST);
        page.add(tools, BorderLayout.NORTH);

        var arena = box(new BorderLayout(0, 7), panel, 8, 9);
        var heading = new JPanel(new BorderLayout());
        heading.setOpaque(false);
        heading.add(label("DANH SÁCH PHÒNG ĐẤU", text), BorderLayout.WEST);
        style(count, text);
        heading.add(notice, BorderLayout.CENTER);
        heading.add(count, BorderLayout.EAST);
        arena.add(heading, BorderLayout.NORTH);
        configureTable();
        roomBody.add(scroll(table), "table");
        style(empty, muted);
        empty.setOpaque(true);
        empty.setBackground(base);
        empty.setHorizontalAlignment(SwingConstants.CENTER);
        roomBody.add(empty, "empty");
        arena.add(roomBody, BorderLayout.CENTER);
        page.add(arena, BorderLayout.CENTER);
        return page;
    }

    private static JComponent toolbarTile(JComponent tile) {
        tile.setPreferredSize(new Dimension(108, 30));
        return tile;
    }

    private void styleRoomFilter() {
        style(filter, text);
        filter.setBackground(base);
        filter.setUI(new BasicComboBoxUI() {
            @Override protected JButton createArrowButton() { return null; }

            @Override protected Rectangle rectangleForCurrentValue() {
                return new Rectangle(0, 0, comboBox.getWidth(), comboBox.getHeight());
            }

            @Override protected ComboPopup createPopup() {
                var popup = new BasicComboPopup(comboBox);
                popup.setBorder(BorderFactory.createLineBorder(line));
                popup.getList().setBackground(base);
                return popup;
            }

            @Override public void paintCurrentValueBackground(Graphics graphics, Rectangle bounds, boolean focused) {
                graphics.setColor(base);
                graphics.fillRect(bounds.x, bounds.y, bounds.width, bounds.height);
                graphics.setColor(line);
                graphics.drawRect(bounds.x, bounds.y, bounds.width - 1, bounds.height - 1);
            }

            @Override public void paintCurrentValue(Graphics graphics, Rectangle bounds, boolean focused) {
                var inner = new Rectangle(bounds);
                inner.grow(-1, -1);
                super.paintCurrentValue(graphics, inner, focused);
            }
        });
        filter.setBorder(BorderFactory.createEmptyBorder());
        filter.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                    boolean selected, boolean focused) {
                super.getListCellRendererComponent(list, value, index, selected, focused);
                style(this, text);
                setFont(filter.getFont());
                setBackground(index >= 0 && selected ? strip : base);
                setHorizontalAlignment(SwingConstants.CENTER);
                setBorder(BorderFactory.createEmptyBorder(3, 6, 3, 6));
                return this;
            }
        });
    }

    private JPanel waitingRoom() {
        var page = box(new BorderLayout(0, 8), panel, 10, 12);
        var heading = box(new BorderLayout(10, 0), strip, 7, 8);
        style(roomTitle, text);
        style(roomCount, text);
        roomCount.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, OCCUPANCY_WIDTH + OCCUPANCY_GAP));
        roomCount.getAccessibleContext().setAccessibleName("Số người chơi");
        var titleGroup = new JPanel(new FlowLayout(FlowLayout.LEADING, 7, 0));
        titleGroup.setOpaque(false);
        titleGroup.add(roomTitle);
        var copyCode = button("", text, this::copyRoomCode);
        copyCode.setIcon(WindowChrome.pixelIcon(
            "...........", "....######.", "....#....#.", ".######..#.",
            ".#....#..#.", ".#....####.", ".#....#....", ".#....#....",
            ".######....", "..........."));
        copyCode.setToolTipText("Sao chép mã phòng");
        copyCode.getAccessibleContext().setAccessibleName("Sao chép mã phòng");
        titleGroup.add(copyCode);
        heading.add(titleGroup, BorderLayout.WEST);
        heading.add(roomCount, BorderLayout.EAST);
        page.add(heading, BorderLayout.NORTH);
        slots.setOpaque(false);
        var roster = new JPanel(new BorderLayout());
        roster.setBackground(panel);
        roster.add(slots, BorderLayout.NORTH);
        var rosterScroll = scroll(roster);
        rosterScroll.setBorder(BorderFactory.createEmptyBorder());
        var waitingContent = new JPanel(new GridLayout(1, 2, 10, 0));
        waitingContent.setOpaque(false);
        waitingContent.add(rosterScroll);
        waitingContent.add(roomChat());
        page.add(waitingContent, BorderLayout.CENTER);
        var actions = new JPanel(new BorderLayout(8, 0));
        actions.setOpaque(false);
        style(roomNote, muted);
        actions.add(roomNote, BorderLayout.CENTER);
        var buttons = new JPanel(new GridLayout(1, 3, 8, 0));
        buttons.setOpaque(false);
        buttons.add(browseLobby);
        buttons.add(button("Rời phòng", muted, () -> send.send("LEAVE_ROOM")));
        buttons.add(start);
        actions.add(buttons, BorderLayout.EAST);
        page.add(actions, BorderLayout.SOUTH);
        return page;
    }

    private void copyRoomCode() {
        if (!waiting || currentRoom == null) return;
        String code = Wire.string(currentRoom, "roomId");
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(code), null);
            feedback("Đã sao chép mã phòng " + code + ".");
        } catch (IllegalStateException e) {
            feedback("Clipboard đang bận. Hãy thử sao chép lại.");
        }
    }

    private JPanel roomChat() {
        var box = box(new BorderLayout(0, 7), panel, 8, 8);
        box.add(label("CHAT PHÒNG", text), BorderLayout.NORTH);
        style(chatLog, text);
        chatLog.setBackground(base);
        chatLog.setEditable(false);
        chatLog.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, true);
        chatLog.setBorder(BorderFactory.createEmptyBorder(6, 7, 6, 7));
        chatLog.getAccessibleContext().setAccessibleName("Tin nhắn trong phòng");
        var chatScroll = scroll(chatLog);
        chatScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        // Swing's wheel handler still needs a visible scrollbar when the content overflows.
        chatScroll.getVerticalScrollBar().setPreferredSize(new Dimension(0, 0));
        box.add(chatScroll, BorderLayout.CENTER);
        var composer = new JPanel(new BorderLayout(6, 0));
        composer.setOpaque(false);
        input(chatInput);
        chatInput.getAccessibleContext().setAccessibleName("Nhập tin nhắn");
        chatInput.addActionListener(event -> sendChat());
        composer.add(chatInput, BorderLayout.CENTER);
        var sendButton = button("Gửi", text, this::sendChat);
        sendButton.setIcon(WindowChrome.pixelIcon(
            "...........", "...........", ".....#.....", "......#....", ".......#...",
            ".########..", ".......#...", "......#....", ".....#.....", "...........", "..........."));
        composer.add(sendButton, BorderLayout.EAST);
        box.add(composer, BorderLayout.SOUTH);
        return box;
    }

    private void sendChat() {
        if (!waiting) return;
        String message = chatInput.getText().strip();
        if (message.isEmpty()) return;
        if (message.codePointCount(0, message.length()) > Wire.ROOM_CHAT_MAX_LENGTH
            || message.chars().anyMatch(Character::isISOControl)) {
            feedback("Tin nhắn tối đa " + Wire.ROOM_CHAT_MAX_LENGTH + " ký tự trên một dòng.");
            return;
        }
        send.send("ROOM_CHAT_SEND", "message", message);
        chatInput.setText("");
    }

    void chatHistory(JsonObject response) {
        if (!sameRoom(Wire.string(response, "roomId"))) return;
        chatLines.clear();
        for (var item : response.getAsJsonArray("messages")) addChatLine(item.getAsJsonObject());
        renderChat();
    }

    void chatMessage(JsonObject response) {
        if (!sameRoom(Wire.string(response, "roomId"))) return;
        addChatLine(response);
        renderChat();
    }

    private void addChatLine(JsonObject entry) {
        String player = Wire.string(entry, "player");
        // Earlier servers included these notices in the chat history.
        if (player.equals("Hệ thống") && !entry.has("system")) return;
        chatLines.addLast("[" + player + "]: " + Wire.string(entry, "message"));
        if (chatLines.size() > 50) chatLines.removeFirst();
    }

    private boolean sameRoom(String id) {
        return currentRoom != null && Wire.string(currentRoom, "roomId").equals(id);
    }

    private void clearChat() {
        chatLines.clear();
        chatLog.setText("");
        chatInput.setText("");
    }

    private void renderChat() {
        if (currentRoom == null) return;
        String welcome = "[Hệ thống]: Chào mừng bạn đã vào phòng " + Wire.string(currentRoom, "roomId")
            + "\n[Hệ thống]: Đừng quên nhấn UNO khi còn 1 lá bài"
            + "\n[Hệ thống]: Chúc mọi người chơi game vui vẻ (UwU)";
        chatLog.setText(chatLines.isEmpty() ? welcome : welcome + "\n" + String.join("\n", chatLines));
        var spacing = new SimpleAttributeSet();
        StyleConstants.setSpaceAbove(spacing, uiSize.pixels(4));
        var document = chatLog.getStyledDocument();
        int firstBreak = chatLog.getText().indexOf('\n');
        document.setParagraphAttributes(firstBreak + 1, document.getLength() - firstBreak - 1, spacing, false);
        chatLog.setCaretPosition(chatLog.getDocument().getLength());
    }

    LobbyPanel withTheme(LoginPanel login) {
        var updated = new LobbyPanel(login, send, avatars);
        updated.player = player;
        updated.photo = photo;
        updated.rooms = rooms;
        updated.code.setText(code.getText());
        updated.filter.setSelectedIndex(filter.getSelectedIndex());
        updated.updateRows();
        Room selected = selected();
        if (selected != null && !selected.id().isEmpty()) {
            int row = updated.model.rows.indexOf(selected);
            if (row >= 0) updated.table.setRowSelectionInterval(row, row);
        }
        updated.setUiSize(uiSize);
        if (currentRoom != null) {
            updated.roomUpdate(currentRoom);
            updated.chatLines.addAll(chatLines);
            updated.renderChat();
            updated.chatInput.setText(chatInput.getText());
            if (browsingFromRoom) updated.showLobbyView(true);
        }
        updated.feedback(notice.getText());
        return updated;
    }

    void setUiSize(UiSize size) {
        uiSize = size;
        size.apply(this);
        updateMargins();
        table.setRowHeight(AVATAR_SIZE + size.pixels(10));
        ((GridLayout) slots.getLayout()).setHgap(size.pixels(8));
        ((GridLayout) slots.getLayout()).setVgap(size.pixels(7));
        measureRoomColumns();
        table.getTableHeader().revalidate();
    }

    static int sideMargin(UiSize size, int width) {
        int margin = size == UiSize.SMALL ? Math.max(15, Math.min(110, (width - 600) / 4)) : size.pixels(20);
        return Math.max(margin, (width - size.pixels(1040)) / 2);
    }

    private void updateMargins() {
        int sides = sideMargin(uiSize, getWidth());
        int bottom = uiSize.pixels(15);
        int top = uiSize.pixels(WindowChrome.PROFILE_HEIGHT + 5);
        Insets insets = getInsets();
        if (insets.top != top || insets.left != sides || insets.right != sides || insets.bottom != bottom) {
            setBorder(BorderFactory.createEmptyBorder(top, sides, bottom, sides));
        }
    }

    void account(String player, ProfilePhoto photo) {
        this.player = player;
        this.photo = photo;
        code.setText("");
        rooms = List.of();
        showBrowser();
    }

    void feedback(String message) {
        notice.setText(message);
        notice.setToolTipText(message.isBlank() ? null : message);
        if (waiting && !browsingFromRoom && !message.isBlank()) roomNote.setText(message);
    }

    void showBrowser() {
        waiting = false;
        currentRoom = null;
        clearChat();
        showLobbyView(false);
    }

    private void showLobbyView(boolean fromRoom) {
        browsingFromRoom = fromRoom;
        ((CardLayout) browserActions.getLayout()).show(browserActions, fromRoom ? "in-room" : "normal");
        ((CardLayout) views.getLayout()).show(views, "browser");
        feedback(fromRoom ? "Bạn vẫn đang ở phòng " + Wire.string(currentRoom, "roomId") + "." : " ");
        updateRows();
    }

    private void showWaitingRoom() {
        if (currentRoom == null) return;
        if (browsingFromRoom && dismissRoomDialog != null) dismissRoomDialog.run();
        browsingFromRoom = false;
        ((CardLayout) views.getLayout()).show(views, "waiting");
    }

    void roomList(JsonArray data) {
        var incoming = new ArrayList<Room>();
        for (var item : data) {
            JsonObject room = item.getAsJsonObject();
            String host = Wire.string(room, "host");
            String name = room.has("name") ? Wire.string(room, "name") : "Phòng của " + host;
            String avatarId = room.has("avatarId") ? Wire.string(room, "avatarId") : "";
            avatars.apply(avatarId);
            incoming.add(new Room(Wire.string(room, "roomId"), name, host, avatarId,
                room.get("players").getAsInt(), room.get("maxPlayers").getAsInt(),
                room.has("private") && room.get("private").getAsBoolean(),
                room.has("passwordRequired") && room.get("passwordRequired").getAsBoolean()));
        }
        rooms = List.copyOf(incoming);
        updateRows();
    }

    void roomUpdate(JsonObject room) {
        waiting = true;
        boolean newRoom = !sameRoom(Wire.string(room, "roomId"));
        if (newRoom) clearChat();
        currentRoom = room;
        if (newRoom) renderChat();
        JsonArray members = room.getAsJsonArray("players");
        JsonObject portraits = room.has("avatars") ? room.getAsJsonObject("avatars") : new JsonObject();
        int capacity = room.get("maxPlayers").getAsInt();
        String host = Wire.string(room, "host");
        String code = Wire.string(room, "roomId");
        String caption = room.has("name") ? Wire.string(room, "name") + "  •  " + code : code;
        roomTitle.setText(caption);
        roomTitle.setToolTipText(caption);
        waitingPlayers = members.size();
        waitingCapacity = capacity;
        roomCount.setText(waitingPlayers + "/" + waitingCapacity);
        roomCount.repaint();
        slots.removeAll();
        for (int i = 0; i < capacity; i++) {
            String name = i < members.size() ? members.get(i).getAsString() : null;
            ProfilePhoto picture = player.equals(name) ? photo : null;
            if (picture == null && name != null && portraits.has(name)) {
                picture = avatars.apply(portraits.get(name).getAsString());
            }
            slots.add(playerSlot(name, host.equals(name), i + 1, picture));
        }
        boolean isHost = host.equals(player);
        boolean startPending = room.has("startPending") && room.get("startPending").getAsBoolean();
        browseLobby.setEnabled(!startPending && !room.get("started").getAsBoolean());
        start.setEnabled(isHost && members.size() >= 2 && !room.get("started").getAsBoolean() && !startPending);
        roomNote.setText(startPending ? "Ván đấu sắp bắt đầu." : members.size() < 2 ? "Cần ít nhất 2 người để bắt đầu."
            : isHost ? "Bạn có thể bắt đầu ván." : "Đang chờ chủ phòng bắt đầu.");
        if (newRoom || startPending || !browsingFromRoom) showWaitingRoom();
        uiSize.apply(slots);
        slots.revalidate();
        slots.repaint();
        if (!browsingFromRoom) feedback(" ");
    }

    private JPanel playerSlot(String name, boolean host, int order, ProfilePhoto picture) {
        boolean occupied = name != null;
        Color fill = occupied ? strip : base;
        var slot = new JPanel(new BorderLayout(uiSize.pixels(6), 0));
        slot.setOpaque(false);

        var photoBox = box(new BorderLayout(), fill, 2, 2);
        var photoLabel = new JLabel(portrait(picture, null));
        photoLabel.getAccessibleContext().setAccessibleName(occupied ? "Ảnh hồ sơ của " + name : "Ảnh chỗ trống");
        photoBox.add(photoLabel, BorderLayout.CENTER);
        slot.add(photoBox, BorderLayout.WEST);

        var info = box(new GridBagLayout(), fill, 4, 4);
        String playerName = occupied ? name + (name.equals(player) ? "  (Bạn)" : "") : "Chỗ trống";
        String role = occupied ? (host ? "Chủ phòng" : "Người tham gia") : "—";
        var column = new GridBagConstraints();
        column.gridy = 0;
        column.fill = GridBagConstraints.HORIZONTAL;
        column.weightx = 1;
        info.add(playerStat(playerName, occupied ? text : muted, false), column);
        column.gridx = 1;
        column.weightx = 0;
        info.add(playerStat(role, occupied ? text : muted, true), column);
        column.gridx = 2;
        info.add(playerStat(String.format(java.util.Locale.ROOT, "%02d", order), text, true), column);
        slot.add(info, BorderLayout.CENTER);
        return slot;
    }

    private JLabel playerStat(String value, Color valueColor, boolean separate) {
        var detail = label(value, valueColor);
        var padding = BorderFactory.createEmptyBorder(1, 7, 1, 7);
        detail.setBorder(separate ? BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 1, 0, 0, line), padding) : padding);
        detail.setToolTipText(value);
        return detail;
    }

    void avatarUpdated() {
        table.repaint();
        if (isShowing() && currentRoom != null) {
            String message = notice.getText();
            roomUpdate(currentRoom);
            feedback(message);
        }
    }

    private Icon portrait(ProfilePhoto photo, Component observer) {
        Icon picture = ProfilePhoto.icon(photo, AVATAR_SIZE, observer);
        if (picture != null) return picture;
        return new Icon() {
            @Override public int getIconWidth() { return AVATAR_SIZE; }
            @Override public int getIconHeight() { return AVATAR_SIZE; }
            @Override public void paintIcon(Component component, Graphics graphics, int x, int y) {
                graphics.setColor(strip);
                graphics.fillRect(x, y, AVATAR_SIZE, AVATAR_SIZE);
                graphics.setColor(line);
                graphics.drawRect(x, y, AVATAR_SIZE - 1, AVATAR_SIZE - 1);
                PERSON_ICON.paintIcon(component, graphics, x + (AVATAR_SIZE - PERSON_ICON.getIconWidth()) / 2,
                    y + (AVATAR_SIZE - PERSON_ICON.getIconHeight()) / 2);
            }
        };
    }

    private void updateRows() {
        Room selected = selected();
        model.rows = filter.getSelectedIndex() == 1
            ? rooms.stream().filter(room -> room.available() || isCurrentRoom(room)).toList() : rooms;
        model.fireTableDataChanged();
        measureRoomColumns();
        if (selected != null && !selected.id().isEmpty()) {
            for (int i = 0; i < model.rows.size(); i++) {
                if (model.rows.get(i).id().equals(selected.id())) table.setRowSelectionInterval(i, i);
            }
        }
        count.setText(model.rows.size() + " PHÒNG");
        empty.setText(rooms.isEmpty() ? "Chưa có phòng nào. Tạo phòng để bắt đầu."
            : "Hiện không có phòng còn chỗ.");
        ((CardLayout) roomBody.getLayout()).show(roomBody, model.rows.isEmpty() ? "empty" : "table");
    }

    private void configureTable() {
        table.setFont(font);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.getTableHeader().setResizingAllowed(false);
        table.setRowHeight(AVATAR_SIZE + 10);
        table.setShowHorizontalLines(false);
        table.setShowVerticalLines(true);
        table.setIntercellSpacing(new Dimension(1, 0));
        table.setGridColor(LoginSky.blend(panel, line, 0.48));
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setBackground(base);
        table.setForeground(text);
        table.setSelectionBackground(selection);
        table.setSelectionForeground(text);
        table.setFillsViewportHeight(true);
        table.getTableHeader().setReorderingAllowed(false);
        table.getTableHeader().setDefaultRenderer(new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable table, Object value,
                    boolean selected, boolean focused, int row, int column) {
                super.getTableCellRendererComponent(table, value, selected, focused, row, column);
                setFont(table.getFont());
                setForeground(muted);
                setBackground(strip);
                var padding = BorderFactory.createEmptyBorder(6, 8, 6, 8);
                setBorder(column == table.getColumnCount() - 1 ? padding : BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 0, 0, 1, table.getGridColor()), padding));
                return this;
            }
        });
        table.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            private Room occupancy;

            @Override protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                if (occupancy == null) return;
                int x = getInsets().left + getFontMetrics(getFont()).stringWidth(getText()) + uiSize.pixels(OCCUPANCY_GAP);
                paintOccupancy(graphics, x, getHeight(), uiSize.pixels(OCCUPANCY_WIDTH),
                    occupancy.players(), occupancy.capacity());
            }

            @Override public Component getTableCellRendererComponent(JTable table, Object value,
                    boolean selected, boolean focused, int row, int column) {
                super.getTableCellRendererComponent(table, value, selected, focused, row, column);
                Room room = model.rows.get(row);
                occupancy = column == 3 ? room : null;
                setFont(table.getFont());
                setBackground(roomRowColor(row, selected));
                setForeground(column >= 3 && !room.available() ? muted : text);
                setToolTipText(column == 1 ? room.name() : null);
                setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
                return this;
            }
        });
        table.getColumnModel().getColumn(2).setCellRenderer(hostCellRenderer());
        var actions = table.getColumnModel().getColumn(ROOM_ACTION_COLUMN);
        var actionRenderer = new RoomActionCell(null);
        actions.setCellRenderer((grid, value, selected, focused, row, column) ->
            actionRenderer.showRoom(row, selected));
        actions.setCellEditor(new RoomActionEditor());
        measureRoomColumns();
        table.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent event) {
                int row = table.rowAtPoint(event.getPoint());
                if (row >= 0 && SwingUtilities.isLeftMouseButton(event)
                    && event.getClickCount() == (browsingFromRoom ? 1 : 2)
                    && table.columnAtPoint(event.getPoint()) != ROOM_ACTION_COLUMN)
                    joinRoom(model.rows.get(table.convertRowIndexToModel(row)));
            }
        });
        table.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "joinRoom");
        table.getActionMap().put("joinRoom", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { joinSelected(); }
        });
    }

    private javax.swing.table.TableCellRenderer hostCellRenderer() {
        var cell = new JPanel(new BorderLayout());
        var name = label("", text);
        name.putClientProperty("html.disable", true);
        name.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
        var avatar = new JLabel() {
            @Override protected void paintComponent(Graphics graphics) {
                Icon icon = getIcon();
                if (icon == null) return;
                int width = icon.getIconWidth(), height = icon.getIconHeight();
                int x = (getWidth() - width) / 2, y = (getHeight() - height) / 2;
                graphics.setColor(Color.WHITE);
                graphics.fillRect(x - 2, y - 2, width + 4, height + 4);
                icon.paintIcon(this, graphics, x, y);
            }
        };
        avatar.setPreferredSize(new Dimension(HOST_PHOTO_WIDTH, AVATAR_SIZE));
        avatar.setBorder(BorderFactory.createMatteBorder(0, 1, 0, 0, table.getGridColor()));
        cell.add(name, BorderLayout.CENTER);
        cell.add(avatar, BorderLayout.EAST);
        return (grid, value, selected, focused, row, column) -> {
            Room room = model.rows.get(row);
            cell.setBackground(roomRowColor(row, selected));
            name.setFont(grid.getFont());
            name.setText(room.host());
            name.setToolTipText(room.host());
            avatar.setIcon(portrait(avatars.apply(room.avatarId()), grid));
            return cell;
        };
    }

    private Color roomRowColor(int row, boolean selected) {
        if (selected) return selection;
        return row % 2 == 0 ? LoginSky.blend(panel, strip, 0.38) : LoginSky.blend(base, panel, 0.35);
    }

    private boolean isCurrentRoom(Room room) {
        return currentRoom != null && Wire.string(currentRoom, "roomId").equals(room.id());
    }

    private String actionLabel(Room room) {
        if (isCurrentRoom(room)) return "Về phòng";
        if (!room.available()) return "Đã đầy";
        if (room.privateRoom()) return "Nhập mã";
        return room.passwordRequired() ? "Nhập mật khẩu" : "Vào phòng";
    }

    private final class RoomActionCell extends JPanel {
        private final JButton action;

        RoomActionCell(Runnable onClick) {
            super(new BorderLayout());
            setBorder(BorderFactory.createEmptyBorder(5, 7, 5, 7));
            action = button("", text, onClick);
            add(action);
        }

        Component showRoom(int row, boolean selected) {
            Room room = model.rows.get(row);
            setBackground(roomRowColor(row, selected));
            action.setFont(table.getFont());
            action.setText(actionLabel(room));
            action.setEnabled(isCurrentRoom(room) || room.available());
            return this;
        }
    }

    private final class RoomActionEditor extends AbstractCellEditor implements javax.swing.table.TableCellEditor {
        private Room room;
        private final RoomActionCell cell = new RoomActionCell(this::join);

        @Override public Component getTableCellEditorComponent(JTable table, Object value, boolean selected,
                int row, int column) {
            room = model.rows.get(row);
            return cell.showRoom(row, selected);
        }

        @Override public Object getCellEditorValue() { return actionLabel(room); }

        private void join() {
            Room selectedRoom = room;
            stopCellEditing();
            joinRoom(selectedRoom);
        }
    }

    private void paintOccupancy(Graphics graphics, int x, int rowHeight, int width, int players, int capacity) {
        if (capacity <= 0 || width < 3) return;
        double ratio = Math.min(1.0, (double) players / capacity);
        int height = Math.max(6, uiSize.pixels(8));
        int y = (rowHeight - height) / 2;
        Color light = LoginSky.blend(panel, line, 0.60);
        Color dark = LoginSky.blend(light, Color.BLACK, 0.44);
        Color filled = LoginSky.blend(light, dark, ratio);
        int filledWidth = (int) Math.round((width - 2) * ratio);
        graphics.setColor(Color.WHITE);
        graphics.fillRect(x, y, width, height);
        graphics.setColor(filled);
        graphics.fillRect(x + 1, y + 1, filledWidth, height - 2);
        graphics.setColor(line);
        graphics.drawRect(x, y, width - 1, height - 1);
    }

    private void measureRoomColumns() {
        FontMetrics metrics = table.getFontMetrics(table.getFont());
        String[] samples = {"RPU0000", "W".repeat(32), "W".repeat(20),
            Wire.ROOM_MAX_PLAYERS + "/" + Wire.ROOM_MAX_PLAYERS, "Công khai", "Nhập mật khẩu"};
        tableMinWidth = 0;
        for (int i = 0; i < columnWidths.length; i++) {
            int width = metrics.stringWidth(samples[i]);
            if (i == 1 || i == 2) {
                for (Room room : rooms) {
                    width = Math.max(width, metrics.stringWidth(i == 1 ? room.name() : room.host()));
                }
            }
            if (i == 2) width += HOST_PHOTO_WIDTH;
            if (i == 3) width += uiSize.pixels(OCCUPANCY_WIDTH) + uiSize.pixels(OCCUPANCY_GAP);
            int padding = i == ROOM_ACTION_COLUMN ? 32 : 18;
            columnWidths[i] = Math.max(width, metrics.stringWidth(model.getColumnName(i))) + padding;
            tableMinWidth += columnWidths[i];
        }
        layoutRoomColumns(Math.max(0, table.getWidth() - tableMinWidth));
        table.revalidate();
    }

    private void layoutRoomColumns(int extra) {
        for (int i = 0; i < columnWidths.length; i++) {
            var column = table.getColumnModel().getColumn(i);
            int width = columnWidths[i] + (i == 1 ? extra : 0);
            if (width != column.getPreferredWidth()) column.setPreferredWidth(width);
            if (width != column.getWidth()) column.setWidth(width);
        }
    }

    private Room selected() {
        int row = table.getSelectedRow();
        return row >= 0 && row < model.rows.size() ? model.rows.get(row) : null;
    }

    private void joinSelected() {
        Room room = selected();
        if (room != null) joinRoom(room);
    }

    private void joinRoom(Room room) {
        if (waiting && !browsingFromRoom) return;
        if (isCurrentRoom(room)) showWaitingRoom();
        else if (!room.available()) feedback("Phòng này đã đầy.");
        else if (room.privateRoom()) {
            feedback("Nhập mã do chủ phòng chia sẻ để vào phòng riêng tư.");
            code.requestFocusInWindow();
        } else if (room.passwordRequired() && !browsingFromRoom) askForPassword(room.id(), false, "");
        else join(room.id());
    }

    private void joinCode() {
        String id = code.getText().strip().replaceFirst("^#", "").toUpperCase(java.util.Locale.ROOT);
        if (id.isEmpty()) feedback("Nhập mã phòng để tham gia.");
        else join(id);
    }

    private void join(String id) {
        if (waiting && !browsingFromRoom) return;
        if (browsingFromRoom) {
            String from = Wire.string(currentRoom, "roomId");
            if (from.equals(id)) {
                showWaitingRoom();
            } else if (dismissRoomDialog == null) {
                var details = new JPanel(new BorderLayout());
                details.setOpaque(false);
                details.add(label("Chuyển sang phòng " + id + ".", muted));
                roomDialog("Thoát khỏi phòng " + from + "?", details, "Có", "Không", details, false, () -> {
                    send.send("JOIN_ROOM", "roomId", id, "switchFromRoom", from);
                    return true;
                });
            }
            return;
        }
        feedback("Đang vào phòng #" + id + "…");
        send.send("JOIN_ROOM", "roomId", id);
    }

    void createRoom(String code) {
        if (waiting || !isShowing() || getRootPane().getGlassPane().isVisible()) return;
        var name = new JTextField();
        input(name);
        String defaultName = "Phòng của " + player;
        name.setText(defaultName.substring(0, defaultName.offsetByCodePoints(0,
            Math.min(32, defaultName.codePointCount(0, defaultName.length())))));
        ((javax.swing.text.AbstractDocument) name.getDocument()).setDocumentFilter(new javax.swing.text.DocumentFilter() {
            @Override public void insertString(FilterBypass bypass, int offset, String value,
                    javax.swing.text.AttributeSet attributes) throws javax.swing.text.BadLocationException {
                replace(bypass, offset, 0, value, attributes);
            }
            @Override public void replace(FilterBypass bypass, int offset, int length, String value,
                    javax.swing.text.AttributeSet attributes) throws javax.swing.text.BadLocationException {
                String previous = bypass.getDocument().getText(0, bypass.getDocument().getLength());
                String remaining = previous.substring(0, offset) + previous.substring(offset + length);
                if (value == null || remaining.codePointCount(0, remaining.length())
                    + value.codePointCount(0, value.length()) <= 32) {
                    super.replace(bypass, offset, length, value, attributes);
                }
            }
        });
        var capacity = capacitySpinner();
        var capacityInput = ((JSpinner.DefaultEditor) capacity.getEditor()).getTextField();
        input(capacityInput);
        capacityInput.getAccessibleContext().setAccessibleName("Số người trong phòng, tối đa " + Wire.ROOM_MAX_PLAYERS);
        var visibility = new JPanel(new GridLayout(1, 2, 7, 0));
        visibility.setOpaque(false);
        visibility.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        var publicRoom = new JRadioButton("Công khai", true);
        var privateRoom = new JRadioButton("Riêng tư");
        var access = new ButtonGroup();
        for (JRadioButton option : List.of(publicRoom, privateRoom)) {
            style(option, text);
            option.setOpaque(false);
            option.setFocusPainted(false);
            option.setIcon(privacyIcon(false));
            option.setSelectedIcon(privacyIcon(true));
            option.setIconTextGap(7);
            option.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            access.add(option);
            visibility.add(option);
        }
        var password = new JPasswordField() {
            @Override protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                LoginPanel.paintHint(graphics, this, "Không có mật khẩu");
            }
        };
        input(password);
        var form = new JPanel(new GridLayout(0, 1, 0, 11));
        form.setOpaque(false);
        form.setPreferredSize(new Dimension(392, 0));
        form.add(expandedRoomField("Tên phòng", name));
        form.add(dialogField("Số người trong phòng (tối đa " + Wire.ROOM_MAX_PLAYERS + " người)", capacity));
        form.add(dialogField("Quyền riêng tư", visibility));
        form.add(expandedRoomField("Mật khẩu", password));
        var message = label("", muted);
        message.setVisible(false);
        var body = new JPanel(new BorderLayout(0, 4));
        body.setOpaque(false);
        body.add(form, BorderLayout.CENTER);
        body.add(message, BorderLayout.SOUTH);
        roomDialog("TẠO PHÒNG MỚI - " + code, body, "Tạo phòng", name, true, () -> {
            try {
                capacity.commitEdit();
            } catch (java.text.ParseException ex) {
                message.setText("Sức chứa phải từ 2 đến 10.");
                message.setVisible(true);
                capacityInput.requestFocusInWindow();
                return false;
            }
            if (name.getText().isBlank()) {
                message.setText("Nhập tên phòng.");
                message.setVisible(true);
                name.requestFocusInWindow();
                return false;
            }
            String entered = new String(password.getPassword());
            String secret = entered.isBlank() ? "" : entered;
            if (secret.length() > 64) {
                message.setText("Mật khẩu tối đa 64 ký tự.");
                message.setVisible(true);
                password.requestFocusInWindow();
                return false;
            }
            send.send("CREATE_ROOM", "roomId", code, "maxPlayers", capacity.getValue(), "name", name.getText(),
                "private", privateRoom.isSelected(), "password", secret);
            return true;
        });
    }

    private Icon privacyIcon(boolean selected) {
        String[] outline = {
            "...#####...", "..#.....#..", ".#.......#.", "#.........#", "#.........#", "#.........#",
            "#.........#", "#.........#", ".#.......#.", "..#.....#..", "...#####..."
        };
        return new Icon() {
            @Override public int getIconWidth() { return 15; }
            @Override public int getIconHeight() { return 15; }

            @Override public void paintIcon(Component component, Graphics graphics, int x, int y) {
                graphics.setColor(selected ? text : line);
                for (int row = 0; row < outline.length; row++) {
                    for (int col = 0; col < outline[row].length(); col++) {
                        if (outline[row].charAt(col) == '#') graphics.fillRect(x + col + 2, y + row + 2, 1, 1);
                    }
                }
                if (selected) {
                    graphics.fillRect(x + 6, y + 5, 3, 5);
                    graphics.fillRect(x + 5, y + 6, 5, 3);
                }
            }
        };
    }

    private JSpinner capacitySpinner() {
        var spinner = new JSpinner(new SpinnerNumberModel(Wire.ROOM_MAX_PLAYERS, 2, Wire.ROOM_MAX_PLAYERS, 1));
        spinner.setUI(new BasicSpinnerUI() {
            @Override protected Component createNextButton() {
                JButton button = capacityArrow(true);
                installNextButtonListeners(button);
                return button;
            }

            @Override protected Component createPreviousButton() {
                JButton button = capacityArrow(false);
                installPreviousButtonListeners(button);
                return button;
            }
        });
        spinner.setEditor(new JSpinner.NumberEditor(spinner, "0"));
        spinner.setOpaque(false);
        spinner.setBorder(BorderFactory.createEmptyBorder());
        var number = ((JSpinner.DefaultEditor) spinner.getEditor()).getTextField();
        number.setHorizontalAlignment(JTextField.CENTER);
        number.setColumns(3);
        return spinner;
    }

    private JButton capacityArrow(boolean increase) {
        var arrow = new JButton() {
            @Override protected void paintComponent(Graphics graphics) {
                Color fill = getModel().isRollover() || getModel().isPressed() ? strip : base;
                graphics.setColor(fill);
                graphics.fillRect(4, 0, getWidth() - 4, getHeight());
                graphics.setColor(line);
                graphics.drawLine(4, 0, getWidth() - 1, 0);
                graphics.drawLine(4, 0, 4, getHeight() - 1);
                graphics.drawLine(getWidth() - 1, 0, getWidth() - 1, getHeight() - 1);
                if (!increase) graphics.drawLine(4, getHeight() - 1, getWidth() - 1, getHeight() - 1);
                graphics.setColor(isEnabled() ? text : muted);
                for (int row = 0; row < 3; row++) {
                    int width = 2 + row * 4;
                    int y = getHeight() / 2 + (increase ? row * 2 - 3 : 1 - row * 2);
                    graphics.fillRect(4 + (getWidth() - 4 - width) / 2, y, width, 2);
                }
            }
        };
        arrow.setPreferredSize(new Dimension(26, 14));
        arrow.setFocusable(false);
        arrow.setRolloverEnabled(true);
        arrow.setContentAreaFilled(false);
        arrow.setBorderPainted(false);
        arrow.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        arrow.getAccessibleContext().setAccessibleName(increase ? "Tăng số người" : "Giảm số người");
        return arrow;
    }

    void askForPassword(String id, boolean incorrect, String switchFrom) {
        if (!isShowing() || (switchFrom.isEmpty() ? waiting
            : !browsingFromRoom || currentRoom == null || !Wire.string(currentRoom, "roomId").equals(switchFrom))) return;
        var password = new JPasswordField(18);
        input(password);
        var form = new JPanel(new BorderLayout(0, 6));
        form.setOpaque(false);
        form.add(dialogField("Mật khẩu", password), BorderLayout.CENTER);
        var message = label(incorrect ? "Sai mật khẩu. Thử lại." : " ", muted);
        form.add(message, BorderLayout.SOUTH);
        roomDialog("VÀO PHÒNG  " + id, form, "Vào phòng", password, false, () -> {
            String secret = new String(password.getPassword());
            if (secret.isEmpty() || secret.length() > 64) {
                message.setText("Nhập mật khẩu hợp lệ.");
                return false;
            }
            send.send("JOIN_ROOM", "roomId", id, "password", secret, "switchFromRoom", switchFrom);
            return true;
        });
    }

    private JPanel expandedRoomField(String caption, JTextField input) {
        var row = new JPanel(new BorderLayout(10, 0));
        row.setOpaque(false);
        JLabel label = label(caption, text);
        label.setLabelFor(input);
        label.setPreferredSize(new Dimension(94, label.getPreferredSize().height));
        row.add(label, BorderLayout.WEST);
        row.add(input, BorderLayout.CENTER);
        return row;
    }

    private JPanel dialogField(String caption, JComponent input) {
        var row = new JPanel(new BorderLayout(9, 0));
        row.setOpaque(false);
        JLabel label = label(caption, text);
        label.setLabelFor(input);
        row.add(label, BorderLayout.WEST);
        row.add(input, BorderLayout.EAST);
        return row;
    }

    private void roomDialog(String title, JPanel form, String action, JComponent focus,
                            boolean guide, java.util.function.BooleanSupplier submit) {
        roomDialog(title, form, action, "Hủy", focus, guide, submit);
    }

    private void roomDialog(String title, JPanel form, String action, String cancel, JComponent focus,
                            boolean guide, java.util.function.BooleanSupplier submit) {
        JRootPane root = getRootPane();
        if (root == null) return;
        Component previousGlass = root.getGlassPane();
        JButton previousDefault = root.getDefaultButton();
        Component previousFocus = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
        var overlay = new JPanel(new GridBagLayout()) {
            @Override protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                graphics.setColor(new Color(12, 10, 25, 145));
                graphics.fillRect(0, 0, getWidth(), getHeight());
            }
        };
        overlay.setOpaque(false);
        overlay.setFocusCycleRoot(true);
        overlay.setFocusTraversalPolicy(new LayoutFocusTraversalPolicy());
        overlay.addMouseListener(new MouseAdapter() {});
        HierarchyListener closeOnLeave = event -> {
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && !isShowing()
                    && root.getGlassPane() == overlay) {
                overlay.getActionMap().get("cancel").actionPerformed(null);
            }
        };
        Runnable dismiss = () -> {
            dismissRoomDialog = null;
            removeHierarchyListener(closeOnLeave);
            overlay.setVisible(false);
            root.setGlassPane(previousGlass);
            root.setDefaultButton(previousDefault);
            if (guide) send.send("RELEASE_ROOM_CODE");
            if (previousFocus != null && previousFocus.isShowing()) previousFocus.requestFocusInWindow();
        };
        var panel = login.new StripedPanel(new BorderLayout(0, 12));
        panel.setBackground(this.panel);
        panel.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(line),
            BorderFactory.createEmptyBorder(15, 17, 15, 17)));
        var heading = new JPanel(new BorderLayout(10, 0));
        heading.setOpaque(false);
        heading.add(label(title, text), BorderLayout.WEST);
        panel.add(heading, BorderLayout.NORTH);
        panel.add(form, BorderLayout.CENTER);
        var actions = new JPanel(new GridLayout(1, 2, 8, 0));
        actions.setOpaque(false);
        var cancelButton = button(cancel, muted, dismiss);
        actions.add(cancelButton);
        var confirm = button(action, text, () -> {
            if (submit.getAsBoolean()) dismiss.run();
        });
        if (focus instanceof JTextField field) field.addActionListener(event -> confirm.doClick());
        actions.add(confirm);
        panel.add(actions, BorderLayout.SOUTH);
        overlay.add(guide ? withRoomGuide(panel, heading) : panel);
        overlay.getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
            .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "cancel");
        overlay.getActionMap().put("cancel", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { dismiss.run(); }
        });
        uiSize.apply(overlay);
        addHierarchyListener(closeOnLeave);
        root.setGlassPane(overlay);
        dismissRoomDialog = dismiss;
        root.setDefaultButton(confirm);
        overlay.setVisible(true);
        if (focus instanceof JPanel) cancelButton.requestFocusInWindow();
        else focus.requestFocusInWindow();
    }

    private JLayeredPane withRoomGuide(JPanel form, JPanel heading) {
        var guide = new JTextArea("""
            Tên phòng chứa tối đa 32 ký tự, tính cả dấu cách.
            Để trống mật khẩu để tạo phòng không mật khẩu.
            Riêng tư: hiện vào bằng mã phòng. Sau này sẽ chỉ vào qua lời mời bạn bè.
            Công khai: ai cũng có thể vào. Nếu phòng có mật khẩu, cần nhập đúng.
            """.strip());
        style(guide, text);
        guide.setColumns(41);
        guide.setRows(8);
        guide.setLineWrap(true);
        guide.setWrapStyleWord(true);
        guide.setEditable(false);
        guide.setFocusable(false);
        guide.setBackground(base);
        guide.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(line),
            BorderFactory.createEmptyBorder(7, 9, 7, 9)));
        guide.getAccessibleContext().setAccessibleName("Hướng dẫn tạo phòng");
        guide.setVisible(false);
        var help = new JButton("?") {
            @Override protected void paintComponent(Graphics graphics) {
                var g = (Graphics2D) graphics.create();
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
                int side = Math.min(getWidth(), getHeight()) - 3;
                int left = (getWidth() - side) / 2;
                int top = (getHeight() - side) / 2;
                g.setColor(hasFocus() ? selection : base);
                g.fillOval(left, top, side, side);
                g.setColor(line);
                g.drawOval(left, top, side - 1, side - 1);
                g.setColor(text);
                int glyphX = left + (side - 7) / 2;
                int glyphY = top + (side - 9) / 2;
                g.fillRect(glyphX + 1, glyphY, 5, 1);
                g.fillRect(glyphX, glyphY + 1, 1, 2);
                g.fillRect(glyphX + 6, glyphY + 1, 1, 2);
                g.fillRect(glyphX + 5, glyphY + 3, 1, 1);
                g.fillRect(glyphX + 4, glyphY + 4, 1, 1);
                g.fillRect(glyphX + 3, glyphY + 5, 1, 2);
                g.fillRect(glyphX + 3, glyphY + 8, 1, 1);
                g.dispose();
            }
        };
        style(help, text);
        help.setPreferredSize(new Dimension(24, 24));
        help.setBorder(BorderFactory.createEmptyBorder());
        help.setContentAreaFilled(false);
        help.setFocusPainted(false);
        help.getAccessibleContext().setAccessibleName("Hướng dẫn tạo phòng");
        var helpSlot = new JPanel(new GridBagLayout());
        helpSlot.setOpaque(false);
        helpSlot.add(help);
        heading.add(helpSlot, BorderLayout.EAST);
        var layered = new JLayeredPane() {
            @Override public Dimension getPreferredSize() { return form.getPreferredSize(); }
            @Override public void doLayout() {
                form.setBounds(0, 0, getWidth(), getHeight());
                Dimension preferred = guide.getPreferredSize();
                int width = Math.min(preferred.width, getWidth() - 18);
                int y = SwingUtilities.convertPoint(help, 0, help.getHeight(), this).y + 3;
                guide.setBounds(getWidth() - width - 10, y, width, preferred.height);
            }
        };
        layered.add(form, JLayeredPane.DEFAULT_LAYER);
        layered.add(guide, JLayeredPane.PALETTE_LAYER);
        Runnable show = () -> {
            layered.doLayout();
            guide.setVisible(true);
            layered.repaint();
        };
        help.addMouseListener(new MouseAdapter() {
            @Override public void mouseEntered(MouseEvent event) { show.run(); }
            @Override public void mouseExited(MouseEvent event) { guide.setVisible(false); }
        });
        help.addFocusListener(new FocusAdapter() {
            @Override public void focusGained(FocusEvent event) { show.run(); }
            @Override public void focusLost(FocusEvent event) { guide.setVisible(false); }
        });
        return layered;
    }

    private void bind(int key, String name, Runnable action) {
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(key, 0), name);
        getActionMap().put(name, new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { action.run(); }
        });
    }

    private JPanel box(LayoutManager layout, Color fill, int y, int x) {
        var box = new JPanel(layout);
        box.setBackground(fill);
        box.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(line),
            BorderFactory.createEmptyBorder(y, x, y, x)));
        return box;
    }

    private JScrollPane scroll(Component content) {
        var scroll = new JScrollPane(content);
        scroll.setBorder(BorderFactory.createLineBorder(line));
        scroll.getViewport().setBackground(base);
        scroll.getVerticalScrollBar().setUnitIncrement(24);
        return scroll;
    }

    private JLabel label(String text, Color color) {
        var label = new JLabel(text);
        style(label, color);
        return label;
    }

    private void style(JComponent component, Color color) {
        component.setFont(font);
        component.setForeground(color);
        component.putClientProperty(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
    }

    private void input(JTextField field) {
        style(field, text);
        field.setCaretColor(text);
        field.setBackground(base);
        field.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(line),
            BorderFactory.createEmptyBorder(4, 6, 4, 6)));
    }

    private JButton button(String text, Color accent, Runnable action) {
        var button = new JButton(text) {
            @Override protected void paintComponent(Graphics graphics) {
                graphics.setColor(getModel().isRollover() || hasFocus() ? selection : strip);
                graphics.fillRect(0, 0, getWidth(), getHeight());
                super.paintComponent(graphics);
            }
        };
        style(button, accent);
        button.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(line),
            BorderFactory.createEmptyBorder(4, 7, 4, 7)));
        button.setContentAreaFilled(false);
        button.setFocusPainted(false);
        button.setRolloverEnabled(true);
        if (action != null) button.addActionListener(event -> action.run());
        return button;
    }

    private final class Rooms extends AbstractTableModel {
        private static final String[] HEADERS = {"Mã phòng", "Tên phòng", "Chủ phòng", "Số người", "Trạng thái", "Thao tác"};
        private List<Room> rows = List.of();
        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return HEADERS.length; }
        @Override public String getColumnName(int column) { return HEADERS[column]; }
        @Override public boolean isCellEditable(int row, int column) {
            return (!waiting || browsingFromRoom) && column == ROOM_ACTION_COLUMN
                && (rows.get(row).available() || isCurrentRoom(rows.get(row)));
        }
        @Override public Object getValueAt(int index, int column) {
            Room room = rows.get(index);
            return switch (column) {
                case 0 -> room.privateRoom() ? "Ẩn mã" : room.id();
                case 1 -> room.name();
                case 2 -> room.host();
                case 3 -> room.players() + "/" + room.capacity();
                case 4 -> room.privateRoom() ? "Riêng tư" : "Công khai";
                case ROOM_ACTION_COLUMN -> actionLabel(room);
                default -> throw new IllegalArgumentException();
            };
        }
    }
}
