package client;

import com.google.gson.*;
import shared.Card;
import shared.Wire;
import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.geom.Arc2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Comparator;
import javax.imageio.ImageIO;
import javax.swing.*;

final class GamePanel extends JPanel {
    @FunctionalInterface interface Sender { void send(String type, Object... fields); }
    private static final int PROFILE_SIZE = 80;
    private static final int UNO_BUTTON_SIZE = 130;
    private static final int HAND_ROW_HEIGHT = 216;
    private static final double CARD_ZOOM = 1.5;
    private static final int OPPONENT_CARD_LIMIT = 7;
    private static final int OPEN_HAND_LIMIT = 10;
    private static final int COLOR_STACK_THRESHOLD = 18;
    private static final long LIFT_DURATION_MS = 145;
    private static final long PLAY_DURATION_MS = 375;
    private static final long DRAW_DURATION_MS = 620;
    private static final long DRAW_STAGGER_MS = 95;
    private static final long WHEEL_DURATION_MS = 620;
    private static final long DIRECTION_DURATION_MS = 2000;
    private static final String WILD_KEYS = "RBGY";
    private static final int WHEEL_TILE = 64;
    private static final int WHEEL_BASE_DEPTH = 3;
    private static final int WHEEL_MAX_RISE = 8;
    private static final int WHEEL_HOVER_IMAGE = WHEEL_MAX_RISE + 1;
    private static final BufferedImage[][] WHEEL_IMAGES = wheelImages();
    private static final BufferedImage TURN_GLOW = turnGlow();
    private PlayMotion wildPreview;
    private int wildChoice = -1;
    private long wildChosenAt;
    private boolean wildSent;
    private PlayMotion pendingPlay;
    private PlayMotion playedCard;
    private final java.util.ArrayDeque<PlayMotion> playQueue = new java.util.ArrayDeque<>();
    private long playStarted;
    private long directionStarted;
    private int directionEffect = 1;
    private String reverseInFlight;
    private boolean reverseAnimating;

    private final Sprites sprites;
    private final CardSounds cardSounds;
    private final Path arenaAssets;
    private BufferedImage arena;
    private final Sender sender;
    private final LoginPanel login;
    private final java.util.function.Function<String, ProfilePhoto> avatars;
    private final Board board = new Board();
    private final java.util.ArrayDeque<Discard> discard = new java.util.ArrayDeque<>();
    private int discardSequence;
    private final java.util.List<String> players = new java.util.ArrayList<>();
    private JsonObject room = new JsonObject();
    private ProfilePhoto localPhoto;
    private final JPanel localBadge = new JPanel() {
        @Override protected void paintComponent(Graphics graphics) {
            if (player == null) return;
            var g = (Graphics2D) graphics.create();
            g.setFont(getFont());
            badge(g, player, hand.size(), gamePixels(17), getHeight() / 2, player.equals(activeTurnPlayer()));
            g.dispose();
        }
    };
    private final JPanel cards = new JPanel(null) {
        @Override public boolean isOptimizedDrawingEnabled() { return false; }

        @Override public void doLayout() {
            int count = getComponentCount();
            if (count == 0) return;
            double scale = Math.min(handScale(getHeight()), Math.max(1, getWidth() / 22.0));
            int width = (int) Math.round(22 * scale), height = (int) Math.round(34 * scale);
            int expandedColor = handButtonColor(hoveredHandCard);
            double preferredSpread = handSpread(count, width, expandedColor);
            double compactSpread = handSpread(count, width, -1);
            double availableSpread = Math.max(0, getWidth() - width);
            double compactScale = compactSpread == 0 ? 1 : Math.min(1, availableSpread / compactSpread);
            double extra = preferredSpread - compactSpread;
            double extraScale = extra <= 0 ? 0 : Math.min(1, Math.max(0, availableSpread - compactSpread) / extra);
            double spread = compactSpread * compactScale + extra * extraScale;
            double x = Math.max(0, (getWidth() - width - spread) / 2);
            int baseline = Math.max(0, getHeight() - height - localHandInset());
            for (int index = 0; index < count; index++) {
                var card = handButton(index);
                if (!Double.valueOf(scale).equals(card.getClientProperty("cardScale"))) {
                    card.setIcon(sprites.outlinedIcon(card.getToolTipText(), scale));
                    card.putClientProperty("cardScale", scale);
                }
                double fromCenter = count == 1 ? 0 : 2.0 * index / (count - 1) - 1;
                double curveStrength = Math.max(0, Math.min(1, (count - 2) / 5.0));
                int curve = (int) Math.round(gamePixels(12) * curveStrength * fromCenter * fromCenter);
                int y = Math.max(0, baseline - curve);
                int headroom = Math.min(liftHeight(height), y);
                card.setBounds((int) Math.round(x), y - headroom, width, height + headroom);
                if (index + 1 < count) {
                    double compactGap = handGap(index, count, width, -1);
                    x += compactGap * compactScale + (handGap(index, count, width, expandedColor) - compactGap) * extraScale;
                }
            }
        }
    };
    private JButton hoveredHandCard;
    private final JLabel moveError = new JLabel();
    private final JButton draw = new JButton("Rút bài");
    private final JButton uno = new JButton("UNO") {
        @Override protected void paintComponent(Graphics graphics) {
            var g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            if (isEnabled()) {
                g.setComposite(AlphaComposite.SrcOver.derive(glowOpacity()));
                g.drawImage(unoGlow, 0, 0, getWidth(), getHeight(), null);
                g.setComposite(AlphaComposite.SrcOver);
            }
            if (getModel().isPressed()) g.translate(0, gamePixels(2));
            g.drawImage(isEnabled() ? unoArt : unoDisabledArt, 0, 0, getWidth(), getHeight(), null);
            g.dispose();
        }
    };
    private final JButton pass = new JButton("Bỏ lượt");
    private final Timer timer;
    private final BufferedImage unoArt;
    private final BufferedImage unoDisabledArt;
    private final BufferedImage unoGlow;
    private final Timer glowPulse = new Timer(45, event -> {
        if (!repaintGlows()) ((Timer) event.getSource()).stop();
    });
    private final Timer directionReminder = new Timer(30_000, event -> {
        remindDirection((Timer) event.getSource());
    });
    private int stackFrom;
    private int stackTotal;
    private long stackStarted;
    private String penaltyPlayer;
    private int penaltyAmount;
    private long penaltyStarted;
    private UiSize uiSize = UiSize.NORMAL;
    private JsonArray hand = new JsonArray();
    private JsonObject state;
    private JsonObject top;
    private String player;
    private boolean ended;
    private GameResults results;
    private Component previousGlass;
    private int frame;
    private final java.util.ArrayDeque<Flight> flights = new java.util.ArrayDeque<>();
    private final java.util.Map<String, Long> incomingCards = new java.util.HashMap<>();
    private final java.util.Map<String, OpponentDraw> opponentDraws = new java.util.HashMap<>();
    private boolean expectDrawnCards;

    private record OpponentDraw(int previousCount, int count, long start) {
        long startsAt(int index) { return start + index * DRAW_STAGGER_MS * 1_000_000L; }
    }

    private record Flight(String art, boolean fromStock) {}
    private record HandLift(double from, int target, long started) {
        double height() {
            double t = animationProgress(started, LIFT_DURATION_MS);
            double ease = t * (2 - t);
            return from + (target - from) * ease;
        }
    }
    private record Discard(String id, String art, int offset, String color, double heading) {}
    private record PlayMotion(String id, String art, Point from, double scale, int offset,
                              double angle, String opponent, int previousCount) {}
    private record CardPlacement(int x, int y, double angle) {}

