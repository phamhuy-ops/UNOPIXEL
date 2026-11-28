package client;

import com.google.gson.JsonObject;
import java.awt.*;
import java.util.ArrayList;
import java.util.HashSet;
import javax.swing.*;
import shared.ShopCatalog.Category;
import shared.ShopCatalog.Item;
import shared.Wire;

final class ShopPanel extends JPanel {
    private final LoginPanel login;
    private final GamePanel.Sender send;
    private final JPanel categories = new JPanel(new GridLayout(1, 0, 6, 0));
    private final JPanel items = new JPanel(new GridLayout(0, 2, 12, 12));
    private final JLabel balance = new JLabel();
    private final JLabel notice = new JLabel();
    private final JPanel content;
    private final JButton back;
    private final JLabel title = new JLabel("CỬA HÀNG");
    private final ArrayList<Item> catalog = new ArrayList<>();
    private final HashSet<String> owned = new HashSet<>();
    private Category category = Category.PET;
    private UiSize uiSize = UiSize.NORMAL;
    private boolean waiting;
    private int coins;

    ShopPanel(LoginPanel login, GamePanel.Sender send, Runnable close) {
        super(new GridBagLayout());
        this.login = login;
        this.send = send;
        content = login.new StripedPanel(new BorderLayout(0, 12));
        var top = new JPanel(new BorderLayout(12, 0));
        top.setOpaque(false);
        back = button("Về sảnh", close);
        title.setHorizontalAlignment(SwingConstants.CENTER);
        top.add(back, BorderLayout.WEST);
        top.add(title, BorderLayout.CENTER);
        top.add(balance, BorderLayout.EAST);
        var body = new JPanel(new BorderLayout(0, 10));
        body.setOpaque(false);
        categories.setOpaque(false);
        items.setOpaque(false);
        body.add(categories, BorderLayout.NORTH);
        body.add(items, BorderLayout.CENTER);
        content.add(top, BorderLayout.NORTH);
        content.add(body, BorderLayout.CENTER);
        notice.setHorizontalAlignment(SwingConstants.CENTER);
        content.add(notice, BorderLayout.SOUTH);
        setBorder(BorderFactory.createEmptyBorder(48, 16, 16, 16));
        add(content);
        refreshTheme();
    }

    void open() {
        waiting = true;
        catalog.clear();
        owned.clear();
        notice.setText("Đang tải cửa hàng…");
        rebuild();
        send.send("SHOP_OPEN");
    }

    void update(JsonObject message) {
        catalog.clear();
        for (var entry : message.getAsJsonArray("items")) {
            var row = entry.getAsJsonObject();
            catalog.add(new Item(Wire.string(row, "id"), Category.valueOf(Wire.string(row, "category")),
                Wire.string(row, "name"), row.get("price").getAsInt(), row.get("color").getAsInt()));
        }
        owned.clear();
        message.getAsJsonArray("owned").forEach(id -> owned.add(id.getAsString()));
        coins = message.get("balance").getAsInt();
        feedback(Wire.string(message, "message"));
    }

    void feedback(String text) {
        waiting = false;
        notice.setText(text.isBlank() ? " " : text);
        rebuild();
    }

    void setUiSize(UiSize size) {
        uiSize = size;
        uiSize.apply(this);
    }

