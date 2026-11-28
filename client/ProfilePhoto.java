package client;

import java.awt.*;
import java.awt.image.BufferedImage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.ImageIO;
import javax.swing.*;

final class ProfilePhoto {
    private final Image image;
    private final byte[] animation;
    private final List<Frame> frames;
    private final WeakHashMap<Component, Long> observers = new WeakHashMap<>();
    private Timer timer;
    private int frameIndex;

    private record Frame(BufferedImage image, int delay) {}

    private ProfilePhoto(Image image, byte[] animation, List<Frame> frames) {
        this.image = image;
        this.animation = animation;
        this.frames = frames;
    }

    static ProfilePhoto read(Path file) throws IOException {
        return readImage(ImageIO.createImageInputStream(file.toFile()), file, null);
    }

    static ProfilePhoto readAvatar(byte[] bytes) throws IOException {
        return readImage(new javax.imageio.stream.MemoryCacheImageInputStream(new java.io.ByteArrayInputStream(bytes)),
            null, bytes);
    }

    private static ProfilePhoto readImage(javax.imageio.stream.ImageInputStream input, Path file,
                                          byte[] provided) throws IOException {
        try (var stream = input) {
            if (stream == null) throw new IOException("Unable to open image");
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw new IOException("Unsupported image");
            var reader = readers.next();
            try {
                reader.setInput(stream, false, false);
                if ("gif".equalsIgnoreCase(reader.getFormatName())) {
                    long length = provided == null ? Files.size(file) : provided.length;
                    if (length > 12 * 1024 * 1024 || reader.getWidth(0) > 2048 || reader.getHeight(0) > 2048)
                        throw new IOException("GIF too large");
                    byte[] data = provided == null ? Files.readAllBytes(file) : provided;
                    List<Frame> frames = decodeGif(reader);
                    return new ProfilePhoto(frames.get(0).image(), data, frames);
                }
                Rectangle crop = centeredSquare(reader.getWidth(0), reader.getHeight(0));
                var params = reader.getDefaultReadParam();
                params.setSourceRegion(crop);
                int sample = Math.max(1, crop.width / 192);
                int offset = (crop.width - 1) % sample / 2;
                params.setSourceSubsampling(sample, sample, offset, offset);
                BufferedImage source = reader.read(0, params);
                var image = thumbnail(source, new Rectangle(source.getWidth(), source.getHeight()));
                return new ProfilePhoto(image, null, List.of());
            } finally {
                reader.dispose();
            }
        }
    }

    static ProfilePhoto load(String username) {
        if (username.isBlank()) return null;
        try {
            Path path = path(username);
            if (!Files.isRegularFile(path)) path = path.resolveSibling(path.getFileName().toString().replace(".img", ".png"));
            return Files.isRegularFile(path) ? read(path) : null;
        } catch (IOException ex) {
            return null;
        }
    }

    static void save(String username, ProfilePhoto photo) throws IOException {
        Path path = path(username);
        Files.createDirectories(path.getParent());
        if (photo.animation != null) Files.write(path, photo.animation);
        else ImageIO.write((BufferedImage) photo.image, "png", path.toFile());
    }

    private static List<Frame> decodeGif(ImageReader reader) throws IOException {
        int count = reader.getNumImages(true);
        if (count < 1 || count > 600) throw new IOException("Unsupported GIF frame count");
        var stream = (IIOMetadataNode) reader.getStreamMetadata().getAsTree("javax_imageio_gif_stream_1.0");
        var screen = (IIOMetadataNode) stream.getElementsByTagName("LogicalScreenDescriptor").item(0);
        int width = Integer.parseInt(screen.getAttribute("logicalScreenWidth"));
        int height = Integer.parseInt(screen.getAttribute("logicalScreenHeight"));
        if (width < 1 || height < 1 || width > 2048 || height > 2048) throw new IOException("GIF too large");
        var canvas = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Rectangle crop = centeredSquare(width, height);
        var frames = new ArrayList<Frame>(count);
        var g = canvas.createGraphics();
        try {
            for (int i = 0; i < count; i++) {
                if (reader.getWidth(i) > 2048 || reader.getHeight(i) > 2048) throw new IOException("GIF frame too large");
                var meta = (IIOMetadataNode) reader.getImageMetadata(i).getAsTree("javax_imageio_gif_image_1.0");
                var descriptor = (IIOMetadataNode) meta.getElementsByTagName("ImageDescriptor").item(0);
                var control = (IIOMetadataNode) meta.getElementsByTagName("GraphicControlExtension").item(0);
                int x = Integer.parseInt(descriptor.getAttribute("imageLeftPosition"));
                int y = Integer.parseInt(descriptor.getAttribute("imageTopPosition"));
                String disposal = control == null ? "none" : control.getAttribute("disposalMethod");
                var previous = disposal.equals("restoreToPrevious") ? canvas.copyData(null) : null;
                BufferedImage image = reader.read(i);
                g.drawImage(image, x, y, null);
                int delay = control == null ? 100 : Math.max(20, 10 * Integer.parseInt(control.getAttribute("delayTime")));
                frames.add(new Frame(thumbnail(canvas, crop), delay));
                if (disposal.equals("restoreToBackgroundColor")) {
                    g.setComposite(AlphaComposite.Clear);
                    g.fillRect(x, y, image.getWidth(), image.getHeight());
                    g.setComposite(AlphaComposite.SrcOver);
                } else if (previous != null) {
                    canvas.setData(previous);
                }
            }
        } finally {
            g.dispose();
        }
        return frames;
    }

