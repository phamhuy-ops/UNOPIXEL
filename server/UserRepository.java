package server;

import java.security.*;
import java.sql.*;
import java.util.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

final class UserRepository implements AutoCloseable {
    private final Connection db;
    private final SecureRandom random = new SecureRandom();
    record User(long id, String name, int coins) {}

    UserRepository(String path) throws SQLException {
        db = DriverManager.getConnection("jdbc:sqlite:" + path);
        try (var statement = db.createStatement()) {
            statement.execute("PRAGMA foreign_keys = ON");
            statement.execute("""
                CREATE TABLE IF NOT EXISTS users (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    username TEXT UNIQUE NOT NULL,
                    password_hash TEXT NOT NULL,
                    coins INTEGER NOT NULL DEFAULT 1000
                )
                """);
            statement.execute("""
                CREATE TABLE IF NOT EXISTS game_results (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    room_id TEXT NOT NULL,
                    user_id INTEGER NOT NULL REFERENCES users(id),
                    placement INTEGER NOT NULL,
                    coins_earned INTEGER NOT NULL,
                    played_at TEXT NOT NULL
                )
                """);
            statement.execute("""
                CREATE TABLE IF NOT EXISTS shop_inventory (
                    user_id INTEGER NOT NULL REFERENCES users(id),
                    item_id TEXT NOT NULL,
                    PRIMARY KEY (user_id, item_id)
                )
                """);
        }
    }

    record Purchase(int balance, String status) {}

    Set<String> ownedItems(long userId) throws SQLException {
        var owned = new LinkedHashSet<String>();
        try (var query = db.prepareStatement("SELECT item_id FROM shop_inventory WHERE user_id=?")) {
            query.setLong(1, userId);
            try (var rows = query.executeQuery()) {
                while (rows.next()) owned.add(rows.getString(1));
            }
        }
        return owned;
    }

    Purchase purchase(long userId, shared.ShopCatalog.Item item) throws SQLException {
        db.setAutoCommit(false);
        try (var add = db.prepareStatement("INSERT OR IGNORE INTO shop_inventory VALUES (?,?)");
             var debit = db.prepareStatement("UPDATE users SET coins=coins-? WHERE id=? AND coins>=?");
             var balance = db.prepareStatement("SELECT coins FROM users WHERE id=?")) {
            add.setLong(1, userId);
            add.setString(2, item.id());
            String status = "owned";
            if (add.executeUpdate() == 1) {
                debit.setInt(1, item.price());
                debit.setLong(2, userId);
                debit.setInt(3, item.price());
                status = debit.executeUpdate() == 1 ? "purchased" : "insufficient";
            }
            balance.setLong(1, userId);
            int coins;
            try (var rows = balance.executeQuery()) {
                if (!rows.next()) throw new SQLException("Shop account not found");
                coins = rows.getInt(1);
            }
            if (status.equals("purchased")) db.commit();
            else db.rollback();
            return new Purchase(coins, status);
        } catch (SQLException ex) {
            db.rollback();
            throw ex;
        } finally {
            db.setAutoCommit(true);
        }
    }

    boolean register(String name, String password) throws Exception {
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        try (var query = db.prepareStatement(
                "INSERT OR IGNORE INTO users(username,password_hash) VALUES (?,?)")) {
            query.setString(1, name);
            query.setString(2, HexFormat.of().formatHex(salt) + ":" + hash(password, salt));
            return query.executeUpdate() == 1;
        }
    }

    User login(String name, String password) throws Exception {
        try (var query = db.prepareStatement("SELECT * FROM users WHERE username=?")) {
            query.setString(1, name);
            try (var rows = query.executeQuery()) {
                if (!rows.next()) return null;
                String[] stored = rows.getString("password_hash").split(":");
                String actual = hash(password, HexFormat.of().parseHex(stored[0]));
                if (!MessageDigest.isEqual(HexFormat.of().parseHex(stored[1]), HexFormat.of().parseHex(actual)))
                    return null;
                return new User(rows.getLong("id"), name, rows.getInt("coins"));
            }
        }
    }

    long firstPlaceGames(long userId) throws SQLException {
        try (PreparedStatement query = db.prepareStatement(
                "SELECT COUNT(*) FROM game_results WHERE user_id = ? AND placement = 1 AND coins_earned > 0")) {
            query.setLong(1, userId);
            try (ResultSet result = query.executeQuery()) {
                return result.next() ? result.getLong(1) : 0;
            }
        }
    }

    void save(String room, List<String> ranking, GameEngine game, Map<String, Long> ids)
            throws SQLException {
        db.setAutoCommit(false);
        try (var result = db.prepareStatement("""
                INSERT INTO game_results(room_id,user_id,placement,coins_earned,played_at)
                VALUES (?,?,?,?,CURRENT_TIMESTAMP)
                """);
             var balance = db.prepareStatement("UPDATE users SET coins=coins+? WHERE id=?")) {
            for (int i = 0; i < ranking.size(); i++) {
                String name = ranking.get(i);
                long id = ids.get(name);
                int coins = game.forfeited(name) ? 0 : GameEngine.coins(i + 1);
                result.setString(1, room);
                result.setLong(2, id);
                result.setInt(3, i + 1);
                result.setInt(4, coins);
                result.executeUpdate();
                balance.setInt(1, coins);
                balance.setLong(2, id);
                balance.executeUpdate();
            }
            db.commit();
        } catch (SQLException ex) {
            db.rollback();
            throw ex;
        } finally {
            db.setAutoCommit(true);
        }
    }

    private static String hash(String password, byte[] salt) throws GeneralSecurityException {
        var spec = new PBEKeySpec(password.toCharArray(), salt, 120_000, 256);
        try {
            return HexFormat.of().formatHex(
                SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded());
        } finally {
            spec.clearPassword();
        }
    }

    @Override public void close() throws SQLException { db.close(); }
}