    void refreshTheme() {
        Color fill = login.color(LoginPanel.Tone.PANEL);
        content.setBackground(fill);
        content.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(login.windowControlLine()),
            BorderFactory.createEmptyBorder(14, 16, 14, 16)));
        style(title);
        title.setFont(login.controlFont().deriveFont(21f));
        title.putClientProperty("unscaledFont", title.getFont());
        style(balance);
        balance.setForeground(LoginPanel.coinText(fill));
        style(notice);
        rebuild();
    }

    private void rebuild() {
        balance.setText(catalog.isEmpty() ? "Xu: …" : "Xu: " + coins);
        categories.removeAll();
        for (Category choice : Category.values()) {
            var tab = button(choice.label(), () -> {
                category = choice;
                rebuild();
            });
            tab.setBackground(login.color(choice == category ? LoginPanel.Tone.STRIP : LoginPanel.Tone.INPUT));
            categories.add(tab);
        }
        items.removeAll();
        for (Item item : catalog) if (item.category() == category) items.add(tile(item));
        uiSize.apply(this);
        revalidate();
        repaint();
    }

    private JPanel tile(Item item) {
        var tile = new JPanel(new BorderLayout(0, 6));
        tile.setBackground(login.color(LoginPanel.Tone.INPUT));
        tile.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(login.windowControlLine()),
            BorderFactory.createEmptyBorder(8, 10, 8, 10)));
        var preview = new JLabel(icon(item), SwingConstants.CENTER);
        preview.setPreferredSize(new Dimension(160, 73));
        var label = new JLabel(item.name(), SwingConstants.CENTER);
        style(label);
        label.setFont(login.controlFont().deriveFont(15f));
        boolean purchased = owned.contains(item.id());
        var buy = button(purchased ? "Đã sở hữu" : "Mua · " + item.price() + " xu", () -> {
            waiting = true;
            notice.setText("Đang mua " + item.name() + "…");
            rebuild();
            send.send("SHOP_BUY", "itemId", item.id());
        });
        buy.setEnabled(!waiting && !purchased && coins >= item.price());
        if (!purchased && coins < item.price()) buy.setToolTipText("Bạn chưa đủ xu");
        tile.add(label, BorderLayout.NORTH);
        tile.add(preview, BorderLayout.CENTER);
        tile.add(buy, BorderLayout.SOUTH);
        return tile;
    }

    private JButton button(String text, Runnable action) {
        var button = new JButton(text);
        style(button);
        button.setBackground(login.windowControlFill());
        button.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(login.windowControlLine()),
            BorderFactory.createEmptyBorder(6, 9, 6, 9)));
        button.setFocusPainted(false);
        button.addActionListener(event -> action.run());
        return button;
    }

    private void style(JComponent component) {
        component.setFont(login.controlFont());
        component.setForeground(login.color(LoginPanel.Tone.TEXT));
    }

    private Icon icon(Item item) {
        return new Icon() {
            @Override public int getIconWidth() { return uiSize.pixels(64); }
            @Override public int getIconHeight() { return uiSize.pixels(64); }
            @Override public void paintIcon(Component owner, Graphics graphics, int x, int y) {
                var g = (Graphics2D) graphics.create();
                g.translate(x, y);
                g.scale(getIconWidth() / 16.0, getIconHeight() / 16.0);
                Color ink = new Color(34, 27, 47);
                Color color = new Color(item.color());
                g.setColor(ink);
                switch (item.category()) {
                    case PET -> {
                        g.fillRect(2, 3, 4, 7); g.fillRect(10, 3, 4, 7); g.fillRect(2, 6, 12, 8);
                        g.setColor(color);
                        g.fillRect(3, 4, 2, 4); g.fillRect(11, 4, 2, 4); g.fillRect(3, 7, 10, 6);
                        g.setColor(ink); g.fillRect(5, 8, 2, 2); g.fillRect(9, 8, 2, 2); g.fillRect(7, 11, 2, 1);
                    }
                    case NAMETAG -> {
                        g.fillRect(0, 4, 16, 8);
                        g.setColor(color); g.fillRect(1, 5, 14, 6);
                        g.setColor(ink); g.fillRect(3, 7, 2, 2); g.fillRect(6, 7, 7, 1); g.fillRect(6, 9, 4, 1);
                    }
                    case FRAME -> {
                        g.fillRect(1, 1, 14, 14);
                        g.setColor(color); g.fillRect(2, 2, 12, 12);
                        g.setColor(login.color(LoginPanel.Tone.INPUT)); g.fillRect(4, 4, 8, 8);
                        g.setColor(ink); g.fillRect(7, 5, 2, 2); g.fillRect(6, 8, 4, 3);
                    }
                    case EMOJI -> {
                        g.fillRect(3, 2, 10, 12); g.fillRect(2, 3, 12, 10);
                        g.setColor(color); g.fillRect(4, 3, 8, 10); g.fillRect(3, 4, 10, 8);
                        g.setColor(ink); g.fillRect(5, 6, 2, 2); g.fillRect(9, 6, 2, 2);
                        if (item.id().equals("emoji-wow")) g.fillRect(7, 9, 2, 3);
                        else { g.fillRect(6, 10, 4, 1); g.fillRect(5, 9, 1, 1); g.fillRect(10, 9, 1, 1); }
                    }
                }
                g.dispose();
            }
        };
    }

    @Override protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        login.paintSky(graphics, getWidth(), getHeight());
    }
}