    private static Rectangle centeredSquare(int width, int height) {
        int side = Math.min(width, height);
        return new Rectangle((width - side) / 2, (height - side) / 2, side, side);
    }

    private static BufferedImage thumbnail(BufferedImage source, Rectangle crop) {
        var image = new BufferedImage(96, 96, BufferedImage.TYPE_INT_ARGB);
        var graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(source, 0, 0, 96, 96, crop.x, crop.y,
                crop.x + crop.width, crop.y + crop.height, null);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    void paint(Graphics graphics, Component observer, int x, int y, int size) {
        if (size <= 0) return;
        Image frame = frames.isEmpty() ? image : frames.get(frameIndex).image();
        graphics.drawImage(frame, x, y, size, size, observer);
        if (frames.size() > 1 && observer.isShowing()) {
            observers.put(observer, System.nanoTime());
            if (timer == null) {
                timer = new Timer(frames.get(frameIndex).delay(), event -> advance());
                timer.setRepeats(false);
            }
            if (!timer.isRunning()) timer.start();
        }
    }

    private void advance() {
        long now = System.nanoTime();
        long staleAfter = Math.max(1000L, frames.get(frameIndex).delay() * 2L) * 1_000_000L;
        observers.entrySet().removeIf(entry -> !entry.getKey().isShowing() || now - entry.getValue() > staleAfter);
        if (observers.isEmpty()) return;
        frameIndex = (frameIndex + 1) % frames.size();
        observers.keySet().forEach(Component::repaint);
        timer.setInitialDelay(frames.get(frameIndex).delay());
        timer.start();
    }

    byte[] lobbyAvatar() throws IOException {
        if (animation != null) return animation;
        var square = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        var graphics = square.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(image, 0, 0, 64, 64, null);
        } finally {
            graphics.dispose();
        }
        var output = new java.io.ByteArrayOutputStream();
        ImageIO.write(square, "png", output);
        return output.toByteArray();
    }

    static Icon personIcon(Color fill, int height) {
        int width = Math.round(height * .9f);
        return new Icon() {
            @Override public int getIconWidth() { return width; }
            @Override public int getIconHeight() { return height; }
            @Override public void paintIcon(Component component, Graphics graphics, int x, int y) {
                var g = (Graphics2D) graphics.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
                g.setStroke(new BasicStroke(height >= 35 ? 2 : 1));
                int margin = 1;
                int headWidth = Math.max(4, width * 5 / 9), headHeight = Math.max(3, height * 4 / 10);
                int headX = x + (width - headWidth) / 2, headY = y + margin;
                int shoulder = Math.max(1, width / 9), neckY = y + height * 5 / 10;
                var body = new Polygon(new int[]{x + shoulder + margin, x + width - shoulder - 1,
                    x + width - margin - 1, x + width - margin - 1, x + margin, x + margin},
                    new int[]{neckY, neckY, neckY + shoulder, y + height - margin - 1,
                    y + height - margin - 1, neckY + shoulder}, 6);
                g.setColor(fill);
                g.fillRect(headX, headY, headWidth, headHeight);
                g.fillPolygon(body);
                g.setColor(Color.BLACK);
                g.drawRect(headX, headY, headWidth, headHeight);
                g.drawPolygon(body);
                g.dispose();
            }
        };
    }

    static void paintPlaceholder(Graphics graphics, Component observer, int x, int y, int size) {
        Icon icon = personIcon(Color.WHITE, Math.max(10, size / 2));
        icon.paintIcon(observer, graphics, x + (size - icon.getIconWidth()) / 2,
            y + (size - icon.getIconHeight()) / 2);
    }

    static Icon icon(ProfilePhoto photo, int size) { return icon(photo, size, null); }

    static Icon icon(ProfilePhoto photo, int size, Component observer) {
        if (photo == null) return null;
        return new ImageIcon(photo.image) {
            @Override public int getIconWidth() { return size; }
            @Override public int getIconHeight() { return size; }
            @Override public synchronized void paintIcon(Component component, Graphics graphics, int x, int y) {
                photo.paint(graphics, observer == null ? component : observer, x, y, size);
            }
        };
    }

    private static Path path(String username) {
        String local = System.getenv("LOCALAPPDATA");
        Path root = local == null || local.isBlank()
            ? Path.of(System.getProperty("user.home"), ".unopixel")
            : Path.of(local, "UnoPixel");
        try {
            byte[] key = MessageDigest.getInstance("SHA-256").digest(username.getBytes(StandardCharsets.UTF_8));
            return root.resolve("profiles").resolve(HexFormat.of().formatHex(key) + ".img");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