    GamePanel(Path assets, Sprites sprites, LoginPanel login, java.util.function.Function<String, ProfilePhoto> avatars,
              Sender sender) {
        super(new BorderLayout(4, 4));
        this.sprites = sprites;
        unoArt = createUnoArt();
        unoDisabledArt = new java.awt.image.RescaleOp(
            new float[] {.50f, .50f, .50f, 1f}, new float[4], null).filter(unoArt, null);
        unoGlow = createPixelGlow(unoArt);
        cardSounds = new CardSounds(assets);
        arenaAssets = assets.resolve("arena");
        this.login = login;
        this.avatars = avatars;
        this.sender = sender;
        setBorder(BorderFactory.createEmptyBorder(12, 18, 4, 18));
        moveError.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
        moveError.setOpaque(true);
        moveError.setVisible(false);
        add(moveError, BorderLayout.NORTH);
        add(board, BorderLayout.CENTER);

        var lower = new JPanel(new BorderLayout(0, 4));
        var handRow = new JPanel(null) {
            @Override public Dimension getPreferredSize() {
                int extras = pass.isVisible() ? pass.getPreferredSize().height + gamePixels(6) : 0;
                return new Dimension(gamePixels(420), Math.max(gamePixels(HAND_ROW_HEIGHT),
                    gamePixels(UNO_BUTTON_SIZE + 12) + extras));
            }

            @Override protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                if (player == null || !player.equals(activeTurnPlayer())) return;
                int padding = gamePixels(3);
                int size = gamePixels(PROFILE_SIZE) + 2 * padding;
                int labelHeight = graphics.getFontMetrics(badgeFont()).getHeight() + 2 * padding;
                int y = badgeTop(localBadge.getHeight() / 2, size, labelHeight, gamePixels(4));
                paintTurnGlow((Graphics2D) graphics, localBadge.getX() + gamePixels(17), localBadge.getY() + y, size);
            }

            @Override public void doLayout() {
                Dimension passSize = pass.getPreferredSize();
                int unoSize = gamePixels(UNO_BUTTON_SIZE);
                int buttonWidth = Math.max(unoSize, passSize.width);
                int gap = gamePixels(10);
                int rightInset = gamePixels(28);
                int badgeWidth = gamePixels(PROFILE_SIZE + 54);
                int available = Math.max(1, getWidth() - badgeWidth - buttonWidth - 2 * gap - rightInset);
                double scale = handScale(getHeight());
                int cardWidth = (int) Math.round(scale * 22);
                int handWidth = Math.min(available, cardWidth + (int) Math.ceil(maxHandSpread(hand.size(), cardWidth)));
                int left = Math.max(0, Math.min((getWidth() - badgeWidth - handWidth - gap) / 2,
                    available - handWidth));
                localBadge.setBounds(left, 0, badgeWidth, getHeight());
                cards.setBounds(left + badgeWidth + gap, 0, handWidth, getHeight());
                int buttonX = getWidth() - rightInset - buttonWidth;
                int freeHeight = Math.max(0, getHeight() - unoSize
                    - (pass.isVisible() ? passSize.height + gamePixels(6) : 0));
                int buttonY = Math.min(freeHeight, freeHeight / 2 + gamePixels(12));
                uno.setBounds(buttonX + (buttonWidth - unoSize) / 2, buttonY, unoSize, unoSize);
                pass.setBounds(buttonX, buttonY + unoSize + gamePixels(6), buttonWidth, passSize.height);
            }
        };
        handRow.add(localBadge);
        handRow.add(cards);
        handRow.add(uno);
        handRow.add(pass);
        pass.setVisible(false);
        pass.setEnabled(false);
        lower.add(handRow, BorderLayout.CENTER);
        add(lower, BorderLayout.SOUTH);
        for (JPanel panel : new JPanel[] {lower, handRow, localBadge, cards}) panel.setOpaque(false);
        for (JComponent component : new JComponent[] {moveError, board, localBadge, uno, pass})
            component.setFont(login.controlFont());
        for (JButton button : new JButton[] {uno, pass}) {
            button.setFocusPainted(false);
            button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        }
        uno.setBorderPainted(false);
        uno.setContentAreaFilled(false);
        uno.setToolTipText("Hô UNO");
        draw.addActionListener(event -> {
            if (pendingPlay == null) sender.send("DRAW_CARD");
        });
        uno.addActionListener(event -> sender.send("CALL_UNO"));
        pass.addActionListener(event -> {
            if (pendingPlay == null) sender.send("PASS_DRAW");
        });
        timer = new Timer(16, event -> {
            long now = System.nanoTime();
            incomingCards.values().removeIf(start -> now - start >= DRAW_DURATION_MS * 1_000_000L);
            opponentDraws.values().removeIf(draw -> now - draw.startsAt(draw.count() - 1) >= DRAW_DURATION_MS * 1_000_000L);
            if (!flights.isEmpty() && ++frame >= 16) {
                if (!flights.removeFirst().fromStock()) cardSounds.play();
                frame = 0;
            }
            if (playedCard != null && animationProgress(playStarted, PLAY_DURATION_MS) >= 1) {
                cardSounds.play();
                if (playedCard.id().equals(reverseInFlight)) {
                    reverseInFlight = null;
                    animateDirection(directionEffect);
                }
                playedCard = playQueue.pollFirst();
                playStarted = System.nanoTime();
            }
            if (reverseAnimating && reverseInFlight == null
                && animationProgress(directionStarted, DIRECTION_DURATION_MS) >= 1) {
                reverseAnimating = false;
                updateControls();
            }
            if (wildPreview != null && wildChoice >= 0 && !wildSent
                && animationProgress(wildChosenAt, WHEEL_DURATION_MS) >= 1) {
                wildSent = true;
                sender.send("PLAY_CARD", "cardId", wildPreview.id(),
                    "chosenColor", String.valueOf(WILD_KEYS.charAt(wildChoice)));
            }
            boolean lifting = updateHandLifts();
            if (flights.isEmpty() && incomingCards.isEmpty() && opponentDraws.isEmpty()
                && playedCard == null && !lifting && (wildChoice < 0 || wildSent) && penaltyPlayer == null
                && animationProgress(stackStarted, 480) >= 1
                && animationProgress(directionStarted, DIRECTION_DURATION_MS) >= 1)
                ((Timer) event.getSource()).stop();
            repaint();
        });
    }

    private BufferedImage createUnoArt() {
        var icon = new BufferedImage(144, 144, BufferedImage.TYPE_INT_ARGB);
        var g = icon.createGraphics();
        g.scale(3, 3);
        Color ink = new Color(23, 17, 29);
        String[] fan = {"B_4", "Y_2", "G_7", "R_5"};
        int[] top = {12, 8, 6, 6};
        for (int index = 0; index < fan.length; index++) {
            var tile = (Graphics2D) g.create();
            tile.translate(12 + index * 8, top[index] + 11);
            tile.rotate(Math.toRadians((index - 1.5) * 8 - 8));
            sprites.paintOutlined(tile, fan[index], -7, -11, .68);
            tile.dispose();
        }
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.rotate(Math.toRadians(-12), 24, 32);
        g.setColor(ink);
        fillUnoOval(g, 20, 44, 25);
        g.setColor(new Color(116, 25, 37));
        fillUnoOval(g, 21, 42, 23);
        g.setColor(new Color(228, 49, 57));
        fillUnoOval(g, 21, 42, 21);
        String[] letters = {"#.#.#..#.###", "#.#.##.#.#.#", "#.#.#.##.#.#", "#.#.#..#.#.#", "###.#..#.###"};
        var lettering = new java.awt.geom.Area();
        var shadow = new java.awt.geom.Area();
        for (int row = 0; row < letters.length; row++) {
            for (int column = 0; column < letters[row].length(); column++) {
                if (letters[row].charAt(column) != '#') continue;
                int x = 12 + column * 2;
                int y = 27 + row * 2;
                lettering.add(new java.awt.geom.Area(new Rectangle(x, y, 2, 2)));
                shadow.add(new java.awt.geom.Area(new Rectangle(x, y + 1, 3, 2)));
            }
        }
        g.setColor(ink);
        g.fill(shadow);
        g.setColor(new Color(255, 223, 105));
        g.fill(lettering);
        g.dispose();
        return icon;
    }

    private static void fillUnoOval(Graphics2D g, int top, int width, int height) {
        var shape = new Path2D.Double();
        for (int row = 0; row < height; row++) {
            double y = (2 * row + 1 - height) / (double) height;
            int halfSpan = (int) Math.round(width / 2.0 * Math.sqrt(1 - y * y));
            int left = 24 - halfSpan;
            if (row == 0) shape.moveTo(left, top);
            else shape.lineTo(left, top + row);
            shape.lineTo(left, top + row + 1);
        }
        for (int row = height - 1; row >= 0; row--) {
            double y = (2 * row + 1 - height) / (double) height;
            int right = 24 + (int) Math.round(width / 2.0 * Math.sqrt(1 - y * y));
            shape.lineTo(right, top + row + 1);
            shape.lineTo(right, top + row);
        }
        shape.closePath();
        g.fill(shape);
    }

    private static BufferedImage createPixelGlow(BufferedImage art) {
        int width = art.getWidth(), height = art.getHeight();
        var glow = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                if ((art.getRGB(x, y) >>> 24) < 128) continue;
                int unit = Math.max(1, width / 48);
                for (int dy = -3 * unit; dy <= 3 * unit; dy++) {
                    for (int dx = -3 * unit; dx <= 3 * unit; dx++) {
                        int gx = x + dx, gy = y + dy;
                        int distance = dx * dx + dy * dy;
                        if (distance > 10 * unit * unit || gx < 0 || gx >= width || gy < 0 || gy >= height) continue;
                        int alpha = distance <= 2 * unit * unit ? 255 : distance <= 5 * unit * unit ? 155 : 74;
                        if (alpha > (glow.getRGB(gx, gy) >>> 24))
                            glow.setRGB(gx, gy, (alpha << 24) | (alpha == 255 ? 0xFFF5AB : 0xFFD24D));
                    }
                }
            }
        }
        return glow;
    }

    void setUiSize(UiSize size) {
        uiSize = size;
        size.apply(this);
        cards.revalidate();
        repaint();
    }

    void room(JsonObject info) { room = info; }
    void localPhoto(ProfilePhoto photo) { localPhoto = photo; }

    @Override protected void paintComponent(Graphics graphics) {
        if (arena != null) {
            var g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            g.drawImage(arena, 0, 0, getWidth(), getHeight(), null);
            g.dispose();
            return;
        }
        login.paintSky(graphics, getWidth(), getHeight());
        if (cards.getHeight() == 0) return;
        int centerY = getHeight() / 2;
        int width = (int) Math.round(getWidth() * .91);
        if (width < 2) return;
        int left = (getWidth() - width) / 2;
        double scale = Math.min(handScale(cards.getHeight()), Math.max(1, cards.getWidth() / 22.0));
        int cardHeight = (int) Math.round(34 * scale);
        Point handCenter = SwingUtilities.convertPoint(cards, cards.getWidth() / 2,
            cards.getHeight() - localHandInset() - cardHeight / 2, this);
        double relativeX = (handCenter.x - getWidth() / 2.0) / (width / 2.0);
        double curve = Math.sqrt(Math.max(.10, 1 - relativeX * relativeX));
        int edge = Math.max(2, gamePixels(6));
        int radius = (int) Math.round((handCenter.y - centerY) / curve);
        radius = Math.max(edge, Math.min(radius, centerY - board.getY()));
        int top = centerY - radius, height = 2 * radius;
        Color line = theme(LoginPanel.Tone.LINE);
        Color felt = LoginSky.blend(theme(LoginPanel.Tone.PANEL), line, .48);
        Color rim = LoginSky.blend(felt, line, .32);
        fillPixelOval(graphics, left, top + edge, width, height, new Color(0, 0, 0, 38));
        fillPixelOval(graphics, left, top, width, height, rim);
        fillPixelOval(graphics, left + edge, top + edge, width - 2 * edge, height - 2 * edge, felt);
    }

    @Override protected void paintChildren(Graphics graphics) {
        super.paintChildren(graphics);
        if (!moveError.isVisible()) {
            var brand = (Graphics2D) graphics.create();
            brand.translate(gamePixels(22), gamePixels(41));
            brand.scale(viewportScale(), viewportScale());
            login.paintBrand(brand, 0, 0, 0);
            brand.dispose();
        }
        paintDrawnCards((Graphics2D) graphics);
        if (playedCard != null) paintPlayedCard(graphics);
        var overlay = (Graphics2D) graphics.create(board.getX(), board.getY(), board.getWidth(), board.getHeight());
        board.paintOpponentDraws(overlay);
        board.paintDirection(overlay);
        board.paintPenalties(overlay);
        if (wildLanded() && !wildSent) board.paintWildWheel(overlay);
        overlay.dispose();
        if (player != null && player.equals(penaltyPlayer) && cards.getComponentCount() > 0) {
            JButton middle = handButton(cards.getComponentCount() / 2);
            int height = middle.getIcon().getIconHeight();
            Point center = SwingUtilities.convertPoint(cards, cards.getWidth() / 2,
                middle.getY() + middle.getHeight() - height / 2, this);
            paintPenaltyAmount((Graphics2D) graphics, penaltyAmount, center.x, center.y,
                penaltyNumberOpacity(), height);
        }
    }

    private void paintDrawnCards(Graphics2D graphics) {
        if (incomingCards.isEmpty()) return;
        Point start = SwingUtilities.convertPoint(board, board.stockX(), board.stockY(), this);
        for (int index = 0; index < cards.getComponentCount(); index++) {
            var card = handButton(index);
            Long started = incomingCards.get(Wire.string(hand.get(index).getAsJsonObject(), "id"));
            if (started == null || started > System.nanoTime()) continue;
            double endScale = card.getIcon().getIconHeight() / 34.0;
            Point end = SwingUtilities.convertPoint(card, card.getWidth() / 2,
                card.getHeight() - card.getIcon().getIconHeight() / 2, this);
            paintDrawFlight(graphics, start, end, endScale, 0, card.getToolTipText(), started);
        }
    }

    private void paintDrawFlight(Graphics2D graphics, Point start, Point end, double endScale,
                                 double endAngle, String art, long started) {
        double t = animationProgress(started, DRAW_DURATION_MS);
        double p = t * t * (3 - 2 * t);
        var g = (Graphics2D) graphics.create();
        g.translate(start.x + (end.x - start.x) * p,
            start.y + (end.y - start.y) * p - gamePixels(34) * Math.sin(Math.PI * p));
        g.scale(1, .55 + .45 * p);
        g.rotate(Math.toRadians(-50 * (1 - p) + endAngle * p));
        if (!art.equals("BACK")) g.scale(Math.max(.08, Math.min(1, Math.abs(t - .60) / .14)), 1);
        double scale = board.opponentScale() + (endScale - board.opponentScale()) * p;
        sprites.paintOutlined(g, t < .60 ? "BACK" : art, (int) (-11 * scale), (int) (-17 * scale), scale);
        g.dispose();
    }

    private void paintPlayedCard(Graphics graphics) {
        PlayMotion motion = playedCard;
        double t = animationProgress(playStarted, PLAY_DURATION_MS);
        double progress = t * t * (3 - 2 * t);
        int offset = motion.offset();
        Point destination = SwingUtilities.convertPoint(board, board.discardX(offset), board.discardY(offset), this);
        int x = (int) Math.round(motion.from().x + (destination.x - motion.from().x) * progress);
        int y = (int) Math.round(motion.from().y + (destination.y - motion.from().y) * progress
            - gamePixels(12) * Math.sin(Math.PI * progress));
        double scale = motion.scale() + (board.discardScale() - motion.scale()) * progress;
        double angle = motion.angle() + board.discardAngle(offset) * progress;
        String art = motion.opponent() != null && t < .18 ? "BACK" : motion.art();
        board.card((Graphics2D) graphics, art, x, y, scale, angle);
    }

    private Color theme(LoginPanel.Tone tone) { return login.color(tone); }

    static Color wildColor(String color) {
        return switch (color) {
            case "R" -> new Color(222, 47, 49);
            case "B" -> new Color(44, 120, 229);
            case "G" -> new Color(38, 164, 76);
            default -> new Color(241, 181, 35);
        };
    }

    private static Arc2D wheelWedge(int index) {
        return new Arc2D.Double(3, 3, 58, 58, 49 + 90 * index, 82, Arc2D.PIE);
    }

    private static BufferedImage[][] wheelImages() {
        var images = new BufferedImage[4][WHEEL_HOVER_IMAGE + 1];
        for (int index = 0; index < images.length; index++) {
            Color color = wildColor(String.valueOf(WILD_KEYS.charAt(index)));
            var wedge = wheelWedge(index);
            for (int variant = 0; variant < images[index].length; variant++) {
                boolean hover = variant == WHEEL_HOVER_IMAGE;
                int depth = WHEEL_BASE_DEPTH + (hover ? 0 : variant);
                var image = new BufferedImage(WHEEL_TILE, WHEEL_TILE + depth, BufferedImage.TYPE_INT_ARGB);
                var g = image.createGraphics();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
                g.translate(0, depth);
                for (int layer = depth; layer > 0; layer--) {
                    g.setColor(LoginSky.blend(color, Color.BLACK, .28 + .15 * layer / depth));
                    g.fill(wedge);
                    g.translate(0, -1);
                }
                g.setColor(hover ? LoginSky.blend(color, Color.WHITE, .20) : color);
                g.fill(wedge);
                g.dispose();
                images[index][variant] = image;
            }
        }
        return images;
    }

    private static double wheelEase(double elapsed) {
        double x = Math.max(0, Math.min(elapsed, 1));
        // CSS cubic-bezier(.22, 1, .36, 1): invert the time coordinate before sampling progress.
        double low = 0, high = 1;
        for (int step = 0; step < 14; step++) {
            double t = (low + high) / 2, remaining = 1 - t;
            double sampleX = 3 * remaining * remaining * t * .22 + 3 * remaining * t * t * .36 + t * t * t;
            if (sampleX < x) low = t;
            else high = t;
        }
        return 1 - Math.pow(1 - (low + high) / 2, 3);
    }

    private boolean wildLanded() {
        return wildPreview != null && playedCard != wildPreview && !playQueue.contains(wildPreview);
    }

    private void clearWildPreview() {
        if (wildPreview != null) {
            playQueue.remove(wildPreview);
            if (playedCard == wildPreview) {
                playedCard = playQueue.pollFirst();
                playStarted = System.nanoTime();
            }
        }
        wildPreview = null;
        wildChoice = -1;
        board.setWheelHover(-1);
        wildSent = false;
        repaint();
    }

    private Font badgeFont() {
        return login.controlFont().deriveFont((float) gamePixels(16));
    }

    private static int badgeTop(int centerY, int size, int labelHeight, int gap) {
        return Math.max(labelHeight + gap + 1, centerY - size / 2);
    }

    private void badge(Graphics2D g, String name, int count, int x, int centerY, boolean current) {
        g.setFont(badgeFont());
        int padding = gamePixels(3);
        int photoSize = gamePixels(PROFILE_SIZE);
        int size = photoSize + 2 * padding, gap = gamePixels(4);
        var fm = g.getFontMetrics();
        int labelHeight = fm.getHeight() + 2 * padding;
        int y = badgeTop(centerY, size, labelHeight, gap);
        int nameLimit = gamePixels(125) - 2 * padding;
        String display = name;
        if (fm.stringWidth(display) > nameLimit) {
            while (display.length() > 1 && fm.stringWidth(display + "…") > nameLimit)
                display = display.substring(0, display.offsetByCodePoints(display.length(), -1));
            display += "…";
        }
        Color ink = theme(LoginPanel.Tone.TEXT);
        Color edge = theme(current ? LoginPanel.Tone.TEXT : LoginPanel.Tone.LINE);
        Color fill = theme(current ? LoginPanel.Tone.STRIP : LoginPanel.Tone.INPUT);
        int labelY = y - gap - labelHeight;
        if (current && !name.equals(player)) paintTurnGlow(g, x, y, size);
        drawBadgeBox(g, x, labelY, fm.stringWidth(display) + 2 * padding, labelHeight, fill, edge);
        g.setColor(ink);
        g.drawString(display, x + padding, labelY + padding + fm.getAscent());

        drawBadgeBox(g, x, y, size, size, fill, edge);
        var photos = room.getAsJsonObject("avatars");
        ProfilePhoto photo = name.equals(player) ? localPhoto
            : photos != null && photos.has(name) ? avatars.apply(Wire.string(photos, name)) : null;
        if (photo != null)
            photo.paint(g, name.equals(player) ? localBadge : board, x + padding, y + padding, photoSize);
        else ProfilePhoto.paintPlaceholder(g, this, x, y, size);

        String remaining = Integer.toString(count);
        int countX = x + size + gap;
        int countY = y + size - labelHeight;
        int countWidth = Math.max(gamePixels(24), fm.stringWidth(remaining) + 2 * padding);
        drawBadgeBox(g, countX, countY, countWidth, labelHeight, fill, edge);
        g.setColor(ink);
        g.drawString(remaining, countX + (countWidth - fm.stringWidth(remaining)) / 2,
            countY + padding + fm.getAscent());
    }

    private static BufferedImage turnGlow() {
        var mask = new BufferedImage(48, 48, BufferedImage.TYPE_INT_ARGB);
        var g = mask.createGraphics();
        g.fillRect(3, 3, 42, 42);
        g.dispose();
        return createPixelGlow(mask);
    }

    private static float glowOpacity() {
        return (float) (.83 + .15 * Math.sin(System.nanoTime() / 230_000_000.0));
    }

    private static void paintTurnGlow(Graphics2D graphics, int x, int y, int size) {
        var g = (Graphics2D) graphics.create();
        g.setComposite(AlphaComposite.SrcOver.derive(glowOpacity()));
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        int inset = Math.round(size * (3f / 42));
        int side = size + 2 * inset;
        g.drawImage(TURN_GLOW, x - inset, y - inset, side, side, null);
        g.dispose();
    }

    private boolean repaintGlows() {
        if (!isShowing()) return false;
        if (uno.isEnabled()) uno.repaint();
        String active = activeTurnPlayer();
        if (active.isEmpty()) return uno.isEnabled();
        JComponent surface;
        Point anchor;
        if (active.equals(player)) {
            surface = localBadge;
            anchor = new Point(gamePixels(17), localBadge.getHeight() / 2);
        } else {
            int seat = players.indexOf(active);
            int south = players.indexOf(player);
            if (seat < 0 || south < 0) return uno.isEnabled();
            surface = board;
            anchor = board.opponentBadgeAnchor(Math.floorMod(seat - south, players.size()));
        }
        int padding = gamePixels(3);
        int size = gamePixels(PROFILE_SIZE) + 2 * padding;
        int labelHeight = getFontMetrics(badgeFont()).getHeight() + 2 * padding;
        int top = badgeTop(anchor.y, size, labelHeight, gamePixels(4));
        Point corner = SwingUtilities.convertPoint(surface, anchor.x, top, this);
        int inset = Math.round(size * (3f / 42)) + 1;
        repaint(corner.x - inset, corner.y - inset, size + 2 * inset, size + 2 * inset);
        return true;
    }

    private void dimPenaltyCard(Graphics2D g, int x, int y, int width, int height) {
        int alpha = (int) Math.round(150 * animationProgress(penaltyStarted, 200));
        g.setColor(new Color(12, 8, 20, alpha));
        g.fillRect(x, y, width, height);
    }

    private double penaltyNumberOpacity() {
        return Math.max(0, Math.min(1, (animationProgress(penaltyStarted, 420) - .48) / .52));
    }

    private static int penaltyTextHeight(int cardHeight) {
        return (int) Math.round(cardHeight * .614125);
    }

    private void paintPenaltyAmount(Graphics2D graphics, int count, int x, int y, double opacity, int cardHeight) {
        if (opacity <= 0) return;
        var g = (Graphics2D) graphics.create();
        g.setComposite(AlphaComposite.SrcOver.derive((float) opacity));
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
        String value = "+" + count;
        int edge = Math.max(1, gamePixels(3));
        var context = g.getFontRenderContext();
        var font = login.controlFont().deriveFont(100f);
        double glyphHeight = font.createGlyphVector(context, value).getVisualBounds().getHeight();
        float size = (float) (100 * Math.max(1, penaltyTextHeight(cardHeight) - 2 * edge) / glyphHeight);
        var glyphs = font.deriveFont(size).createGlyphVector(context, value);
        var bounds = glyphs.getVisualBounds();
        float left = (float) (x - bounds.getCenterX()), baseline = (float) (y - bounds.getCenterY());
        g.setColor(new Color(28, 15, 20));
        for (int dx = -1; dx <= 1; dx++)
            for (int dy = -1; dy <= 1; dy++) g.drawGlyphVector(glyphs, left + dx * edge, baseline + dy * edge);
        g.setColor(Color.WHITE);
        g.drawGlyphVector(glyphs, left, baseline);
        g.dispose();
    }

    private static void drawBadgeBox(Graphics2D g, int x, int y, int width, int height, Color fill, Color edge) {
        g.setColor(fill);
        g.fillRect(x, y, width, height);
        g.setColor(edge);
        g.drawRect(x, y, width - 1, height - 1);
    }

    private double handScale(int height) {
        return Math.max(1, Math.min(3 * CARD_ZOOM * effectiveScale(),
            Math.min(height, gamePixels(HAND_ROW_HEIGHT)) / 42.5));
    }

    private double viewportScale() {
        if (getWidth() <= 0 || getHeight() <= 0) return 1;
        return Math.min(1, Math.min(getWidth() / 1100.0, getHeight() / 720.0));
    }

    private double effectiveScale() { return uiSize.factor() * viewportScale(); }

    private int gamePixels(int value) { return (int) Math.round(value * effectiveScale()); }

    private int localHandInset() {
        Insets insets = getInsets();
        int tableHeight = Math.max(0, getHeight() - insets.top - insets.bottom - gamePixels(HAND_ROW_HEIGHT)
            - ((BorderLayout) getLayout()).getVgap());
        int northTop = insets.top + (int) (tableHeight * .15)
            - (int) Math.round(17 * board.opponentScale(tableHeight)) - gamePixels(5);
        return Math.max(0, (int) Math.round(northTop * .55));
    }

    private double handGap(int index, int count, int width, int expandedColor) {
        if (count > COLOR_STACK_THRESHOLD) {
            int color = handButtonColor(handButton(index));
            if (color != handButtonColor(handButton(index + 1))) return width * .15;
            return width * (color == expandedColor ? .50 : .15);
        }
        if (index >= OPEN_HAND_LIMIT - 1) return width * .28;
        double visibleFraction = Math.max(.40, .74 - Math.max(0, count - 2) * .044);
        return width * visibleFraction;
    }

    private JButton handButton(int index) {
        // Swing paints the components with lower z-order on top, so the rightmost card comes first.
        return (JButton) cards.getComponent(cards.getComponentCount() - 1 - index);
    }

    private static int handButtonColor(JButton button) {
        return button == null ? -1 : (int) button.getClientProperty("handColor");
    }

    private double handSpread(int count, int width, int expandedColor) {
        double spread = 0;
        for (int index = 0; index < count - 1; index++) spread += handGap(index, count, width, expandedColor);
        return spread;
    }

    private double maxHandSpread(int count, int width) {
        double spread = handSpread(count, width, -1);
        if (count <= COLOR_STACK_THRESHOLD) return spread;
        int largestGroup = 1;
        int groupSize = 1;
        for (int index = 1; index < count; index++) {
            groupSize = handButtonColor(handButton(index)) == handButtonColor(handButton(index - 1))
                ? groupSize + 1 : 1;
            largestGroup = Math.max(largestGroup, groupSize);
        }
        return spread + (largestGroup - 1) * width * (.50 - .15);
    }

    private void setHoveredHandCard(JButton button) {
        int previousColor = handButtonColor(hoveredHandCard);
        hoveredHandCard = button;
        if (hand.size() > COLOR_STACK_THRESHOLD && previousColor != handButtonColor(button)) {
            cards.doLayout();
            cards.repaint();
        }
        timer.start();
    }

    private static int liftHeight(int cardHeight) {
        return (int) Math.round(cardHeight / 4.0);
    }

    private static double animationProgress(long start, long durationMs) {
        return Math.min(1, (System.nanoTime() - start) / (durationMs * 1_000_000.0));
    }

    private int availableLift(JButton button) {
        int cardHeight = button.getIcon().getIconHeight();
        return Math.min(liftHeight(cardHeight), Math.max(0, button.getHeight() - cardHeight));
    }

    private boolean canRaise(JButton button) {
        Object id = button.getClientProperty("cardId");
        return !incomingCards.containsKey(id) && (wildPreview == null || !wildPreview.id().equals(id));
    }

    private int currentLift(JButton button) {
        return button.getClientProperty("handLift") instanceof HandLift lift ? (int) Math.round(lift.height()) : 0;
    }

    private boolean updateHandLifts() {
        boolean moving = false;
        for (Component child : cards.getComponents()) {
            var button = (JButton) child;
            int target = button == hoveredHandCard && canRaise(button) ? availableLift(button) : 0;
            var lift = (HandLift) button.getClientProperty("handLift");
            if ((lift == null ? 0 : lift.target()) != target) {
                lift = new HandLift(lift == null ? 0 : lift.height(), target, System.nanoTime());
                button.putClientProperty("handLift", lift);
            }
            if (lift != null && animationProgress(lift.started(), LIFT_DURATION_MS) < 1) moving = true;
        }
        return moving;
    }

    void refreshArenaTheme() {
        int scene = Math.max(1, login.currentSky());
        try {
            Path background = arenaAssets.resolve("table-scene-%02d.png".formatted(scene));
            if (!java.nio.file.Files.isRegularFile(background))
                background = arenaAssets.resolve("arena-clouds-%02d.png".formatted(scene));
            arena = ImageIO.read(background.toFile());
        } catch (IOException ex) {
            arena = null;
        }
        Color ink = theme(LoginPanel.Tone.TEXT);
        moveError.setBackground(theme(LoginPanel.Tone.INPUT));
        moveError.setForeground(ink);
        for (JButton button : new JButton[] {uno, pass}) {
            button.setForeground(ink);
            button.setBackground(theme(LoginPanel.Tone.HEADER));
            button.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(theme(LoginPanel.Tone.LINE)),
                BorderFactory.createEmptyBorder(5, 12, 5, 12)));
        }
        repaint();
    }

    void begin(String name, JsonObject message) {
        dismissResults();
        refreshArenaTheme();
        player = name;
        ended = false;
        state = null;
        top = message.getAsJsonObject("top");
        players.clear();
        for (var item : message.getAsJsonArray("players")) players.add(item.getAsString());
        discard.clear();
        discardSequence = 0;
        appendDiscard(null);
        moveError.setVisible(false);
        stackFrom = stackTotal = 0;
        stackStarted = 0;
        penaltyPlayer = null;
        flights.clear();
        incomingCards.clear();
        opponentDraws.clear();
        expectDrawnCards = false;
        pendingPlay = null;
        clearWildPreview();
        playedCard = null;
        playQueue.clear();
        reverseInFlight = null;
        reverseAnimating = false;
        timer.stop();
        frame = 0;
        hand(message.getAsJsonArray("hand"));
        updateControls();
        animateDirection(1);
        directionReminder.restart();
    }

    void hand(JsonArray newHand) {
        var sorted = new java.util.ArrayList<JsonObject>(newHand.size());
        for (var item : newHand) sorted.add(item.getAsJsonObject());
        // The server appends drawn cards. A stable color sort keeps them last within their group.
        sorted.sort(Comparator.comparingInt(GamePanel::handColorOrder));
        var displayHand = new JsonArray();
        sorted.forEach(displayHand::add);
        if (expectDrawnCards) {
            expectDrawnCards = false;
            var previousIds = new java.util.HashSet<String>();
            for (var item : hand) previousIds.add(Wire.string(item.getAsJsonObject(), "id"));
            long start = System.nanoTime();
            for (var card : sorted) {
                String id = Wire.string(card, "id");
                if (!previousIds.contains(id)) {
                    incomingCards.put(id, start);
                    start += DRAW_STAGGER_MS * 1_000_000L;
                }
            }
            if (!incomingCards.isEmpty()) timer.start();
        }
        if (hand.equals(displayHand) && cards.getComponentCount() == displayHand.size()) return;
        hand = displayHand;
        hoveredHandCard = null;
        cards.removeAll();
        for (var item : hand) {
            JsonObject card = item.getAsJsonObject();
            String art = Sprites.art(card);
            String id = Wire.string(card, "id");
            var button = new JButton(sprites.outlinedIcon(art, 3 * CARD_ZOOM * effectiveScale())) {
                @Override protected void paintComponent(Graphics graphics) {
                    if (!canRaise(this)) return;
                    var lifted = graphics.create();
                    lifted.translate(0, -Math.min(currentLift(this), availableLift(this)));
                    super.paintComponent(lifted);
                    if (player != null && player.equals(penaltyPlayer)) {
                        int height = getIcon().getIconHeight();
                        dimPenaltyCard((Graphics2D) lifted, 0, getHeight() - height, getIcon().getIconWidth(), height);
                    }
                    lifted.dispose();
                }
            };
            button.putClientProperty("cardId", id);
            button.putClientProperty("handColor", handColorOrder(card));
            button.setVerticalAlignment(SwingConstants.BOTTOM);
            button.setBorder(BorderFactory.createEmptyBorder());
            button.setBorderPainted(false);
            button.setContentAreaFilled(false);
            button.setFocusPainted(false);
            button.setRolloverEnabled(true);
            button.addMouseListener(new java.awt.event.MouseAdapter() {
                @Override public void mouseEntered(java.awt.event.MouseEvent event) {
                    setHoveredHandCard(button);
                }
                @Override public void mouseExited(java.awt.event.MouseEvent event) {
                    SwingUtilities.invokeLater(() -> {
                        if (hoveredHandCard == button) setHoveredHandCard(null);
                    });
                }
            });
            button.setToolTipText(art);
            button.getAccessibleContext().setAccessibleName(art);
            button.addActionListener(event -> playCard(card, button));
            cards.add(button, 0);
        }
        cards.revalidate();
        cards.getParent().revalidate();
        repaint();
        updateControls();
    }

    private static int handColorOrder(JsonObject card) {
        Card.Kind kind = Card.Kind.valueOf(Wire.string(card, "kind"));
        if (kind == Card.Kind.WILD || kind == Card.Kind.WILD_FOUR) return Card.Color.values().length;
        return Card.Color.valueOf(Wire.string(card, "color")).ordinal();
    }

    void state(JsonObject incoming) {
        int direction = incoming.get("direction").getAsInt();
        if (state != null && state.get("direction").getAsInt() != direction) {
            String id = Wire.string(incoming.getAsJsonObject("top"), "id");
            reverseAnimating = true;
            if ((playedCard != null && id.equals(playedCard.id()))
                || playQueue.stream().anyMatch(motion -> id.equals(motion.id()))) {
                reverseInFlight = id;
                directionEffect = direction;
                directionStarted = 0;
            } else {
                animateDirection(direction);
            }
        }
        state = incoming;
        var newTop = state.getAsJsonObject("top");
        if (!newTop.equals(top)) {
            top = newTop;
            appendDiscard(Wire.string(state, "color"));
        }
        if (wildSent && wildPreview != null && wildPreview.id().equals(Wire.string(newTop, "id"))) {
            pendingPlay = null;
            clearWildPreview();
        }
        int penalty = state.get("pendingDraw").getAsInt();
        if (penalty != stackTotal) {
            stackFrom = stackTotal;
            stackTotal = penalty;
            stackStarted = penalty == 0 ? 0 : System.nanoTime();
            if (penalty > 0 && playedCard != null)
                stackStarted = Math.max(stackStarted, playStarted + PLAY_DURATION_MS * 1_000_000L);
            if (penalty > 0) timer.start();
        }
        updateControls();
        board.repaint();
    }

    private void appendDiscard(String color) {
        String art = Sprites.art(top);
        String id = Wire.string(top, "id");
        PlayMotion motion = playedCard != null && id.equals(playedCard.id()) ? playedCard
            : playQueue.stream().filter(queued -> id.equals(queued.id())).findFirst().orElse(null);
        discard.addLast(new Discard(id, art, discardSequence++ % 7,
            art.startsWith("WILD") ? color : null, motion == null ? 0 : motion.angle()));
        if (discard.size() > 6) discard.removeFirst();
    }

    private void animateDirection(int direction) {
        directionEffect = direction;
        directionStarted = System.nanoTime();
        timer.start();
    }

    private void remindDirection(Timer reminder) {
        if (!isShowing() || ended) reminder.stop();
        else if (state != null && !wildLanded() && !reverseAnimating && stackTotal == 0)
            animateDirection(state.get("direction").getAsInt());
    }

    private String activeTurnPlayer() {
        return !ended && state != null && state.has("current")
            && !reverseAnimating && (!state.has("turnPaused") || !state.get("turnPaused").getAsBoolean())
            ? Wire.string(state, "current") : "";
    }

    private void updateControls() {
        boolean myTurn = player != null && player.equals(activeTurnPlayer());
        boolean canPass = myTurn && state.has("canPassDraw") && state.get("canPassDraw").getAsBoolean();
        boolean stacking = state != null && state.get("pendingDraw").getAsInt() > 0;
        pass.setVisible(canPass);
        pass.setEnabled(canPass);
        draw.setEnabled(myTurn && !canPass);
        draw.setText(stacking ? "Chịu phạt" : "Rút bài");
        for (Component component : cards.getComponents()) {
            var card = (JButton) component;
            String art = card.getToolTipText();
            card.setEnabled(myTurn && (!stacking || art.equals("WILD_FOUR") || art.endsWith("_DRAW_TWO")));
        }
        uno.setEnabled(false);
        if (!ended && state != null) {
            for (var item : state.getAsJsonArray("unoOpen")) {
                String name = item.getAsString();
                if (player.equals(name)) uno.setEnabled(hand.size() == 1);
            }
        }
        if (uno.isEnabled() || !activeTurnPlayer().isEmpty()) glowPulse.start();
        else glowPulse.stop();
        localBadge.getParent().repaint();
        board.repaint();
    }

    private void playCard(JsonObject card, JButton button) {
        if (pendingPlay != null) return;
        String id = Wire.string(card, "id");
        if (incomingCards.containsKey(id)) return;
        cardSounds.select();
        int height = button.getIcon().getIconHeight();
        int rise = currentLift(button);
        Point center = SwingUtilities.convertPoint(button, button.getWidth() / 2,
            button.getHeight() - height / 2 - rise, this);
        pendingPlay = new PlayMotion(id, Sprites.art(card), center, height / 34.0, discardSequence % 7, 0, null, 0);
        sender.send(pendingPlay.art().startsWith("WILD") ? "PREVIEW_WILD" : "PLAY_CARD", "cardId", id);
    }

    void previewWild(String id) {
        if (pendingPlay == null || !pendingPlay.id().equals(id) || wildPreview != null) return;
        wildPreview = pendingPlay;
        animatePlay(wildPreview);
        cards.repaint();
    }

    void rejectAction(String message) {
        moveError.setText(message);
        moveError.setVisible(true);
        if (pendingPlay == null) return;
        pendingPlay = null;
        clearWildPreview();
        cards.repaint();
    }

    void event(JsonObject message) {
        moveError.setVisible(false);
        String action = Wire.string(message, "action");
        int count = message.get("count").getAsInt();
        if (action.equals("PLAY_CARD")) {
            String actor = Wire.string(message, "player");
            if (player.equals(actor) && pendingPlay != null) {
                if (wildPreview == null) {
                    animatePlay(pendingPlay);
                    pendingPlay = null;
                }
            } else if (message.has("cardIndex") && !player.equals(actor)) {
                animateOpponentPlay(message, actor);
            } else {
                enqueue(Wire.string(message, "art"), false, 1);
            }
        } else if (action.equals("PENALTY_START")) {
            penaltyPlayer = Wire.string(message, "player");
            penaltyAmount = count;
            penaltyStarted = System.nanoTime();
            if (penaltyPlayer.equals(player) && pendingPlay != null) {
                pendingPlay = null;
                clearWildPreview();
            }
            timer.start();
        } else if (action.equals("DRAW_CARD") || action.equals("CATCH_UNO")) {
            if (action.equals("DRAW_CARD") && count > 0) cardSounds.draw();
            String recipient = Wire.string(message, "player");
            if (action.equals("DRAW_CARD") && recipient.equals(penaltyPlayer)) penaltyPlayer = null;
            if (count > 0 && player.equals(recipient)) expectDrawnCards = true;
            else if (count > 0 && state != null) {
                var counts = state.getAsJsonObject("counts");
                if (counts.has(recipient)) {
                    opponentDraws.put(recipient, new OpponentDraw(counts.get(recipient).getAsInt(), count, System.nanoTime()));
                    timer.start();
                }
            }
        } else if (action.equals("LEAVE_ROOM") && Wire.string(message, "player").equals(penaltyPlayer)) {
            penaltyPlayer = null;
        }
    }

    private void animatePlay(PlayMotion motion) {
        if (playedCard == null) {
            playedCard = motion;
            playStarted = System.nanoTime();
            timer.start();
        } else {
            playQueue.addLast(motion);
        }
    }

    private void animateOpponentPlay(JsonObject message, String opponent) {
        int south = players.indexOf(player), seat = players.indexOf(opponent);
        if (south < 0 || seat < 0) return;
        int offset = Math.floorMod(seat - south, players.size());
        int count = message.get("handCount").getAsInt();
        int cardIndex = message.get("cardIndex").getAsInt();
        if (cardIndex < 0 || count <= cardIndex) return;
        boolean north = isNorthSeat(offset), west = !north && offset == 1;
        double scale = board.opponentScale();
        CardPlacement[] layout = board.opponentHandLayout(count, scale, north, west);
        CardPlacement slot = layout[Math.min(cardIndex, layout.length - 1)];
        int depth = cardIndex >= OPPONENT_CARD_LIMIT ? board.stackDepth(count) : 0;
        var stackOffset = AffineTransform.getRotateInstance(Math.toRadians(slot.angle()))
            .transform(new Point(depth / 3, -depth), null);
        Point origin = SwingUtilities.convertPoint(board, slot.x() + (int) Math.round(stackOffset.getX()),
            slot.y() + (int) Math.round(stackOffset.getY()), this);
        double heading = north ? 180 : west ? 90 : -90;
        animatePlay(new PlayMotion(Wire.string(message, "cardId"), Wire.string(message, "art"),
            origin, scale, discardSequence % 7, heading, opponent, count));
    }

    private boolean isNorthSeat(int offset) {
        return players.size() == 2 || players.size() == 4 && offset == 2;
    }

    private void enqueue(String art, boolean fromStock, int count) {
        for (int i = 0; i < count && flights.size() < 12; i++) flights.add(new Flight(art, fromStock));
        if (!flights.isEmpty() && !timer.isRunning()) timer.start();
    }

    void finish(JsonObject message) {
        ended = true;
        penaltyPlayer = null;
        directionReminder.stop();
        updateControls();
        dismissResults();
        JRootPane root = getRootPane();
        if (root == null) return;
        previousGlass = root.getGlassPane();
        results = new GameResults(login, uiSize, player, message, row -> {
            String name = Wire.string(row, "player");
            if (name.equals(player)) return localPhoto;
            String avatarId = row.has("avatarId") ? Wire.string(row, "avatarId") : "";
            if (avatarId.isEmpty() && room.has("avatars") && room.getAsJsonObject("avatars").has(name))
                avatarId = Wire.string(room.getAsJsonObject("avatars"), name);
            return avatarId.isEmpty() ? null : avatars.apply(avatarId);
        }, sender);
        root.setGlassPane(results);
        results.setVisible(true);
        results.requestFocusInWindow();
    }

    void dismissResults() {
        if (results == null) return;
        results.stop();
        results.setVisible(false);
        JRootPane root = getRootPane();
        if (root != null && root.getGlassPane() == results) root.setGlassPane(previousGlass);
        results = null;
        previousGlass = null;
    }

    void resultVotes(JsonObject message) {
        if (results != null) results.updateVotes(message.getAsJsonArray("members"), message.getAsJsonArray("votes"));
    }

    void refreshResultAvatars() {
        if (results != null) results.refreshPortraits();
    }

    private static String colorLabel(String color) {
        return switch (color) { case "R" -> "đỏ"; case "B" -> "xanh dương"; case "G" -> "xanh lá"; default -> "vàng"; };
    }

    private void fillPixelOval(Graphics graphics, int left, int top, int width, int height, Color color) {
        if (width <= 0 || height <= 0) return;
        int pixel = Math.max(2, gamePixels(4));
        double radius = width / 2.0;
        graphics.setColor(color);
        for (int row = 0; row < height; row += pixel) {
            int band = Math.min(pixel, height - row);
            double relativeY = 2 * (row + band / 2.0) / height - 1;
            double halfWidth = radius * Math.sqrt(1 - relativeY * relativeY);
            int inset = (int) Math.round((radius - halfWidth) / pixel) * pixel;
            graphics.fillRect(left + inset, top + row, width - 2 * inset, band);
        }
    }

    private final class Board extends JPanel {
        private int hoveredWheelIndex = -1;

        Board() {
            setOpaque(false);
            setToolTipText("");
            var mouse = new java.awt.event.MouseAdapter() {
                @Override public void mouseMoved(java.awt.event.MouseEvent event) {
                    boolean choosing = wildLanded() && wildChoice < 0;
                    setWheelHover(choosing ? wheelIndex(event.getPoint()) : -1);
                    boolean clickable = choosing ? hoveredWheelIndex >= 0
                        : pendingPlay == null && (draw.isEnabled() && stockBounds().contains(event.getPoint())
                            || catchTargetAt(event.getPoint()) != null);
                    setCursor(clickable
                        ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
                }
                @Override public void mouseExited(java.awt.event.MouseEvent event) {
                    setWheelHover(-1);
                }

                @Override public void mouseClicked(java.awt.event.MouseEvent event) {
                    if (!SwingUtilities.isLeftMouseButton(event)) return;
                    if (wildLanded() && wildChoice < 0) {
                        int index = wheelIndex(event.getPoint());
                        if (index >= 0) {
                            setWheelHover(-1);
                            wildChoice = index;
                            wildChosenAt = System.nanoTime();
                            timer.start();
                        }
                    } else if (pendingPlay == null) {
                        String target = catchTargetAt(event.getPoint());
                        if (target != null) sender.send("CATCH_UNO", "targetPlayerId", target);
                        else if (stockBounds().contains(event.getPoint())) draw.doClick(0);
                    }
                }
            };
            addMouseListener(mouse);
            addMouseMotionListener(mouse);
        }

        @Override public String getToolTipText(java.awt.event.MouseEvent event) {
            if (wildLanded() && wildChoice < 0) {
                int index = wheelIndex(event.getPoint());
                return index < 0 ? null : colorLabel(String.valueOf(WILD_KEYS.charAt(index)));
            }
            String target = catchTargetAt(event.getPoint());
            if (target != null) return "Bắt UNO: " + target;
            return draw.isEnabled() && stockBounds().contains(event.getPoint()) ? draw.getText() : null;
        }

        private String catchTargetAt(Point position) {
            if (ended || state == null) return null;
            int south = players.indexOf(player);
            if (south < 0) return null;
            int padding = gamePixels(3);
            int size = gamePixels(PROFILE_SIZE) + 2 * padding;
            int labelHeight = getFontMetrics(badgeFont()).getHeight() + 2 * padding;
            for (var item : state.getAsJsonArray("unoOpen")) {
                String name = item.getAsString();
                int seat = players.indexOf(name);
                if (seat < 0 || seat == south) continue;
                Point anchor = opponentBadgeAnchor(Math.floorMod(seat - south, players.size()));
                int top = badgeTop(anchor.y, size, labelHeight, gamePixels(4));
                if (new Rectangle(anchor.x, top, size, size).contains(position)) return name;
            }
            return null;
        }

        private void setWheelHover(int index) {
            if (hoveredWheelIndex == index) return;
            hoveredWheelIndex = index;
            repaint();
        }
        private AffineTransform wheelTransform() {
            int preferredWidth = Math.max(1, gamePixels(276));
            double preferredHeight = preferredWidth * (230.0 / 276);
            double fit = Math.min(1, Math.min(Math.max(1, getWidth() - 24) / (double) preferredWidth,
                Math.max(1, getHeight() - 32) / preferredHeight));
            double width = preferredWidth * fit;
            double height = preferredHeight * fit;
            double verticalMargin = Math.min(height / 2 + 14, getHeight() / 2.0);
            double centerY = Math.max(verticalMargin,
                Math.min(getHeight() - verticalMargin, discardCenterY() - gamePixels(43)));
            var transform = AffineTransform.getTranslateInstance(getWidth() / 2.0, centerY);
            transform.scale(width / WHEEL_TILE, height / WHEEL_TILE);
            transform.translate(-WHEEL_TILE / 2.0, -WHEEL_TILE / 2.0);
            return transform;
        }

        private int wheelIndex(Point point) {
            try {
                var local = wheelTransform().inverseTransform(point, null);
                for (int index = 0; index < 4; index++) if (wheelWedge(index).contains(local)) return index;
            } catch (java.awt.geom.NoninvertibleTransformException ignored) {
                // No selectable area when the wheel has no drawable bounds.
            }
            return -1;
        }

        private void paintWildWheel(Graphics2D graphics) {
            double elapsed = wildChoice < 0 ? 0 : animationProgress(wildChosenAt, WHEEL_DURATION_MS);
            var g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            AffineTransform base = wheelTransform();
            for (int order = 0; order < 4; order++) {
                int index = wildChoice < 0 ? order : (wildChoice + 1 + order) % 4;
                boolean chosen = index == wildChoice;
                double start = chosen ? .57 : .15 + order * .12;
                double alpha = wildChoice < 0 ? 1 : 1 - wheelEase((elapsed - start) / (1 - start));
                if (alpha < .01) continue;
                int rise = chosen ? Math.min(WHEEL_MAX_RISE,
                    (int) Math.round(5 * wheelEase(elapsed / .28))) : 0;
                boolean hover = wildChoice < 0 && index == hoveredWheelIndex;
                BufferedImage wedge = WHEEL_IMAGES[index][hover ? WHEEL_HOVER_IMAGE : rise];
                g.setComposite(AlphaComposite.SrcOver.derive((float) alpha));
                var transform = new AffineTransform(base);
                transform.translate(0, -rise);
                g.drawImage(wedge, transform, null);
            }
            g.dispose();
        }

        private int x(double fraction) { return (int) (getWidth() * fraction); }
        private int y(double fraction) { return (int) (getHeight() * fraction); }
        private int discardCenterY() { return GamePanel.this.getHeight() / 2 - getY(); }
        private int discardX(int offset) { return getWidth() / 2 + (offset % 3 - 1) * gamePixels(5); }
        private int discardY(int offset) { return discardCenterY() + (offset % 3 - 1) * gamePixels(4); }
        private int discardAngle(int offset) { return (offset * 19 % 35) - 17; }
        private double pileScale() { return pileScale(getHeight()); }

        private double pileScale(int tableHeight) {
            return Math.max(1, Math.min(3 * CARD_ZOOM * effectiveScale(), tableHeight / 55.0));
        }

        private double discardScale() { return pileScale() * .85; }

        private int stockX() { return x(.285); }

        private double opponentScale() { return opponentScale(getHeight()); }

        private double opponentScale(int tableHeight) {
            return Math.max(1, Math.min(2 * CARD_ZOOM * effectiveScale(), tableHeight / 48.0));
        }

        private int stockY() { return y(.29); }

        private int stockDepth() { return (int) Math.round(6.5 * opponentScale()); }

        private AffineTransform stockTransform(double depth) {
            var transform = AffineTransform.getTranslateInstance(stockX(), stockY() + depth);
            transform.scale(1, .55);
            transform.rotate(Math.toRadians(-50));
            return transform;
        }

        private Shape stockBounds() {
            double scale = opponentScale();
            var footprint = new java.awt.geom.Rectangle2D.Double(-11 * scale, -17 * scale, 22 * scale, 34 * scale);
            var bounds = new java.awt.geom.Area(stockTransform(0).createTransformedShape(footprint));
            bounds.add(new java.awt.geom.Area(stockTransform(stockDepth()).createTransformedShape(footprint)));
            return bounds;
        }

        private void paintDirection(Graphics2D graphics) {
            double progress = animationProgress(directionStarted, DIRECTION_DURATION_MS);
            if (progress >= 1) return;
            double alpha = Math.min(1, Math.min(progress / .14, (1 - progress) / .30));
            var g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
            g.setComposite(AlphaComposite.SrcOver.derive((float) alpha));
            double scale = pileScale();
            double rx = Math.max(scale * 25, Math.min(x(.18), gamePixels(228)));
            double ry = Math.max(scale * 21, Math.min(rx * .53, y(.25)));
            int stroke = gamePixels(4), grid = Math.max(2, gamePixels(2));
            Color face = LoginSky.blend(Color.WHITE, theme(LoginPanel.Tone.STRIP), .22);
            Color shadow = new Color(0, 0, 0, 85);
            for (int arrow = 0; arrow < 2; arrow++) {
                double rotation = .65 * progress + .35 * progress * progress * (3 - 2 * progress);
                double start = -Math.PI * .8 + arrow * Math.PI + directionEffect * rotation * Math.PI * 2;
                double head = start + directionEffect * 2.0;
                var path = new Path2D.Double();
                for (int i = 0; i <= 24; i++) {
                    double angle = start + (head - start) * i / 24;
                    arrowPoint(path, angle, rx + stroke, ry + stroke, grid, i == 0);
                }
                arrowPoint(path, head, rx + stroke * 2.4, ry + stroke * 2.4, grid, false);
                arrowPoint(path, head + directionEffect * .22, rx, ry, grid, false);
                arrowPoint(path, head, rx - stroke * 2.4, ry - stroke * 2.4, grid, false);
                for (int i = 24; i >= 0; i--) {
                    double angle = start + (head - start) * i / 24;
                    arrowPoint(path, angle, rx - stroke, ry - stroke, grid, false);
                }
                path.closePath();
                g.setColor(shadow);
                g.fill(AffineTransform.getTranslateInstance(0, grid).createTransformedShape(path));
                g.setColor(face);
                g.fill(path);
            }
            g.dispose();
        }

        private void arrowPoint(Path2D path, double angle, double rx, double ry, int grid, boolean first) {
            int x = getWidth() / 2 + (int) Math.round(Math.cos(angle) * rx / grid) * grid;
            int y = discardCenterY() + (int) Math.round(Math.sin(angle) * ry / grid) * grid;
            if (first) path.moveTo(x, y);
            else path.lineTo(x, y);
        }

        @Override protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            var g = (Graphics2D) graphics.create();
            g.setFont(getFont());
            double scale = discardScale();
            double stockScale = opponentScale();
            var stack = (Graphics2D) g.create();
            for (int depth = stockDepth(); depth > 0; depth--) {
                g.setColor(depth % 3 == 0 ? new Color(196, 199, 206) : new Color(232, 233, 237));
                g.fill(stockTransform(depth).createTransformedShape(
                    new java.awt.geom.Rectangle2D.Double(-11 * stockScale, -17 * stockScale,
                        22 * stockScale, 34 * stockScale)));
            }
            stack.transform(stockTransform(0));
            sprites.paintOutlined(stack, "BACK", (int) (-11 * stockScale), (int) (-17 * stockScale), stockScale);
            stack.dispose();
            for (Discard played : discard) {
                if (playedCard != null && played.id().equals(playedCard.id())) continue;
                if (playQueue.stream().anyMatch(motion -> played.id().equals(motion.id()))) continue;
                int offset = played.offset();
                card(g, played.art(), discardX(offset), discardY(offset), scale,
                    discardAngle(offset) + played.heading(), 0, played.color());
            }
            if (wildLanded()) {
                int offset = wildPreview.offset();
                String color = wildSent ? String.valueOf(WILD_KEYS.charAt(wildChoice)) : null;
                card(g, wildPreview.art(), discardX(offset), discardY(offset), scale, discardAngle(offset), 0, color);
            }
            paintSeats(g);
            Flight flight = flights.peek();
            if (flight != null) {
                double progress = frame / 16.0;
                int startX = flight.fromStock() ? stockX() : x(.50);
                int offset = discard.isEmpty() ? 0 : discard.getLast().offset();
                int endX = flight.fromStock() ? x(.50) : discardX(offset);
                int startY = flight.fromStock() ? stockY() : y(.95);
                int endY = flight.fromStock() ? y(.95) : discardY(offset);
                card(g, flight.art(), (int) (startX + (endX - startX) * progress),
                    (int) (startY + (endY - startY) * progress), flight.fromStock() ? stockScale : scale, 0);
            }
            g.dispose();
        }

        private void paintSeats(Graphics2D g) {
            if (players.size() < 2 || !players.contains(player)) return;
            int south = players.indexOf(player);
            var counts = state == null ? null : state.getAsJsonObject("counts");
            String current = activeTurnPlayer();
            for (int offset = 1; offset < players.size(); offset++) {
                String name = players.get((south + offset) % players.size());
                boolean north = isNorthSeat(offset);
                boolean west = !north && offset == 1;
                int count = counts == null ? 7 : counts.has(name) ? counts.get(name).getAsInt() : 0;
                paintOpponentHand(g, name, opponentScale(), count, north, west);
                Point anchor = opponentBadgeAnchor(offset);
                badge(g, name, count, anchor.x, anchor.y, name.equals(current));
            }
        }

        private Point opponentBadgeAnchor(int offset) {
            boolean north = isNorthSeat(offset);
            int badgeWidth = gamePixels(PROFILE_SIZE + 42);
            int badgeX = north ? x(.50) + x(.095) + (int) Math.ceil(11 * opponentScale()) + gamePixels(8)
                : offset == 1 ? x(.055) : x(.945) - badgeWidth;
            int badgeY = north ? y(.15) : y(.50) - gamePixels(42);
            return new Point(Math.max(0, Math.min(badgeX, getWidth() - badgeWidth)), badgeY);
        }

        private int stackDepth(int count) {
            return gamePixels(Math.min(22, Math.max(0, count - OPPONENT_CARD_LIMIT) * 2));
        }

        private int landedCards(OpponentDraw draw) {
            int landed = 0;
            while (landed < draw.count() && animationProgress(draw.startsAt(landed), DRAW_DURATION_MS) >= 1)
                landed++;
            return landed;
        }

        private OpponentDraw activeOpponentDraw(String name, int count) {
            var draw = opponentDraws.get(name);
            return draw != null && draw.previousCount() + draw.count() == count ? draw : null;
        }

        private java.util.List<CardPlacement> slotsFromLeft(CardPlacement[] layout) {
            return java.util.Arrays.stream(layout).sorted(Comparator.comparingInt(CardPlacement::x)).toList();
        }

        private void paintOpponentDraws(Graphics2D g) {
            if (state == null || opponentDraws.isEmpty()) return;
            int south = players.indexOf(player);
            var counts = state.getAsJsonObject("counts");
            double scale = opponentScale();
            Point start = new Point(stockX(), stockY());
            for (int offset = 1; offset < players.size(); offset++) {
                String name = players.get((south + offset) % players.size());
                if (!counts.has(name)) continue;
                int count = counts.get(name).getAsInt();
                var draw = activeOpponentDraw(name, count);
                if (draw == null) continue;
                boolean north = isNorthSeat(offset);
                var layout = opponentHandLayout(count, scale, north, !north && offset == 1);
                var slots = slotsFromLeft(layout);
                for (int i = landedCards(draw); i < draw.count(); i++) {
                    long started = draw.startsAt(i);
                    if (started > System.nanoTime()) break;
                    int slotIndex = draw.previousCount() + i;
                    var slot = slotIndex < slots.size() ? slots.get(slotIndex) : layout[layout.length - 1];
                    int depth = stackDepth(slotIndex + 1);
                    var shift = AffineTransform.getRotateInstance(Math.toRadians(slot.angle()))
                        .transform(new Point(depth / 3, -depth), null);
                    Point end = new Point(slot.x() + (int) Math.round(shift.getX()),
                        slot.y() + (int) Math.round(shift.getY()));
                    paintDrawFlight(g, start, end, scale, slot.angle(), "BACK", started);
                }
            }
        }

        private void paintPenalties(Graphics2D g) {
            if (stackTotal > 0 && playedCard == null && !wildLanded()) {
                double progress = Math.max(0, animationProgress(stackStarted, 460));
                int shown = (int) Math.round(stackFrom + (stackTotal - stackFrom) * progress);
                int bounce = (int) Math.round(gamePixels(15) * Math.sin(Math.PI * progress));
                int cardHeight = (int) Math.round(34 * discardScale());
                int y = discardCenterY() - (int) Math.ceil(22 * discardScale())
                    - gamePixels(8) - penaltyTextHeight(cardHeight) / 2;
                paintPenaltyAmount(g, shown, getWidth() / 2, y - bounce, 1, cardHeight);
            }
            if (penaltyPlayer == null || penaltyPlayer.equals(player)) return;
            int seat = players.indexOf(penaltyPlayer);
            int south = players.indexOf(player);
            if (seat < 0 || south < 0) return;
            int offset = Math.floorMod(seat - south, players.size());
            boolean north = isNorthSeat(offset);
            boolean west = !north && offset == 1;
            var counts = state.getAsJsonObject("counts");
            if (!counts.has(penaltyPlayer)) return;
            var layout = opponentHandLayout(counts.get(penaltyPlayer).getAsInt(), opponentScale(), north, west);
            if (layout.length == 0) return;
            int cardHeight = (int) Math.round(34 * opponentScale());
            var center = layout[layout.length / 2];
            if (north) {
                paintPenaltyAmount(g, penaltyAmount, center.x(), center.y(), penaltyNumberOpacity(), cardHeight);
                return;
            }
            var line = slotsFromLeft(layout);
            var left = line.get(0);
            var right = line.get(line.size() - 1);
            int middleX = (left.x() + right.x()) / 2;
            int middleY = y(.50) + gamePixels(49);
            paintPenaltyAmount(g, penaltyAmount, middleX, middleY, penaltyNumberOpacity(), cardHeight);
        }

        private void paintOpponentHand(Graphics2D g, String name, double scale, int count,
                                       boolean north, boolean west) {
            CardPlacement[] layout = opponentHandLayout(count, scale, north, west);
            int depth = stackDepth(count);
            var draw = activeOpponentDraw(name, count);
            java.util.List<CardPlacement> visible = null;
            if (draw != null) {
                int visibleCount = draw.previousCount() + landedCards(draw);
                depth = stackDepth(visibleCount);
                if (visibleCount < layout.length) visible = slotsFromLeft(layout).subList(0, visibleCount);
            }
            if (playedCard != null && name.equals(playedCard.opponent()) && count == playedCard.previousCount() - 1) {
                int oldDepth = stackDepth(playedCard.previousCount());
                double progress = animationProgress(playStarted, PLAY_DURATION_MS);
                depth = (int) Math.round(oldDepth + (depth - oldDepth) * progress);
            }
            for (int i = 0; i < layout.length; i++) {
                int index = north || west ? layout.length - 1 - i : i;
                CardPlacement slot = layout[index];
                if (visible != null && !visible.contains(slot)) continue;
                card(g, "BACK", slot.x(), slot.y(), scale, slot.angle(), index == layout.length - 1 ? depth : 0);
                if (name.equals(penaltyPlayer)) {
                    var shade = (Graphics2D) g.create();
                    shade.translate(slot.x(), slot.y());
                    shade.rotate(Math.toRadians(slot.angle()));
                    dimPenaltyCard(shade, (int) (-11 * scale), (int) (-17 * scale),
                        (int) Math.round(22 * scale), (int) Math.round(34 * scale));
                    shade.dispose();
                }
            }
        }

        private CardPlacement[] opponentHandLayout(int count, double scale, boolean north, boolean west) {
            int visible = Math.min(count, OPPONENT_CARD_LIMIT);
            var layout = new CardPlacement[visible];
            if (visible == 0) return layout;
            int centerX = x(north ? .50 : west ? .18 : .82);
            int centerY = y(north ? .15 : .50) + (north ? 0 : gamePixels(58));
            double span = Math.min(22 * scale * (north ? .60 : .50) * (visible - 1), x(.175));
            double bend = north || visible == 1 ? 0 : Math.min(gamePixels(100), span * .47);
            double[] positions = handCurvePositions(visible, span, bend);
            if (!north && span > 0) {
                double previous = positions[0];
                for (int i = 1; i < visible; i++) {
                    double original = positions[i];
                    double widthFraction = visible >= 3 && i == visible - 1 ? 1.0 / 3 : .50;
                    positions[i] = positions[i - 1] + Math.min(original - previous, 22 * scale * widthFraction / span);
                    previous = original;
                }
            }
            double horizontalCenter = (positions[0] + positions[visible - 1]) / 2;
            int slope = west ? -1 : 1;
            for (int i = 0; i < visible; i++) {
                // Mirror the layering on the side seats so the cards nearest South sit on top.
                double inward = positions[visible - 1 - i];
                double spread = (inward - horizontalCenter) * span * (north ? 1 : -slope);
                double fromCenter = 2 * inward - 1;
                double angle = north ? 0 : slope * 6;
                double verticalOffset = north ? -gamePixels(5) * fromCenter * fromCenter
                    : bend * (.40 - inward * inward);
                if (!north && visible >= 3 && i < 2) verticalOffset -= gamePixels(3) * (2 - i);
                int x = centerX + (int) Math.round(spread);
                int y = centerY + (int) Math.round(verticalOffset);
                int index = north || west ? visible - 1 - i : i;
                layout[index] = new CardPlacement(x, y, angle);
            }
            return layout;
        }

        private double[] handCurvePositions(int count, double span, double bend) {
            double[] positions = new double[count];
            if (count == 1) {
                positions[0] = .5;
                return positions;
            }
            if (bend == 0) {
                for (int i = 0; i < count; i++) positions[i] = i / (double) (count - 1);
                return positions;
            }
            int samples = 32;
            double[] lengths = new double[samples + 1];
            for (int i = 1; i <= samples; i++) {
                double middle = (i - .5) / samples;
                lengths[i] = lengths[i - 1] + Math.hypot(span, 2 * bend * middle) / samples;
            }
            int segment = 1;
            for (int i = 1; i < count - 1; i++) {
                double target = lengths[samples] * i / (count - 1);
                while (lengths[segment] < target) segment++;
                double fraction = (target - lengths[segment - 1]) / (lengths[segment] - lengths[segment - 1]);
                positions[i] = (segment - 1 + fraction) / samples;
            }
            positions[count - 1] = 1;
            return positions;
        }

        private void card(Graphics2D g, String art, int x, int y, double scale, double angle) {
            card(g, art, x, y, scale, angle, 0);
        }

        private void card(Graphics2D g, String art, int x, int y, double scale, double angle, int depth) {
            card(g, art, x, y, scale, angle, depth, null);
        }

        private void card(Graphics2D g, String art, int x, int y, double scale, double angle, int depth, String color) {
            var card = (Graphics2D) g.create();
            card.translate(x, y);
            card.rotate(Math.toRadians(angle));
            card.setColor(new Color(0, 0, 0, 75));
            int left = (int) (-11 * scale), top = (int) (-17 * scale);
            int width = (int) Math.round(22 * scale), height = (int) Math.round(34 * scale);
            card.fillRect(left + 2, top + 3, width, height);
            for (int layer = depth; layer > 0; layer--) {
                card.setColor(layer % 3 == 0 ? new Color(137, 149, 172) : new Color(219, 226, 237));
                card.fillRect(left + layer / 3, top - layer, width, height);
            }
            if (color == null) sprites.paintOutlined(card, art, left, top, scale);
            else sprites.paintWild(card, art, color, left, top, scale);
            card.dispose();
        }
    }
}
