package client;

import java.awt.*;
import java.awt.font.FontRenderContext;
import java.awt.geom.Rectangle2D;

/**
 * Reusable pixel-art speech bubble: white body with an ink outline, chamfered corners and a stepped tail.
 * Draw any short text with any font; the bubble grows to fit it and keeps the text optically centred.
 */
final class PixelBubble {
    static final int LEFT = 0, RIGHT = 1, UP = 2, DOWN = 3; // side of the bubble the tail points to
    private static final int TAIL_REACH = 4, PAD_X = 3, PAD_Y = 2; // in pixel units
    private static final FontRenderContext CONTEXT = new FontRenderContext(null, false, true);
    private static final Color INK = new Color(23, 17, 29), FILL = Color.WHITE, RIM = new Color(206, 220, 236);

    private PixelBubble() {}

    /** Space the bubble needs including its tail, so callers can place it next to something. */
    static Dimension extent(Font font, String text, int unit) {
        var grid = bodyGrid(font, text, unit);
        return new Dimension((grid.width + 2 * TAIL_REACH) * unit, (grid.height + 2 * TAIL_REACH) * unit);
    }

    /** Draws the bubble centred on (centreX, centreY); unit is the size of one art pixel on screen. */
    static void paint(Graphics2D graphics, Font font, String text, Color textColor,
                      int centreX, int centreY, int tail, int unit) {
        var g = (Graphics2D) graphics.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
        Dimension body = bodyGrid(font, text, unit);
        int cols = body.width + 2 * TAIL_REACH, rows = body.height + 2 * TAIL_REACH, m = TAIL_REACH;
        boolean[][] shape = new boolean[rows][cols];
        for (int y = 0; y < body.height; y++)
            for (int x = 0; x < body.width; x++) {
                boolean cornerX = x == 0 || x == body.width - 1, cornerY = y == 0 || y == body.height - 1;
                shape[m + y][m + x] = !(cornerX && cornerY);
            }
        int midX = m + body.width / 2, midY = m + body.height / 2;
        int[][] span = {{-1, 2}, {0, 1}, {1, 1}}; // stepped wedge, one row per step away from the body
        for (int step = 0; step < span.length; step++)
            for (int lateral = span[step][0]; lateral <= span[step][1]; lateral++) {
                int x = switch (tail) { case LEFT -> m - 1 - step; case RIGHT -> m + body.width + step; default -> midX + lateral; };
                int y = switch (tail) { case UP -> m - 1 - step; case DOWN -> m + body.height + step; default -> midY + lateral; };
                shape[y][x] = true;
            }
        int originX = centreX - cols * unit / 2, originY = centreY - rows * unit / 2;
        for (int y = 0; y < rows; y++)
            for (int x = 0; x < cols; x++) {
                if (!shape[y][x]) continue;
                boolean edge = !shape[y - 1][x] || !shape[y + 1][x] || !shape[y][x - 1] || !shape[y][x + 1];
                boolean rim = !edge && (!shape[y + 1][x] || !shape[y][x + 1]) ;
                g.setColor(edge ? INK : rim ? RIM : FILL);
                g.fillRect(originX + x * unit, originY + y * unit, unit, unit);
            }
        // Centre the visible ink of the text (not the font's line box) inside the body.
        Rectangle2D ink = font.createGlyphVector(CONTEXT, text).getVisualBounds();
        int shadow = Math.max(1, unit / 2);
        double bodyCentreX = originX + (m + body.width / 2.0) * unit, bodyCentreY = originY + (m + body.height / 2.0) * unit;
        float baseX = (float) (bodyCentreX - ink.getX() - (ink.getWidth() + shadow) / 2);
        float baseY = (float) (bodyCentreY - ink.getY() - (ink.getHeight() + shadow) / 2);
        g.setFont(font);
        g.setColor(INK);
        g.drawString(text, baseX + shadow, baseY + shadow);
        g.setColor(textColor);
        g.drawString(text, baseX, baseY);
        g.dispose();
    }

    private static Dimension bodyGrid(Font font, String text, int unit) {
        Rectangle2D ink = font.createGlyphVector(CONTEXT, text).getVisualBounds();
        int shadow = Math.max(1, unit / 2);
        int width = (int) Math.ceil((ink.getWidth() + shadow) / unit) + 2 * PAD_X + 2;
        int height = (int) Math.ceil((ink.getHeight() + shadow) / unit) + 2 * PAD_Y + 2;
        return new Dimension(width, height);
    }
}
