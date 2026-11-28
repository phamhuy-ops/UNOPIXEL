package client;

import shared.Card;
import shared.Wire;
import com.google.gson.JsonObject;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import javax.imageio.ImageIO;
import javax.swing.*;

final class Sprites {
    static final int WIDTH = 66, HEIGHT = 102;
    private final BufferedImage sheet;
    private final JsonObject map;
    private final java.util.Map<String, BufferedImage> tintedWilds = new java.util.HashMap<>();

    Sprites(Path root) throws IOException {
        Path sheetPath = root.resolve("cards/uno-card-sheet.png");
        Path mapPath = root.resolve("cards/uno-card-map.json");
        if (!Files.isRegularFile(sheetPath)) {
            sheetPath = root.resolve("UnoCards/cards.png");
            if (!Files.isRegularFile(sheetPath)) sheetPath = root.resolve("cards.png");
        }
        if (!Files.isRegularFile(mapPath)) mapPath = root.resolve("card_map.json");
        sheet = ImageIO.read(sheetPath.toFile());
        map = Wire.parse(Files.readString(mapPath));
        for (var entry : map.entrySet()) {
            var cell = entry.getValue().getAsJsonArray();
            int col = cell.get(0).getAsInt(), row = cell.get(1).getAsInt();
            if (col < 0 || row < 0 || (col + 1) * 22 > sheet.getWidth()
                    || (row + 1) * 34 > sheet.getHeight())
                throw new IOException("Invalid sprite cell for " + entry.getKey());
        }
    }

    static String art(JsonObject card) {
        Card.Kind kind = Card.Kind.valueOf(Wire.string(card, "kind"));
        if (kind == Card.Kind.WILD || kind == Card.Kind.WILD_FOUR) return kind.name();
        return Wire.string(card, "color") + "_" +
            (kind == Card.Kind.NUMBER ? card.get("number").getAsInt() : kind.name());
    }

    void paint(Graphics graphics, String art, int x, int y, double scale) {
        var cell = map.getAsJsonArray(art);
        int sx = cell.get(0).getAsInt() * 22;
        int sy = cell.get(1).getAsInt() * 34;
        var g = (Graphics2D) graphics.create();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
        g.drawImage(sheet, x, y, x + (int) Math.round(22 * scale), y + (int) Math.round(34 * scale),
            sx, sy, sx + 22, sy + 34, null);
        g.dispose();
    }

    Icon icon(String art, double scale) {
        return icon(art, scale, false);
    }

    Icon outlinedIcon(String art, double scale) {
        return icon(art, scale, true);
    }

    void paintOutlined(Graphics graphics, String art, int x, int y, double scale) {
        paint(graphics, art, x, y, scale);
        outline(graphics, x, y, scale);
    }

    void paintWild(Graphics graphics, String art, String color, int x, int y, double scale) {
        BufferedImage image = tintedWilds.computeIfAbsent(art + color, key -> {
            var cell = map.getAsJsonArray(art);
            int sx = cell.get(0).getAsInt() * 22, sy = cell.get(1).getAsInt() * 34;
            var tinted = new BufferedImage(22, 34, BufferedImage.TYPE_INT_ARGB);
            int fill = GamePanel.wildColor(color).getRGB() & 0xFFFFFF;
            boolean[] background = wildBackground(sx, sy);
            for (int row = 0; row < 34; row++) {
                for (int column = 0; column < 22; column++) {
                    int pixel = sheet.getRGB(sx + column, sy + row);
                    if (background[row * 22 + column])
                        pixel = (pixel & 0xFF000000) | fill;
                    tinted.setRGB(column, row, pixel);
                }
            }
            return tinted;
        });
        var g = (Graphics2D) graphics.create();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        g.drawImage(image, x, y, (int) Math.round(22 * scale), (int) Math.round(34 * scale), null);
        outline(g, x, y, scale);
        g.dispose();
    }

    private boolean[] wildBackground(int sx, int sy) {
        boolean[] background = new boolean[22 * 34];
        var pending = new java.util.ArrayDeque<Integer>();
        // Both background fields touch the frame. The ink around the small cards is enclosed by white.
        for (int y = 0; y < 34; y++) {
            for (int x = 0; x < 22; x++) {
                if (x <= 2 || x >= 19 || y <= 2 || y >= 31) queueDarkPixel(sx, sy, x, y, background, pending);
            }
        }
        while (!pending.isEmpty()) {
            int pixel = pending.removeFirst(), x = pixel % 22, y = pixel / 22;
            queueDarkPixel(sx, sy, x - 1, y, background, pending);
            queueDarkPixel(sx, sy, x + 1, y, background, pending);
            queueDarkPixel(sx, sy, x, y - 1, background, pending);
            queueDarkPixel(sx, sy, x, y + 1, background, pending);
        }
        return background;
    }

    private void queueDarkPixel(int sx, int sy, int x, int y, boolean[] background,
                                java.util.ArrayDeque<Integer> pending) {
        if (x < 0 || x >= 22 || y < 0 || y >= 34 || background[y * 22 + x]) return;
        int pixel = sheet.getRGB(sx + x, sy + y);
        if ((pixel >>> 24) == 0 || ((pixel >> 16) & 0xFF) >= 34 || ((pixel >> 8) & 0xFF) >= 34
            || (pixel & 0xFF) >= 34) return;
        int offset = y * 22 + x;
        background[offset] = true;
        pending.addLast(offset);
    }

    private static void outline(Graphics graphics, int x, int y, double scale) {
        int width = (int) Math.round(22 * scale), height = (int) Math.round(34 * scale);
        graphics.setColor(new Color(20, 18, 25, 195));
        graphics.drawRect(x, y, width - 1, height - 1);
        graphics.drawLine(x + 1, y + height - 2, x + width - 2, y + height - 2);
    }

    private Icon icon(String art, double scale, boolean outlined) {
        return new Icon() {
            public int getIconWidth() { return (int) Math.round(22 * scale); }
            public int getIconHeight() { return (int) Math.round(34 * scale); }
            public void paintIcon(Component component, Graphics graphics, int x, int y) {
                if (outlined) paintOutlined(graphics, art, x, y, scale);
                else paint(graphics, art, x, y, scale);
            }
        };
    }
}
