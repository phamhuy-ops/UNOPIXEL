package server;

import com.google.gson.JsonObject;
import shared.Card;
import shared.Wire;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

public final class ServerMain {
    private final Map<String, Room> rooms = new LinkedHashMap<>();
    private final Map<String, Peer> online = new HashMap<>();
    private final UserRepository users;
    private final java.security.SecureRandom random = new java.security.SecureRandom();
    private final Map<String, ReloadSession> reloadSessions = new HashMap<>();

    private record ReloadSession(Peer previous, String username, long expires) {}

    private ServerMain(UserRepository users) { this.users = users; }

    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 5050;
        String path = args.length > 1 ? args[1] : "uno.db";
        try (var db = new UserRepository(path); var socket = new ServerSocket(port)) {
            var server = new ServerMain(db);
            System.out.println("UnoPixel listening on TCP " + socket.getLocalPort());
            shared.Discovery.serve(socket.getLocalPort());
            while (true) {
                Socket client = socket.accept();
                new Thread(() -> server.serve(client), "uno-reader").start();
            }
        }
    }

    private void serve(Socket socket) {
        var peer = new Peer(socket);
        try (socket; var input = new BufferedReader(new InputStreamReader(
                socket.getInputStream(), StandardCharsets.UTF_8))) {
            peer.startWriter();
            String line;
            while ((line = readLine(input)) != null) dispatch(peer, line);
        } catch (IOException ignored) {
            // A failed connection is removed below.
        } finally {
            peer.stopWriter();
            disconnect(peer);
        }
    }

    private static String readLine(Reader input) throws IOException {
        var line = new StringBuilder();
        int character;
        while ((character = input.read()) != -1 && character != '\n') {
            if (line.length() == 8192) throw new IOException("Message too long");
            if (character != '\r') line.append((char) character);
        }
        return character == -1 && line.isEmpty() ? null : line.toString();
    }

    private synchronized void dispatch(Peer peer, String line) {
        try {
            handle(peer, Wire.parse(line));
        } catch (IllegalArgumentException ex) {
            peer.send("ERROR", "message", ex.getMessage());
        } catch (RuntimeException ex) {
            peer.send("ERROR", "message", "Invalid message");
        } catch (Exception ex) {
            System.err.println(ex);
            peer.send("ERROR", "message", "Server request failed");
        }
    }

    private void handle(Peer peer, JsonObject request) throws Exception {
        String type = Wire.string(request, "type");
        if (type.equals("REGISTER") || type.equals("LOGIN")) {
            authenticate(peer, request, type.equals("REGISTER"));
            return;
        }
        if (type.equals("RESUME_RELOAD")) {
            resumeReload(peer, Wire.string(request, "token"));
            return;
        }
        require(peer.user != null, "Log in first");
        String name = peer.user.name();
        Room room = peer.room;
        switch (type) {
            case "REQUEST_RELOAD" -> issueReload(peer);
            case "AVATAR_BEGIN" -> peer.avatarUpload = new StringBuilder();
            case "AVATAR_PART" -> appendAvatar(peer, Wire.string(request, "data"));
            case "AVATAR_COMMIT" -> commitAvatar(peer);
            case "GET_AVATAR" -> sendAvatar(peer, Wire.string(request, "avatarId"));
            case "LIST_ROOMS" -> sendRooms(peer);
            case "SHOP_OPEN" -> sendShop(peer, "");
            case "SHOP_BUY" -> {
                String id = Wire.string(request, "itemId");
                var item = shared.ShopCatalog.ITEMS.stream().filter(entry -> entry.id().equals(id)).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Vật phẩm không tồn tại."));
                var purchase = users.purchase(peer.user.id(), item);
                peer.user = new UserRepository.User(peer.user.id(), name, purchase.balance());
                sendShop(peer, switch (purchase.status()) {
                    case "purchased" -> "Đã mua " + item.name() + ".";
                    case "owned" -> "Bạn đã sở hữu vật phẩm này.";
                    default -> "Bạn chưa đủ xu.";
                });
            }
            case "REQUEST_ROOM_CODE" -> {
                require(room == null, "Leave your current room first");
                if (peer.roomCode == null) peer.roomCode = newRoomCode();
                peer.send("ROOM_CODE", "roomId", peer.roomCode);
            }
            case "RELEASE_ROOM_CODE" -> peer.roomCode = null;
            case "CREATE_ROOM" -> {
                require(room == null, "Leave your current room first");
                int max = request.get("maxPlayers").getAsBigDecimal().intValueExact();
                require(max >= 2 && max <= Wire.ROOM_MAX_PLAYERS,
                    "Phòng chỉ hỗ trợ từ 2 đến " + Wire.ROOM_MAX_PLAYERS + " người.");
                String roomName = request.has("name") ? Wire.string(request, "name") : "Phòng của " + name;
                require(!roomName.isBlank() && roomName.codePointCount(0, roomName.length()) <= 32
                    && roomName.chars().noneMatch(Character::isISOControl), "Tên phòng phải có từ 1 đến 32 ký tự.");
                boolean privateRoom = request.has("private") && request.get("private").getAsBoolean();
                String password = request.has("password") ? Wire.string(request, "password") : "";
                require(password.length() <= 64, "Mật khẩu phòng tối đa 64 ký tự.");
                if (request.has("roomId")) {
                    require(Wire.string(request, "roomId").equals(peer.roomCode), "Mã phòng đã hết hiệu lực. Hãy mở lại hộp tạo phòng.");
                }
                String id = peer.roomCode == null ? newRoomCode() : peer.roomCode;
                Room created = new Room(id, roomName, max, privateRoom, roomPassword(password));
                peer.roomCode = null;
                rooms.put(created.id, created);
                join(peer, created);
            }
            case "JOIN_ROOM" -> {
                String switchFrom = request.has("switchFromRoom") ? Wire.string(request, "switchFromRoom") : "";
                require(room == null ? switchFrom.isEmpty()
                    : room.id.equals(switchFrom) && room.game == null && room.startRequestedBy == null,
                    "Không thể chuyển phòng lúc này.");
                String code = Wire.string(request, "roomId").strip().toUpperCase(Locale.ROOT);
                Room target = rooms.get(code);
                require(target != null && target != room && target.game == null && target.startRequestedBy == null
                    && target.members.size() < target.max,
                    "Phòng mới không còn chỗ hoặc đã bắt đầu ván.");
                String password = request.has("password") ? Wire.string(request, "password") : "";
                if (target.password != null && !target.password.matches(password)) {
                    peer.send("ROOM_PASSWORD_REQUIRED", "roomId", code, "incorrect", request.has("password"),
                        "switchFromRoom", switchFrom);
                    return;
                }
                if (room != null) leave(peer, false);
                join(peer, target);
            }
            case "ROOM_CHAT_SEND" -> chat(peer, Wire.string(request, "message"));
            case "LEAVE_ROOM" -> leave(peer, true);
            case "ROUND_WAITING" -> {
                require(room != null && room.game != null && room.game.over() && !room.turnPaused, "Ván vẫn đang diễn ra.");
                returnToWaiting(room);
            }
            case "VOTE_REMATCH" -> {
                require(room != null && room.game != null && room.game.over() && !room.turnPaused, "Ván vẫn đang diễn ra.");
                require(room.members.size() >= 2, "Cần ít nhất hai người để chơi ván mới.");
                if (room.rematchVotes.add(name)) resolveRematchVotes(room);
            }
            case "START_GAME" -> {
                require(room != null && room.host() == peer && room.game == null
                    && room.members.size() >= 2 && room.startRequestedBy == null,
                    "Chủ phòng cần ít nhất hai người để bắt đầu ván.");
                room.startRequestedBy = peer.user.name();
                postChat(room, "Hệ thống", name + " (Chủ phòng) đã bắt đầu trò chơi", true);
                roomUpdate(room);
                refreshLobby();
                CompletableFuture.delayedExecutor(3, TimeUnit.SECONDS).execute(() -> startGame(room));
            }
            case "PREVIEW_WILD", "PLAY_CARD", "DRAW_CARD", "PASS_DRAW", "CALL_UNO", "CATCH_UNO" -> {
                require(room != null && room.game != null && !room.game.over(), "No running game");
                GameEngine game = room.game;
                if (!type.equals("CALL_UNO") && !type.equals("CATCH_UNO"))
                    require(!room.turnPaused && room.penaltyRecipient == null, "Vui lòng chờ hiệu ứng kết thúc.");
                switch (type) {
                    case "PREVIEW_WILD" -> {
                        String cardId = Wire.string(request, "cardId");
                        game.validateWild(name, cardId);
                        peer.send("WILD_READY", "cardId", cardId);
                        return;
                    }
                    case "PLAY_CARD" -> {
                        String cardId = Wire.string(request, "cardId");
                        List<Card> hand = game.hand(name);
                        int index = 0;
                        while (index < hand.size() && !hand.get(index).id().equals(cardId)) index++;
                        int cardIndex = index;
                        Card.Color chosen = request.has("chosenColor")
                            ? Card.Color.valueOf(Wire.string(request, "chosenColor")) : null;
                        int previousDirection = game.direction();
                        game.play(name, cardId, chosen);
                        if (previousDirection != game.direction()) {
                            room.turnPaused = true;
                            // Allow the card to land (375 ms), then play the 2-second direction effect.
                            CompletableFuture.delayedExecutor(2400, TimeUnit.MILLISECONDS)
                                .execute(() -> resumeTurn(room, game));
                        }
                        room.members.forEach(member -> member.send("EVENT", "action", type, "player", name,
                            "count", 1, "art", game.top().art(), "cardId", cardId, "cardIndex", cardIndex,
                            "handCount", hand.size(), "message", name + " played " + game.top().art()));
                        schedulePenalty(room);
                    }
                    case "DRAW_CARD" -> {
                        if (game.penalty() > 0) {
                            require(name.equals(game.current()), "Chưa tới lượt của bạn.");
                            announcePenalty(room, game, name);
                            return;
                        }
                        int count = game.draw(name);
                        event(room, type, name, count, name + " drew " + count);
                    }
                    case "PASS_DRAW" -> {
                        game.passDraw(name);
                        event(room, type, name, 0, name + " đã bỏ lượt");
                    }
                    case "CALL_UNO" -> {
                        game.callUno(name);
                        event(room, type, name, 0, name + " called UNO");
                    }
                    case "CATCH_UNO" -> {
                        String target = Wire.string(request, "targetPlayerId");
                        int count = game.catchUno(name, target);
                        event(room, type, target, count, target + " drew " + count + " for missing UNO");
                    }
                    default -> throw new AssertionError();
                }
                broadcastState(room);
                if (game.over() && !room.turnPaused) finish(room);
            }
            default -> throw new IllegalArgumentException("Unknown message type");
        }
    }

    private void sendShop(Peer peer, String notice) throws SQLException {
        peer.send("SHOP_STATE", "balance", peer.user.coins(), "items", shared.ShopCatalog.ITEMS,
            "owned", users.ownedItems(peer.user.id()), "message", notice);
    }

    private void authenticate(Peer peer, JsonObject request, boolean register) throws Exception {
        require(peer.user == null, "Already logged in");
        String name = Wire.string(request, "username").strip();
        if (register && !shared.AccountName.validForRegistration(name)) {
            peer.send("AUTH_FAIL", "message", "Tên tài khoản tối đa 20 ký tự, chỉ dùng chữ, số và dấu gạch dưới.");
            return;
        }
        String password = Wire.string(request, "password");
        if (name.isEmpty() || name.codePointCount(0, name.length()) > 24 || name.chars().anyMatch(Character::isISOControl)
                || password.isEmpty() || password.length() > 128 || online.containsKey(name)
                || (register && !users.register(name, password))) {
            peer.send("AUTH_FAIL", "message", "Invalid credentials or account unavailable");
            return;
        }
        var user = users.login(name, password);
        if (user == null) {
            peer.send("AUTH_FAIL", "message", "Invalid credentials or account unavailable");
            return;
        }
        reloadSessions.values().removeIf(session -> session.username().equals(name));
        signIn(peer, user, users.firstPlaceGames(user.id()));
    }

    private void signIn(Peer peer, UserRepository.User user, long firstPlaces) {
        peer.user = user;
        peer.firstPlaces = firstPlaces;
        String name = user.name();
        online.put(name, peer);
        peer.send("AUTH_OK", "username", name, "coins", user.coins(), "firstPlaces", firstPlaces);
        sendRooms(peer);
    }

    private void issueReload(Peer peer) {
        if (peer.room != null && peer.room.game != null && !peer.room.game.over()) {
            peer.send("RELOAD_DENIED", "message", "Ván đã bắt đầu. Hãy làm mới sau khi ván kết thúc.");
            return;
        }
        long now = System.nanoTime();
        reloadSessions.values().removeIf(session -> session.expires() - now <= 0
            || session.username().equals(peer.user.name()));
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        reloadSessions.put(token, new ReloadSession(peer, peer.user.name(), now + java.util.concurrent.TimeUnit.SECONDS.toNanos(30)));
        peer.send("RELOAD_TOKEN", "token", token);
    }

    private void resumeReload(Peer peer, String token) {
        require(peer.user == null, "Already logged in");
        ReloadSession session = reloadSessions.remove(token);
        if (session == null || session.expires() - System.nanoTime() <= 0) {
            peer.send("AUTH_FAIL", "message", "Reload session expired");
            return;
        }
        Peer previous = session.previous();
        UserRepository.User user = previous.user;
        Peer current = online.get(user.name());
        if (current != null && current != previous) {
            peer.send("AUTH_FAIL", "message", "Reload session replaced");
            return;
        }
        disconnect(previous);
        previous.user = null;
        previous.close();
        peer.avatarId = previous.avatarId;
        peer.avatarMessage = previous.avatarMessage;
        signIn(peer, user, previous.firstPlaces);
    }

    private void join(Peer peer, Room room) {
        peer.room = room;
        room.members.add(peer);
        roomUpdate(room);
        peer.send("ROOM_CHAT_HISTORY", "roomId", room.id, "messages", List.copyOf(room.chat));
        refreshLobby();
    }

    private void chat(Peer peer, String message) {
        Room room = peer.room;
        require(room != null && room.game == null, "Chat chỉ dùng trong phòng chờ.");
        String body = message.strip();
        require(!body.isEmpty() && body.codePointCount(0, body.length()) <= Wire.ROOM_CHAT_MAX_LENGTH
            && body.chars().noneMatch(Character::isISOControl),
            "Tin nhắn phải có từ 1 đến " + Wire.ROOM_CHAT_MAX_LENGTH + " ký tự.");
        postChat(room, peer.user.name(), body, false);
    }

    private void postChat(Room room, String player, String body, boolean system) {
        var entry = system ? Map.of("player", player, "message", body, "system", "true")
            : Map.of("player", player, "message", body);
        room.chat.addLast(entry);
        if (room.chat.size() > 50) room.chat.removeFirst();
        for (Peer member : room.members) {
            member.send("ROOM_CHAT", "roomId", room.id, "player", player, "message", body, "system", system);
        }
    }

    private synchronized void startGame(Room room) {
        if (rooms.get(room.id) != room || room.startRequestedBy == null) return;
        String requester = room.startRequestedBy;
        room.startRequestedBy = null;
        if (room.members.size() < 2 || !room.host().user.name().equals(requester)) {
            postChat(room, "Hệ thống", "Đã hủy bắt đầu ván vì danh sách người chơi thay đổi.", true);
            roomUpdate(room);
            refreshLobby();
            return;
        }
        dealGame(room, false);
    }

    private void dealGame(Room room, boolean randomFirst) {
        room.turnPaused = false;
        room.penaltyRecipient = null;
        room.rematchVotes.clear();
        room.ids.clear();
        room.roundAvatars.clear();
        var names = room.members.stream().map(member -> member.user.name()).toList();
        room.game = new GameEngine(names);
        if (randomFirst) room.game.startWith(names.get(new java.util.Random().nextInt(names.size()))); // rematches open with a random player
        room.members.forEach(member -> {
            room.ids.put(member.user.name(), member.user.id());
            room.roundAvatars.put(member.user.name(), member.avatarId);
        });
        for (Peer member : room.members)
            member.send("GAME_START", "hand", room.game.hand(member.user.name()),
                "top", room.game.top(), "players", room.game.counts().keySet());
        broadcastState(room);
        refreshLobby();
    }

    private void leave(Peer peer, boolean notify) {
        Room room = peer.room;
        if (room == null) return;
        boolean wasOver = room.game != null && room.game.over();
        peer.room = null;
        room.members.remove(peer);
        room.rematchVotes.remove(peer.user.name());
        if (room.game != null && !room.game.over()) {
            String name = peer.user.name();
            String previous = room.game.current();
            room.game.leave(name);
            event(room, "LEAVE_ROOM", name, 0, name + " left the room");
            if (!Objects.equals(previous, room.game.current())) {
                room.penaltyRecipient = null;
                schedulePenalty(room);
            }
            broadcastState(room);
            if (room.game.over() && !room.turnPaused) finish(room);
        }
        if (room.members.isEmpty()) rooms.remove(room.id);
        else if (wasOver) {
            roomUpdate(room);
            resolveRematchVotes(room);
        } else roomUpdate(room);
        if (notify) peer.send("ROOM_UPDATE", "inRoom", false);
        refreshLobby();
    }

    private synchronized void disconnect(Peer peer) {
        if (peer.user == null) return;
        online.remove(peer.user.name(), peer);
        leave(peer, false);
    }

    private void roomUpdate(Room room) {
        for (Peer peer : room.members)
            peer.send("ROOM_UPDATE", "inRoom", true, "roomId", room.id, "maxPlayers", room.max,
                "host", room.host().user.name(), "name", room.name, "private", room.privateRoom,
                "started", room.game != null,
                "startPending", room.startRequestedBy != null,
                "players", room.members.stream().map(member -> member.user.name()).toList(),
                "avatars", room.members.stream().filter(member -> !member.avatarId.isEmpty())
                    .collect(java.util.stream.Collectors.toMap(member -> member.user.name(), member -> member.avatarId)));
    }

    private void sendRooms(Peer peer) {
        peer.send("ROOM_LIST", "rooms", rooms.values().stream()
            .filter(room -> room.game == null && room.startRequestedBy == null)
            .map(room -> Map.of("roomId", room.privateRoom && peer.room != room ? "" : room.id, "name", room.name,
                "host", room.host().user.name(), "avatarId", room.host().avatarId,
                "players", room.members.size(), "maxPlayers", room.max,
                "private", room.privateRoom, "passwordRequired", room.password != null)).toList());
    }

    private void refreshLobby() {
        online.values().stream().filter(peer -> peer.room == null || peer.room.game == null).forEach(this::sendRooms);
    }

    private static void broadcastState(Room room) {
        GameEngine game = room.game;
        for (Peer peer : room.members) {
            peer.send("HAND_UPDATE", "hand", game.hand(peer.user.name()));
            peer.send("STATE_UPDATE", "counts", game.counts(), "current", game.current(),
                "direction", game.direction(), "pendingDraw", game.penalty(), "top", game.top(),
                "stock", game.stockCount(), "color", game.color(), "unoOpen", game.unoOpen(),
                "canPassDraw", game.canPassDraw(peer.user.name()),
                "turnPaused", room.turnPaused || room.penaltyRecipient != null);
        }
    }

    private static void event(Room room, String action, String player, int count, String message) {
        room.members.forEach(peer -> peer.send("EVENT", "action", action, "player", player,
            "count", count, "message", message));
    }

    private void schedulePenalty(Room room) {
        long ticket = ++room.penaltyTicket;
        GameEngine game = room.game;
        if (game.over() || game.penalty() == 0) return;
        String recipient = game.current();
        int delay = game.canStackPenalty() ? 5000 : 550;
        CompletableFuture.delayedExecutor(delay, TimeUnit.MILLISECONDS)
            .execute(() -> autoPenalty(room, game, recipient, ticket));
    }

    private synchronized void autoPenalty(Room room, GameEngine game, String recipient, long ticket) {
        if (rooms.get(room.id) != room || room.game != game || room.penaltyTicket != ticket
            || game.over() || !recipient.equals(game.current()) || game.penalty() == 0) return;
        announcePenalty(room, game, recipient);
    }

    private void announcePenalty(Room room, GameEngine game, String recipient) {
        long ticket = ++room.penaltyTicket;
        room.penaltyRecipient = recipient;
        event(room, "PENALTY_START", recipient, game.penalty(), "");
        broadcastState(room);
        CompletableFuture.delayedExecutor(950, TimeUnit.MILLISECONDS)
            .execute(() -> takePenalty(room, game, recipient, ticket));
    }

    private synchronized void takePenalty(Room room, GameEngine game, String recipient, long ticket) {
        if (rooms.get(room.id) != room || room.game != game || room.penaltyTicket != ticket
            || !recipient.equals(room.penaltyRecipient) || game.over() || !recipient.equals(game.current())) return;
        int count = game.draw(recipient);
        room.penaltyRecipient = null;
        event(room, "DRAW_CARD", recipient, count, recipient + " drew " + count);
        broadcastState(room);
    }

    private synchronized void resumeTurn(Room room, GameEngine game) {
        if (rooms.get(room.id) != room || room.game != game) return;
        room.turnPaused = false;
        broadcastState(room);
        if (game.over()) finish(room);
    }

    private void finish(Room room) {
        GameEngine game = room.game;
        List<String> ranking = game.ranking();
        boolean saved = true;
        try {
            users.save(room.id, ranking, game, room.ids);
        } catch (SQLException ex) {
            saved = false;
            System.err.println(ex);
        }
        var results = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < ranking.size(); i++) {
            String player = ranking.get(i);
            boolean forfeited = game.forfeited(player);
            results.add(Map.of("player", player, "placement", i + 1, "forfeited", forfeited,
                "avatarId", room.roundAvatars.getOrDefault(player, ""),
                "coins", saved && !forfeited ? GameEngine.coins(i + 1) : 0));
        }
        for (Peer peer : room.members) {
            int earned = (int) results.get(ranking.indexOf(peer.user.name())).get("coins");
            peer.user = new UserRepository.User(peer.user.id(), peer.user.name(), peer.user.coins() + earned);
            if (saved && ranking.get(0).equals(peer.user.name()) && !game.forfeited(peer.user.name())) {
                peer.firstPlaces++;
            }
            peer.send("GAME_OVER", "results", results, "balance", peer.user.coins(),
                "firstPlaces", peer.firstPlaces, "saved", saved, "coinsEarned", earned, "seconds", 10,
                "members", room.members.stream().map(member -> member.user.name()).toList());
        }
        CompletableFuture.delayedExecutor(10, TimeUnit.SECONDS).execute(() -> expireResults(room, game));
    }

    private synchronized void expireResults(Room room, GameEngine game) {
        if (rooms.get(room.id) == room && room.game == game) returnToWaiting(room);
    }

    private void resolveRematchVotes(Room room) {
        var members = room.members.stream().map(member -> member.user.name()).toList();
        for (Peer peer : room.members)
            peer.send("REMATCH_VOTES", "members", members, "votes", room.rematchVotes);
        if (members.size() >= 2 && room.rematchVotes.containsAll(members)) dealGame(room, true);
    }

    private void returnToWaiting(Room room) {
        room.game = null;
        room.ids.clear();
        room.roundAvatars.clear();
        room.rematchVotes.clear();
        roomUpdate(room);
        refreshLobby();
    }

    private static void require(boolean check, String reason) {
        if (!check) throw new IllegalArgumentException(reason);
    }

    private String newRoomCode() {
        var reserved = new HashSet<String>();
        for (Peer peer : online.values()) if (peer.roomCode != null) reserved.add(peer.roomCode);
        int first = random.nextInt(10_000);
        for (int offset = 0; offset < 10_000; offset++) {
            String code = String.format(Locale.ROOT, "RPU%04d", (first + offset) % 10_000);
            if (!rooms.containsKey(code) && !reserved.contains(code)) return code;
        }
        throw new IllegalArgumentException("Đã hết mã phòng khả dụng.");
    }

    private static final int MAX_AVATAR_ENCODING = 16 * 1024 * 1024;

    private void appendAvatar(Peer peer, String data) {
        if (peer.avatarUpload == null) return;
        if (data.length() > 6000 || peer.avatarUpload.length() + data.length() > MAX_AVATAR_ENCODING) {
            peer.avatarUpload = null;
            return;
        }
        peer.avatarUpload.append(data);
    }

    private void commitAvatar(Peer peer) {
        if (peer.avatarUpload == null) return;
        String encoded = peer.avatarUpload.toString();
        peer.avatarUpload = null;
        if (!validAvatar(encoded)) return;
        peer.avatarId = UUID.randomUUID().toString();
        peer.avatarMessage = Wire.message("PROFILE_AVATAR", "avatarId", peer.avatarId, "data", encoded);
        if (peer.room != null) {
            roomUpdate(peer.room);
            refreshLobby();
        }
    }

    private void sendAvatar(Peer peer, String id) {
        if (id.isEmpty()) return;
        for (Peer player : online.values()) {
            if (id.equals(player.avatarId)) {
                if (!peer.outgoing.offer(player.avatarMessage)) peer.close();
                return;
            }
        }
    }

    private static boolean validAvatar(String encoded) {
        try {
            byte[] bytes = Base64.getDecoder().decode(encoded);
            if (bytes.length < 24) return false;
            var header = java.nio.ByteBuffer.wrap(bytes);
            if (header.getLong() == 0x89504e470d0a1a0aL) {
                return bytes.length <= 32_768 && header.getInt() == 13 && header.getInt() == 0x49484452
                    && header.getInt() == 64 && header.getInt() == 64;
            }
            String magic = new String(bytes, 0, 6, StandardCharsets.US_ASCII);
            if (!magic.equals("GIF87a") && !magic.equals("GIF89a")) return false;
            header.order(java.nio.ByteOrder.LITTLE_ENDIAN);
            int width = Short.toUnsignedInt(header.getShort(6));
            int height = Short.toUnsignedInt(header.getShort(8));
            return width > 0 && height > 0 && width <= 2048 && height <= 2048;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private RoomPassword roomPassword(String value) {
        if (value.isEmpty()) return null;
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        return new RoomPassword(salt, digest(salt, value));
    }

    private static byte[] digest(byte[] salt, String value) {
        try {
            var hash = java.security.MessageDigest.getInstance("SHA-256");
            hash.update(salt);
            return hash.digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private record RoomPassword(byte[] salt, byte[] hash) {
        boolean matches(String value) {
            return value.length() <= 64 && java.security.MessageDigest.isEqual(hash, digest(salt, value));
        }
    }

    private static final class Room {
        final String id;
        final String name;
        final boolean privateRoom;
        final RoomPassword password;
        final int max;
        final List<Peer> members = new ArrayList<>();
        final Map<String, Long> ids = new HashMap<>();
        final Map<String, String> roundAvatars = new HashMap<>();
        final Set<String> rematchVotes = new LinkedHashSet<>();
        final Deque<Map<String, String>> chat = new ArrayDeque<>();
        GameEngine game;
        boolean turnPaused;
        long penaltyTicket;
        String penaltyRecipient;
        String startRequestedBy;
        Room(String id, String name, int max, boolean privateRoom, RoomPassword password) {
            this.id = id;
            this.name = name;
            this.max = max;
            this.privateRoom = privateRoom;
            this.password = password;
        }
        Peer host() { return members.get(0); }
    }

    private static final class Peer {
        final Socket socket;
        final ArrayBlockingQueue<String> outgoing = new ArrayBlockingQueue<>(256);
        Thread writer;
        UserRepository.User user;
        long firstPlaces;
        String avatarId = "";
        String avatarMessage;
        StringBuilder avatarUpload;
        String roomCode;
        Room room;

        Peer(Socket socket) { this.socket = socket; }

        void send(String type, Object... fields) {
            if (!outgoing.offer(Wire.message(type, fields))) close();
        }

        void startWriter() {
            writer = new Thread(() -> {
                try (var out = new BufferedWriter(new OutputStreamWriter(
                        socket.getOutputStream(), StandardCharsets.UTF_8))) {
                    while (!Thread.currentThread().isInterrupted()) {
                        out.write(outgoing.take());
                        out.newLine();
                        out.flush();
                    }
                } catch (IOException ignored) {
                    close();
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }, "uno-writer");
            writer.start();
        }

        void stopWriter() { if (writer != null) writer.interrupt(); }
        void close() {
            try { socket.close(); } catch (IOException ignored) { }
        }
    }
}

