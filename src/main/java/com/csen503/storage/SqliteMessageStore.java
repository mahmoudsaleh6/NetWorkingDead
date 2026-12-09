// OWNER: M4
package com.csen503.storage;

import com.csen503.model.Message;
import com.google.gson.Gson;
import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * Durable store backed by one SQLite file.
 * - One connection + synchronized methods: SQLite allows one writer at a time anyway, and it keeps this simple.
 * - PreparedStatements only: user text is sent as data, never as SQL, so SQL injection is impossible.
 * - synchronous=FULL + autocommit: when save() returns, the message is on disk. That makes "persist before ACK" real.
 */
public class SqliteMessageStore implements MessageStore {
    private static final String[] SCHEMA = {
        "PRAGMA journal_mode=WAL", "PRAGMA synchronous=FULL", "PRAGMA foreign_keys=ON",
        "CREATE TABLE IF NOT EXISTS messages(server_seq INTEGER PRIMARY KEY, msg_id TEXT NOT NULL UNIQUE,"
            + " type TEXT NOT NULL, from_user TEXT NOT NULL, to_user TEXT, group_id TEXT, body TEXT,"
            + " timestamp_ms INTEGER NOT NULL, members_json TEXT)",
        "CREATE INDEX IF NOT EXISTS idx_to ON messages(to_user)",
        "CREATE INDEX IF NOT EXISTS idx_from ON messages(from_user)",
        "CREATE INDEX IF NOT EXISTS idx_group ON messages(group_id)",
        "CREATE TABLE IF NOT EXISTS users(username TEXT PRIMARY KEY, password_hash TEXT NOT NULL, created_ms INTEGER)",
        "CREATE TABLE IF NOT EXISTS tokens(token TEXT PRIMARY KEY, username TEXT NOT NULL)",
        "CREATE TABLE IF NOT EXISTS groups(group_id TEXT PRIMARY KEY, creator TEXT NOT NULL)",
        "CREATE TABLE IF NOT EXISTS group_members(group_id TEXT, username TEXT, PRIMARY KEY(group_id, username))"
    };
    private static final Gson GSON = new Gson();
    private final Connection db;

    public SqliteMessageStore(String dbPath) {
        try {
            File parent = new File(dbPath).getAbsoluteFile().getParentFile();
            if (parent != null) parent.mkdirs();
            db = DriverManager.getConnection("jdbc:sqlite:" + dbPath);
            try (Statement st = db.createStatement()) {
                for (String sql : SCHEMA) st.execute(sql);
            }
        } catch (SQLException e) {
            throw new RuntimeException("cannot open database " + dbPath, e);
        }
    }

    // ---------- messages ----------

    @Override
    public synchronized Message findByMsgId(String msgId) {
        List<Message> found = queryMessages("SELECT * FROM messages WHERE msg_id = ?", msgId);
        return found.isEmpty() ? null : found.get(0);
    }

    @Override
    public synchronized void save(Message m) {
        update("INSERT INTO messages VALUES(?,?,?,?,?,?,?,?,?)", m.serverSeq(), m.msgId(), m.type(), m.from(), m.to(),
                m.groupId(), m.body(), m.timestampMs(), m.members() == null ? null : GSON.toJson(m.members()));
    }

    @Override
    public synchronized long maxSeq() {
        return Long.parseLong(queryStrings("SELECT COALESCE(MAX(server_seq),0) FROM messages").get(0));
    }

    /** 1-on-1 messages from/to the user, plus all messages of the groups they belong to. Nothing else. */
    @Override
    public synchronized List<Message> messagesForUser(String username, long afterSeq) {
        return queryMessages("SELECT * FROM messages WHERE server_seq > ?"
                + " AND ((group_id IS NULL AND (to_user = ? OR from_user = ?))"
                + " OR group_id IN (SELECT group_id FROM group_members WHERE username = ?))"
                + " ORDER BY server_seq", afterSeq, username, username, username);
    }

    // ---------- groups ----------

    /** One transaction: either the group and all its members are saved, or nothing is. */
    @Override
    public synchronized void saveGroup(String groupId, String creator, List<String> members) {
        try {
            db.setAutoCommit(false);
            try {
                update("INSERT INTO groups VALUES(?,?)", groupId, creator);
                for (String m : members) update("INSERT INTO group_members VALUES(?,?)", groupId, m);
                db.commit();
            } catch (RuntimeException | SQLException e) {
                db.rollback();
                throw e;
            } finally {
                db.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new RuntimeException("cannot save group " + groupId, e);
        }
    }

    @Override
    public synchronized List<String> groupMembers(String groupId) {
        return queryStrings("SELECT username FROM group_members WHERE group_id = ? ORDER BY username", groupId);
    }

    @Override
    public synchronized List<String> groupsOf(String username) {
        return queryStrings("SELECT group_id FROM group_members WHERE username = ? ORDER BY group_id", username);
    }

    // ---------- users and tokens ----------

    /** OR IGNORE: 0 changed rows means the username already exists. */
    @Override
    public synchronized boolean createUser(String username, String passwordHash) {
        return update("INSERT OR IGNORE INTO users VALUES(?,?,?)",
                username, passwordHash, System.currentTimeMillis()) == 1;
    }

    @Override
    public synchronized String passwordHash(String username) {
        return first(queryStrings("SELECT password_hash FROM users WHERE username = ?", username));
    }

    @Override
    public synchronized List<String> allUsers() {
        return queryStrings("SELECT username FROM users ORDER BY username");
    }

    @Override
    public synchronized void saveToken(String token, String username) {
        update("INSERT INTO tokens VALUES(?,?)", token, username);
    }

    @Override
    public synchronized String userForToken(String token) {
        return first(queryStrings("SELECT username FROM tokens WHERE token = ?", token));
    }

    @Override
    public synchronized void close() {
        try {
            db.close();
        } catch (SQLException e) {
            throw new RuntimeException("cannot close database", e);
        }
    }

    // ---------- small JDBC helpers ----------

    private PreparedStatement prepare(String sql, Object... args) throws SQLException {
        PreparedStatement ps = db.prepareStatement(sql);
        for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
        return ps;
    }

    private int update(String sql, Object... args) {
        try (PreparedStatement ps = prepare(sql, args)) {
            return ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("database write failed", e);
        }
    }

    private List<String> queryStrings(String sql, Object... args) {
        try (PreparedStatement ps = prepare(sql, args); ResultSet rs = ps.executeQuery()) {
            List<String> out = new ArrayList<>();
            while (rs.next()) out.add(rs.getString(1));
            return out;
        } catch (SQLException e) {
            throw new RuntimeException("database read failed", e);
        }
    }

    private List<Message> queryMessages(String sql, Object... args) {
        try (PreparedStatement ps = prepare(sql, args); ResultSet rs = ps.executeQuery()) {
            List<Message> out = new ArrayList<>();
            while (rs.next()) {
                String members = rs.getString("members_json");
                out.add(new Message(rs.getString("type"), rs.getString("msg_id"), rs.getLong("server_seq"),
                        rs.getString("from_user"), rs.getString("to_user"), rs.getString("group_id"),
                        rs.getString("body"), rs.getLong("timestamp_ms"), null, null, null, 0L,
                        members == null ? null : List.of(GSON.fromJson(members, String[].class)), null, null));
            }
            return out;
        } catch (SQLException e) {
            throw new RuntimeException("database read failed", e);
        }
    }

    private static String first(List<String> l) {
        return l.isEmpty() ? null : l.get(0);
    }
}
