package client;

import com.google.gson.*;
import shared.Wire;
import java.awt.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.nio.file.Path;
import javax.swing.*;

public final class ClientMain {
    private final JFrame frame = new JFrame("UnoPixel");
    private final CardLayout layout = new CardLayout();
    private final JPanel screens = new JPanel(layout);
    private final JTextField hostField;
    private final JSpinner portField;
    private final JTextField username = new JTextField(16) {
        @Override protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            LoginPanel.paintHint(graphics, this, "Tên đăng nhập");
        }
    };
    private final JPasswordField password = new JPasswordField(16) {
        @Override protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            LoginPanel.paintHint(graphics, this, "Mật khẩu");
        }
    };
    private LobbyPanel lobby;
    private UiSize uiSize = UiSize.saved();
    private final GamePanel game;
    private final LoginPanel login;
    private final ShopPanel shop;
    private final WindowChrome chrome;

    private NetworkClient network;
    private final java.util.concurrent.Executor outbound = java.util.concurrent.Executors.newSingleThreadExecutor(task -> {
        Thread writer = new Thread(task, "uno-client-writer");
        writer.setDaemon(true);
        return writer;
    });
    private final java.util.Map<String, ProfilePhoto> avatars = new java.util.HashMap<>();
    private final java.util.Set<String> requestedAvatars = new java.util.HashSet<>();
    private CompletableFuture<String> reloadToken;
    private boolean resuming;
    private int connection;
    private String player;

    public static void main(String[] args) {
        String token = null;
        if (args.length > 3 && args[3].equals("--resume-stdin")) {
            try {
                token = new java.io.BufferedReader(new java.io.InputStreamReader(System.in, StandardCharsets.US_ASCII)).readLine();
            } catch (IOException ex) {
                System.err.println("Unable to receive reload session");
            }
        }
        String resumeToken = token;
        SwingUtilities.invokeLater(() -> {
            try {
                String host = args.length > 0 ? args[0] : "127.0.0.1";
                int port = args.length > 1 ? Integer.parseInt(args[1]) : 5050;
                Path assets = Path.of(args.length > 2 ? args[2] : "assets");
                var client = new ClientMain(host, port, assets, new Sprites(assets));
                if (resumeToken != null && !resumeToken.isBlank()) {
                    client.hostField.setText(host);
                    client.portField.setValue(port);
                    client.resuming = true;
                    client.connect(host, port, "RESUME_RELOAD", "token", resumeToken);
                } else {
                    // Fill the LAN server's address and port automatically, unless the user already typed their own.
                    String initialHost = client.hostField.getText();
                    new Thread(() -> shared.Discovery.find(2000).ifPresent(found -> SwingUtilities.invokeLater(() -> {
                        if (!client.hostField.getText().equals(initialHost)) return;
                        client.hostField.setText(found.getAddress().getHostAddress());
                        client.portField.setValue(found.getPort());
                    })), "uno-discover").start();
                }
            } catch (IOException | RuntimeException ex) {
                JOptionPane.showMessageDialog(null, ex.getMessage(), "Unable to open UnoPixel", JOptionPane.ERROR_MESSAGE);
            }
        });
    }

    private ClientMain(String host, int port, Path assets, Sprites sprites) {
        hostField = new JTextField(host, 16);
        portField = new JSpinner(new SpinnerNumberModel(port, 1, 65535, 1));
        login = new LoginPanel(assets, sprites, hostField, portField, username, password, this::authenticate);
        game = new GamePanel(assets, sprites, login, this::avatar, this::send);
        shop = new ShopPanel(login, this::send, () -> showScreen("lobby"));
        screens.add(login, "login");
        screens.add(game, "game");
        screens.add(shop, "shop");
        var content = new JPanel(new BorderLayout());
        content.add(screens, BorderLayout.CENTER);
        frame.setUndecorated(true);
        chrome = new WindowChrome(frame, content, login, new LoginMusic(assets), this::changeUiSize,
            failure -> reloadClient(assets, failure), () -> send("LEAVE_ROOM"), () -> {
                showScreen("shop");
                shop.open();
            });
        frame.setContentPane(chrome);
        login.addPropertyChangeListener("background", event -> {
            shop.refreshTheme();
            if (game.isShowing()) game.refreshArenaTheme();
            else refreshLobbyTheme();
        });
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setSize(1024, 600);
        changeUiSize(UiSize.automatic() ? UiSize.forViewport(frame.getWidth(), frame.getHeight()) : uiSize);
        frame.addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override public void componentResized(java.awt.event.ComponentEvent event) {
                if (!UiSize.automatic()) return;
                UiSize fitted = UiSize.forViewport(frame.getWidth(), frame.getHeight());
                if (fitted != uiSize) changeUiSize(fitted);
            }
        });
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
        showScreen("login");
        chrome.enterFullscreen();
    }

    private void showScreen(String name) {
        if (!name.equals("game")) game.dismissResults();
        layout.show(screens, name);
        chrome.setGameActive(name.equals("game"));
        chrome.showProfile(name.equals("lobby"));
        login.monitorServer(!name.equals("game"), name.equals("lobby"));
    }

    private void refreshLobbyTheme() {
        if (lobby == null || (!lobby.isShowing() && !shop.isShowing())) return;
        boolean visible = lobby.isShowing();
        LobbyPanel previous = lobby;
        lobby = previous.withTheme(login);
        screens.remove(previous);
        screens.add(lobby, "lobby");
        if (visible) showScreen("lobby");
    }

    private void changeUiSize(UiSize size) {
        uiSize = size;
        login.setUiSize(size);
        game.setUiSize(size);
        shop.setUiSize(size);
        chrome.resizeProfile(size);
        if (lobby != null) lobby.setUiSize(size);
        Dimension form = login.getPreferredSize();
        Dimension minimum = new Dimension(Math.max(750, form.width), Math.max(490, form.height));
        frame.setMinimumSize(minimum);
        if (frame.getWidth() < minimum.width || frame.getHeight() < minimum.height) {
            frame.setSize(Math.max(minimum.width, frame.getWidth()), Math.max(minimum.height, frame.getHeight()));
        }
    }

    private void reloadClient(Path assets, java.util.function.Consumer<String> onFailure) {
        String address = hostField.getText().strip();
        String port = portField.getValue().toString();
        NetworkClient previous = lobby != null && lobby.isVisible() ? network : null;
        new SwingWorker<Void, Void>() {
            @Override protected Void doInBackground() throws IOException, InterruptedException {
                Path script = Path.of("run.ps1").toAbsolutePath();
                if (!java.nio.file.Files.isRegularFile(script))
                    throw new IOException("Hãy mở client từ thư mục dự án.");
                var build = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive",
                    "-WindowStyle", "Hidden", "-ExecutionPolicy", "Bypass", "-File", script.toString(), "build")
                    .redirectErrorStream(true).start();
                String output;
                try (var stream = build.getInputStream()) {
                    output = new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                }
                if (build.waitFor() != 0) {
                    System.err.println(output);
                    throw new IOException("Build lỗi. Xem terminal để biết chi tiết.");
                }
                String launcher = Path.of(System.getProperty("java.home"), "bin", "javaw.exe").toString();
                String classpath = String.join(java.io.File.pathSeparator, "target/classes", "target/dependency/*");
                String token = previous == null ? null : requestReload(previous);
                var command = new java.util.ArrayList<>(java.util.List.of(launcher, "-cp", classpath,
                    ClientMain.class.getName(), address, port, assets.toAbsolutePath().toString()));
                if (token != null) command.add("--resume-stdin");
                Process replacement = new ProcessBuilder(command).start();
                if (token != null) {
                    try (var input = replacement.getOutputStream()) {
                        input.write((token + "\n").getBytes(StandardCharsets.US_ASCII));
                    } catch (IOException ex) {
                        replacement.destroy();
                        throw ex;
                    }
                }
                return null;
            }

            @Override protected void done() {
                try {
                    get();
                    frame.dispatchEvent(new java.awt.event.WindowEvent(frame, java.awt.event.WindowEvent.WINDOW_CLOSING));
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    onFailure.accept("Đã dừng làm mới client.");
                } catch (java.util.concurrent.ExecutionException ex) {
                    onFailure.accept(ex.getCause().getMessage());
                }
            }
        }.execute();
    }

    private String requestReload(NetworkClient previous) throws IOException, InterruptedException {
        var response = new CompletableFuture<String>();
        SwingUtilities.invokeLater(() -> {
            if (network != previous || !lobby.isVisible()) {
                response.completeExceptionally(new IOException("Phiên đã thay đổi. Hãy thử lại."));
                return;
            }
            reloadToken = response;
            try {
                previous.send("REQUEST_RELOAD");
            } catch (IOException ex) {
                response.completeExceptionally(ex);
            }
        });
        try {
            return response.get(5, TimeUnit.SECONDS);
        } catch (TimeoutException ex) {
            throw new IOException("Máy chủ chưa hỗ trợ giữ đăng nhập. Hãy cập nhật và khởi động lại server.");
        } catch (ExecutionException ex) {
            throw new IOException(ex.getCause().getMessage(), ex.getCause());
        } finally {
            SwingUtilities.invokeLater(() -> {
                if (reloadToken == response) reloadToken = null;
            });
        }
    }

    private void authenticate(String type) {
        if (login.photoLoading()) {
            login.setFeedback("Đang đọc ảnh hồ sơ…");
            return;
        }
        try {
            portField.commitEdit();
        } catch (java.text.ParseException ex) {
            login.setFeedback("Cổng phải là số từ 1 đến 65535.");
            return;
        }
        if (hostField.getText().isBlank() || username.getText().isBlank() || password.getDocument().getLength() == 0) {
            login.setFeedback("Nhập máy chủ, tài khoản và mật khẩu.");
            return;
        }
        String host = hostField.getText().strip();
        int port = (Integer) portField.getValue();
        String name = username.getText().strip();
        if (type.equals("REGISTER") && !shared.AccountName.validForRegistration(name)) {
            login.setFeedback("Tên tài khoản tối đa 20 ký tự, chỉ dùng chữ, số và dấu gạch dưới.");
            return;
        }
        String secret = new String(password.getPassword());
        password.setText("");
        resuming = false;
        connect(host, port, type, "username", name, "password", secret);
    }

    private void connect(String host, int port, String type, Object... fields) {
        int attempt = ++connection;
        if (network != null) network.close();
        network = null;
        login.setFeedback(resuming ? "Đang khôi phục đăng nhập…" : "Đang kết nối...");
        Thread connector = new Thread(() -> {
            try {
                var next = new NetworkClient(host, port,
                    msg -> SwingUtilities.invokeLater(() -> {
                        if (attempt == connection) receive(msg);
                    }),
                    () -> SwingUtilities.invokeLater(() -> {
                        if (attempt == connection) disconnected();
                    }));
                SwingUtilities.invokeLater(() -> {
                    if (attempt != connection) {
                        next.close();
                        return;
                    }
                    network = next;
                    send(type, fields);
                });
            } catch (IOException ex) {
                SwingUtilities.invokeLater(() -> {
                    if (attempt == connection) login.setFeedback("Không kết nối được tới máy chủ.");
                });
            }
        }, "uno-connect");
        connector.setDaemon(true);
        connector.start();
    }

    private void disconnected() {
        ++connection;
        network = null;
        avatars.clear();
        requestedAvatars.clear();
        if (reloadToken != null) reloadToken.completeExceptionally(new IOException("Đã mất kết nối với máy chủ."));
        if (!login.isVisible()) login.nextSky();
        showScreen("login");
        login.setFeedback("Đã mất kết nối với máy chủ.");
    }

    private void send(String type, Object... fields) {
        NetworkClient target = network;
        if (target == null) return;
        outbound.execute(() -> {
            try {
                target.send(type, fields);
            } catch (IOException ex) {
                target.close();
                SwingUtilities.invokeLater(() -> {
                    if (network == target) disconnected();
                });
            }
        });
    }

    private ProfilePhoto avatar(String id) {
        if (id.isEmpty()) return null;
        if (requestedAvatars.add(id)) {
            SwingUtilities.invokeLater(() -> {
                if (requestedAvatars.contains(id)) send("GET_AVATAR", "avatarId", id);
            });
        }
        return avatars.get(id);
    }

    private void receiveAvatar(JsonObject message) {
        String id = Wire.string(message, "avatarId");
        String data = Wire.string(message, "data");
        if (!requestedAvatars.contains(id) || data.length() > 16 * 1024 * 1024) return;
        int generation = connection;
        new SwingWorker<ProfilePhoto, Void>() {
            @Override protected ProfilePhoto doInBackground() throws IOException {
                return ProfilePhoto.readAvatar(java.util.Base64.getDecoder().decode(data));
            }
            @Override protected void done() {
                if (generation != connection) return;
                try {
                    avatars.put(id, get());
                    game.repaint();
                    game.refreshResultAvatars();
                    if (lobby != null) lobby.avatarUpdated();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException ignored) {
                    // An unreadable picture leaves the default avatar visible.
                }
            }
        }.execute();
    }

    private static void publishAvatar(NetworkClient target, ProfilePhoto photo) {
        new SwingWorker<Void, Void>() {
            @Override protected Void doInBackground() throws IOException {
                String data = java.util.Base64.getEncoder().encodeToString(photo.lobbyAvatar());
                target.send("AVATAR_BEGIN");
                for (int offset = 0; offset < data.length(); offset += 6000)
                    target.send("AVATAR_PART", "data", data.substring(offset, Math.min(offset + 6000, data.length())));
                target.send("AVATAR_COMMIT");
                return null;
            }
        }.execute();
    }

    private void receive(JsonObject message) {
        switch (Wire.string(message, "type")) {
            case "AUTH_OK" -> {
                player = Wire.string(message, "username");
                if (resuming) {
                    username.setText(player);
                    resuming = false;
                }
                login.savePreferences();
                if (lobby != null) screens.remove(lobby);
                lobby = new LobbyPanel(login, this::send, this::avatar);
                screens.add(lobby, "lobby");
                lobby.setUiSize(uiSize);
                ProfilePhoto photo = login.profilePhoto(player);
                chrome.setProfile(player, photo, message.get("coins").getAsInt(),
                    message.has("firstPlaces") ? message.get("firstPlaces").getAsLong() : 0, uiSize);
                game.localPhoto(photo);
                lobby.account(player, photo);
                showScreen("lobby");
                if (photo != null) publishAvatar(network, photo);
           }
            case "RELOAD_TOKEN" -> {
                if (reloadToken != null) reloadToken.complete(Wire.string(message, "token"));
            }
            case "RELOAD_DENIED" -> {
                if (reloadToken != null) reloadToken.completeExceptionally(new IOException(Wire.string(message, "message")));
            }
            case "AUTH_FAIL" -> {
                login.setFeedback(resuming ? "Không khôi phục được phiên. Hãy đăng nhập lại."
                    : "Thông tin đăng nhập sai hoặc tài khoản không khả dụng.");
                resuming = false;
            }
            case "ERROR" -> {
                String detail = Wire.string(message, "message");
                if (login.isVisible()) login.setFeedback(detail);
                else if (shop.isVisible()) shop.feedback(detail);
                else if (lobby != null && lobby.isVisible()) lobby.feedback(detail);
                else {
                    game.rejectAction(detail);
                }
            }
            case "PROFILE_AVATAR" -> receiveAvatar(message);
            case "ROOM_CODE" -> lobby.createRoom(Wire.string(message, "roomId"));
            case "ROOM_PASSWORD_REQUIRED" -> lobby.askForPassword(Wire.string(message, "roomId"),
                message.get("incorrect").getAsBoolean(),
                message.has("switchFromRoom") ? Wire.string(message, "switchFromRoom") : "");
            case "ROOM_CHAT_HISTORY" -> {
                if (lobby != null) lobby.chatHistory(message);
            }
            case "ROOM_CHAT" -> {
                if (lobby != null) lobby.chatMessage(message);
            }
            case "ROOM_LIST" -> lobby.roomList(message.getAsJsonArray("rooms"));
            case "SHOP_STATE" -> {
                shop.update(message);
                chrome.updateBalance(message.get("balance").getAsInt());
            }
            case "ROOM_UPDATE" -> {
                if (message.get("inRoom").getAsBoolean()) {
                    game.room(message);
                    lobby.roomUpdate(message);
                    if (!message.get("started").getAsBoolean() && !shop.isVisible()) showScreen("lobby");
                } else {
                    lobby.showBrowser();
                    showScreen("lobby");
                }
            }
            case "GAME_START" -> {
                game.begin(player, message);
                showScreen("game");
            }
            case "HAND_UPDATE" -> game.hand(message.getAsJsonArray("hand"));
            case "STATE_UPDATE" -> game.state(message);
            case "WILD_READY" -> game.previewWild(Wire.string(message, "cardId"));
            case "EVENT" -> {
                game.event(message);
            }
            case "GAME_OVER" -> {
                chrome.updateBalance(message.get("balance").getAsInt());
                if (message.has("firstPlaces")) chrome.updateFirstPlaces(message.get("firstPlaces").getAsLong());
                game.finish(message);
            }
            case "REMATCH_VOTES" -> game.resultVotes(message);
            default -> { }
        }
    }

}
