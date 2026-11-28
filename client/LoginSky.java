package client;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.imageio.ImageIO;

final class LoginSky {
    private static final String PACK = "sky/scenes";
    private static final String LEGACY_PACK = "free-sky-with-clouds-background-pixel-art-set/Clouds";
    private static final int[] LAYERS = {4, 4, 4, 4, 5, 6, 4, 6};
    private static final Color FALLBACK = new Color(0x272039);

    record Scene(int id, BufferedImage image, Color skyColor) {
        void paint(Graphics graphics, int width, int height) {
            if (image == null) return;
            double scale = Math.max((double) width / image.getWidth(), (double) height / image.getHeight());
            int w = (int) Math.ceil(image.getWidth() * scale);
            int h = (int) Math.ceil(image.getHeight() * scale);
            var g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            g.drawImage(image, (width - w) / 2, (height - h) / 2, w, h, null);
            g.dispose();
        }
    }

    static List<Scene> load(Path assets) {
        var scenes = new ArrayList<Scene>();
        for (int i = 0; i < LAYERS.length; i++) {
            Path dir = assets.resolve(PACK).resolve("scene-%02d".formatted(i + 1));
            if (!Files.isDirectory(dir)) dir = assets.resolve(LEGACY_PACK).resolve("Clouds " + (i + 1));
            try {
                BufferedImage base = read(dir, 1);
                var scene = new BufferedImage(base.getWidth(), base.getHeight(), BufferedImage.TYPE_INT_ARGB);
                Graphics2D graphics = scene.createGraphics();
                try {
                    graphics.drawImage(base, 0, 0, null);
                    for (int layer = 2; layer <= LAYERS[i]; layer++) graphics.drawImage(read(dir, layer), 0, 0, null);
                } finally {
                    graphics.dispose();
                }
                scenes.add(new Scene(i + 1, scene, new Color(base.getRGB(base.getWidth() / 2, base.getHeight() / 3))));
            } catch (IOException ignored) {
                // A partial asset pack can still use the other scenes.
            }
        }
        if (scenes.isEmpty()) scenes.add(new Scene(0, null, FALLBACK));
        Collections.shuffle(scenes);
        return scenes;
    }

    private static BufferedImage read(Path dir, int number) throws IOException {
        Path layer = dir.resolve("layer-%02d.png".formatted(number));
        if (!Files.isRegularFile(layer)) layer = dir.resolve(number + ".png");
        BufferedImage image = ImageIO.read(layer.toFile());
        if (image == null) throw new IOException("Unreadable sky layer " + number);
        return image;
    }

    static Color blend(Color a, Color b, double weight) {
        return new Color(
            (int) Math.round(a.getRed() + (b.getRed() - a.getRed()) * weight),
            (int) Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * weight),
            (int) Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * weight));
    }
}
