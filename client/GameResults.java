package client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import shared.Wire;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.function.Function;
import javax.swing.*;

final class GameResults extends JPanel {
    private static final int VOTE_ICON_HEIGHT = 15;
    private static final int VOTE_ICON_GAP = 3;

    private final LoginPanel login;
    private final String player;
    private final Function<JsonObject, ProfilePhoto> photo;
    private final JButton rematch;
    private final JButton waiting;
    private final Timer timer;
    private final long deadline;
    private final List<Portrait> portraits = new ArrayList<>();

    private record Portrait(JsonObject row, JLabel label, int size) {}

    GameResults(LoginPanel login, UiSize size, String player, JsonObject message,
                Function<JsonObject, ProfilePhoto> photo, GamePanel.Sender send) {
        super(new GridBagLayout());
        this.login = login;
        this.player = player;
        this.photo = photo;
        deadline = System.nanoTime() + (message.has("seconds") ? message.get("seconds").getAsInt() : 10) * 1_000_000_000L;
        setOpaque(false);
        setFocusable(true);
        addMouseListener(new MouseAdapter() {});

        var panel = login.new StripedPanel(new BorderLayout(0, 16));
        panel.setBackground(color(LoginPanel.Tone.PANEL));
        panel.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(color(LoginPanel.Tone.LINE)),
            BorderFactory.createEmptyBorder(17, 20, 17, 20)));
        var title = label("KẾT QUẢ", SwingConstants.CENTER);
        title.setFont(login.controlFont().deriveFont(25f));
        panel.add(title, BorderLayout.NORTH);

        var rows = new JPanel(new GridBagLayout());
        rows.setBackground(color(LoginPanel.Tone.INPUT));
        rows.setBorder(BorderFactory.createLineBorder(color(LoginPanel.Tone.LINE)));
        String[] headers = {"STT", "ẢNH", "TÊN", "HẠNG"};
        for (int column = 0; column < headers.length; column++) {
            cell(rows, label(headers[column], column == 2 ? SwingConstants.LEFT : SwingConstants.CENTER),
                column, 0, true);
        }
        int index = 1, earned = 0;
        var members = new JsonArray();
        for (var item : message.getAsJsonArray("results")) {
            JsonObject row = item.getAsJsonObject();
            String name = Wire.string(row, "player");
            boolean forfeited = row.get("forfeited").getAsBoolean();
            cell(rows, label(Integer.toString(index), SwingConstants.CENTER), 0, index, false);
            var avatar = label("", SwingConstants.CENTER);
            avatar.setPreferredSize(new Dimension(38, 38));
            portraits.add(new Portrait(row, avatar, size.pixels(32)));
            cell(rows, avatar, 1, index, false);
            cell(rows, label(name, SwingConstants.LEFT), 2, index, false);
            cell(rows, label(forfeited ? "Bỏ cuộc" : "Hạng " + row.get("placement").getAsInt(),
                SwingConstants.CENTER), 3, index, false);
            if (name.equals(player)) earned = row.get("coins").getAsInt();
            if (!forfeited) members.add(name);
            index++;
        }
        var content = new JPanel(new BorderLayout(0, 6));
        content.setOpaque(false);
        content.add(rows, BorderLayout.CENTER);
        var footer = new JPanel(new BorderLayout(0, 5));
        footer.setOpaque(false);
        var reward = new JPanel(new FlowLayout(FlowLayout.CENTER, 10, 0));
        reward.setOpaque(false);
        var caption = label("Xu nhận được", SwingConstants.CENTER);
        caption.setFont(login.controlFont().deriveFont(16f));
        var coins = label("+" + earned + " xu", SwingConstants.CENTER);
        coins.setFont(login.controlFont().deriveFont(16f));
        coins.setForeground(LoginPanel.coinText(panel.getBackground()));
        coins.setBorder(BorderFactory.createEmptyBorder(2, 3, 3, 5));
        reward.add(caption);
        reward.add(coins);
        footer.add(reward, BorderLayout.NORTH);

        waiting = button("Phòng chờ ( 10s )", () -> send.send("ROUND_WAITING"));
        Dimension waitingSize = waiting.getPreferredSize();
        waiting.setPreferredSize(new Dimension(waitingSize.width + 14, waitingSize.height));
        rematch = button("Ván mới", () -> {
            setRematchEnabled(false);
            send.send("VOTE_REMATCH");
        });
        var leave = button("Thoát phòng", () -> send.send("LEAVE_ROOM"));
        rematch.setHorizontalTextPosition(SwingConstants.LEFT);
        rematch.setIconTextGap(7);
        var rematchGroup = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 0));
        rematchGroup.setOpaque(false);
        rematchGroup.add(rematch);
        var actions = new JPanel(new BorderLayout(9, 0));
        actions.setOpaque(false);
        actions.add(waiting, BorderLayout.WEST);
        actions.add(rematchGroup, BorderLayout.CENTER);
        actions.add(leave, BorderLayout.EAST);
        footer.add(actions, BorderLayout.SOUTH);
        content.add(footer, BorderLayout.SOUTH);
        panel.add(content, BorderLayout.CENTER);
        add(panel);
        updateVotes(message.has("members") ? message.getAsJsonArray("members") : members, new JsonArray());
        refreshPortraits();
        size.apply(panel);
        refreshTime();
        timer = new Timer(100, event -> refreshTime());
        timer.start();
    }

    private void setRematchEnabled(boolean enabled) {
        rematch.setEnabled(enabled);
        Color header = color(LoginPanel.Tone.HEADER);
        Color line = color(LoginPanel.Tone.LINE);
        Color panel = color(LoginPanel.Tone.PANEL);
        rematch.setBackground(enabled ? header : LoginSky.blend(header, panel, .75));
        rematch.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(enabled ? line : LoginSky.blend(line, panel, .65)),
            BorderFactory.createEmptyBorder(6, 10, 6, 10)));
        rematch.setCursor(Cursor.getPredefinedCursor(enabled ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
    }

    void stop() { timer.stop(); }

    void updateVotes(JsonArray members, JsonArray selections) {
        var chosen = new HashSet<String>();
        selections.forEach(item -> chosen.add(item.getAsString()));
        var icons = new ArrayList<Icon>();
        var names = new java.util.StringJoiner(", ");
        for (var item : members) {
            String name = item.getAsString();
            boolean ready = chosen.contains(name);
            boolean filled = icons.size() < chosen.size();
            icons.add(ProfilePhoto.personIcon(filled ? color(LoginPanel.Tone.LINE) : Color.WHITE, VOTE_ICON_HEIGHT));
            names.add(name + (ready ? " đã chọn ván mới" : " chưa chọn"));
        }
        Icon strip = new Icon() {
            @Override public int getIconWidth() {
                return icons.isEmpty() ? 0 : icons.size() * (icons.get(0).getIconWidth() + VOTE_ICON_GAP) - VOTE_ICON_GAP;
            }
            @Override public int getIconHeight() { return VOTE_ICON_HEIGHT; }
            @Override public void paintIcon(Component component, Graphics g, int x, int y) {
                for (Icon icon : icons) {
                    icon.paintIcon(component, g, x, y);
                    x += icon.getIconWidth() + VOTE_ICON_GAP;
                }
            }
        };
        rematch.setIcon(strip);
        rematch.setDisabledIcon(new Icon() {
            @Override public int getIconWidth() { return strip.getIconWidth(); }
            @Override public int getIconHeight() { return strip.getIconHeight(); }
            @Override public void paintIcon(Component component, Graphics graphics, int x, int y) {
                var faded = (Graphics2D) graphics.create();
                faded.setComposite(AlphaComposite.SrcOver.derive(.40f));
                strip.paintIcon(component, faded, x, y);
                faded.dispose();
            }
        });
        boolean enoughPlayers = members.size() >= 2;
        String description = enoughPlayers ? names.toString() : "Cần ít nhất hai người để chơi ván mới.";
        rematch.setToolTipText(description);
        rematch.getAccessibleContext().setAccessibleDescription(description);
        setRematchEnabled(enoughPlayers && !chosen.contains(player) && System.nanoTime() < deadline);
    }

    void refreshPortraits() {
        for (Portrait portrait : portraits) {
            ProfilePhoto picture = photo.apply(portrait.row());
            Icon photoIcon = picture == null ? ProfilePhoto.personIcon(Color.WHITE, 20)
                : ProfilePhoto.icon(picture, portrait.size(), portrait.label());
            int padding = 3;
            int side = portrait.size() + 2 * padding;
            portrait.label().setIcon(new Icon() {
                @Override public int getIconWidth() { return side; }
                @Override public int getIconHeight() { return side; }
                @Override public void paintIcon(Component component, Graphics g, int x, int y) {
                    g.setColor(Color.WHITE);
                    g.fillRect(x, y, side, side);
                    g.setColor(color(LoginPanel.Tone.LINE));
                    g.drawRect(x, y, side - 1, side - 1);
                    photoIcon.paintIcon(component, g, x + (side - photoIcon.getIconWidth()) / 2,
                        y + (side - photoIcon.getIconHeight()) / 2);
                }
            });
        }
    }

    private void refreshTime() {
        long seconds = Math.max(0, (deadline - System.nanoTime() + 999_999_999) / 1_000_000_000);
        waiting.setText("Phòng chờ ( " + seconds + "s )");
        if (seconds == 0) {
            waiting.setEnabled(false);
            if (rematch.isEnabled()) setRematchEnabled(false);
        }
    }

    private Color color(LoginPanel.Tone tone) { return login.color(tone); }

    private JLabel label(String text, int alignment) {
        var label = new JLabel(text, alignment);
        label.setFont(login.controlFont());
        label.setForeground(color(LoginPanel.Tone.TEXT));
        return label;
    }

    private void cell(JPanel grid, JLabel label, int col, int row, boolean header) {
        label.setFont(login.controlFont().deriveFont(header ? 14f : 16f));
        label.setOpaque(true);
        label.setBackground(color(header ? LoginPanel.Tone.STRIP : row % 2 == 0
            ? LoginPanel.Tone.PANEL : LoginPanel.Tone.INPUT));
        label.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, col == 0 ? 0 : 1, 0, 0, color(LoginPanel.Tone.LINE)),
            BorderFactory.createEmptyBorder(5, 10, 5, 10)));
        var constraints = new GridBagConstraints();
        constraints.gridx = col;
        constraints.gridy = row;
        constraints.weightx = col == 2 ? 1 : 0;
        constraints.fill = GridBagConstraints.BOTH;
        grid.add(label, constraints);
    }

    private JButton button(String label, Runnable action) {
        var button = new JButton(label);
        button.setFont(login.controlFont());
        button.setForeground(color(LoginPanel.Tone.TEXT));
        button.setBackground(color(LoginPanel.Tone.HEADER));
        button.setFocusPainted(false);
        button.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(color(LoginPanel.Tone.LINE)),
            BorderFactory.createEmptyBorder(6, 10, 6, 10)));
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        button.addActionListener(event -> action.run());
        return button;
    }

    @Override protected void paintComponent(Graphics graphics) {
        graphics.setColor(new Color(12, 10, 25, 150));
        graphics.fillRect(0, 0, getWidth(), getHeight());
    }
}
