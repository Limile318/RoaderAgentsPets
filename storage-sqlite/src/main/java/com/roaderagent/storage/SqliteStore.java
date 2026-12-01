package com.roaderagent.storage;

import com.roaderagent.core.domain.EventRecord;
import com.roaderagent.core.domain.PendingRecord;
import com.roaderagent.core.domain.SessionRecord;
import com.roaderagent.core.model.ModelEntry;
import com.roaderagent.core.role.RoleCard;
import com.roaderagent.core.settings.AppSettings;
import com.roaderagent.core.store.IngestCommit;
import com.roaderagent.core.store.RoaderStore;
import com.roaderagent.core.store.StoreSnapshot;
import com.roaderagent.core.util.Json;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SQLite store owned exclusively by the desktop main process. Every ingest writes the event,
 * session, pending changes and dedup key in one transaction before the UI is notified.
 */
public final class SqliteStore implements RoaderStore
{
    private static final String SETTINGS_KEY = "app";

    private final Path databaseFile;
    private Connection connection;

    public SqliteStore(Path databaseFile)
    {
        this.databaseFile = databaseFile.toAbsolutePath().normalize();
    }

    @Override
    public synchronized void initialize()
    {
        try
        {
            Path parent = databaseFile.getParent();
            if (parent != null)
            {
                Files.createDirectories(parent);
            }
            Class.forName("org.sqlite.JDBC");
            connection = DriverManager.getConnection("jdbc:sqlite:" + databaseFile);
            try (Statement statement = connection.createStatement())
            {
                statement.execute("PRAGMA journal_mode=WAL");
                statement.execute("PRAGMA synchronous=NORMAL");
                statement.execute("PRAGMA busy_timeout=3000");
                statement.execute("PRAGMA foreign_keys=ON");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS sessions (
                            storage_key TEXT PRIMARY KEY,
                            agent TEXT NOT NULL,
                            connector_id TEXT NOT NULL,
                            native_session_id TEXT NOT NULL,
                            project_name TEXT,
                            project_path TEXT,
                            first_seen TEXT,
                            last_activity TEXT,
                            last_event TEXT,
                            last_connected TEXT,
                            last_event_occurred TEXT,
                            model_json TEXT,
                            context_json TEXT,
                            quotas_json TEXT,
                            connection_state TEXT,
                            connection_updated TEXT,
                            connection_note TEXT,
                            activity TEXT,
                            outcome TEXT,
                            outcome_note TEXT,
                            outcome_updated TEXT,
                            last_sequence INTEGER DEFAULT 0,
                            late_count INTEGER DEFAULT 0,
                            last_turn_ended TEXT,
                            last_error_summary TEXT,
                            last_error_at TEXT,
                            discovery_json TEXT
                        )
                        """);
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS pending_requests (
                            request_key TEXT PRIMARY KEY,
                            storage_key TEXT NOT NULL,
                            kind TEXT NOT NULL,
                            request_id TEXT,
                            summary TEXT,
                            created_at TEXT NOT NULL,
                            updated_at TEXT NOT NULL,
                            status TEXT NOT NULL,
                            read INTEGER NOT NULL DEFAULT 0,
                            bubble_collapsed INTEGER NOT NULL DEFAULT 0,
                            resolution_note TEXT,
                            source_event_key TEXT
                        )
                        """);
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS events (
                            event_key TEXT PRIMARY KEY,
                            storage_key TEXT NOT NULL,
                            agent TEXT NOT NULL,
                            connector_id TEXT NOT NULL,
                            native_session_id TEXT NOT NULL,
                            kind TEXT NOT NULL,
                            occurred_at TEXT,
                            received_at TEXT NOT NULL,
                            summary TEXT,
                            detail TEXT,
                            tool_name TEXT,
                            outcome TEXT,
                            source_event_id TEXT,
                            request_id TEXT,
                            delivery_id TEXT,
                            late INTEGER NOT NULL DEFAULT 0,
                            sequence INTEGER,
                            model TEXT
                        )
                        """);
                statement.execute("CREATE INDEX IF NOT EXISTS idx_events_received ON events(received_at DESC)");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_events_session ON events(storage_key, received_at DESC)");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_pending_session ON pending_requests(storage_key)");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS dedup_keys (
                            dedup_key TEXT PRIMARY KEY,
                            first_seen TEXT NOT NULL
                        )
                        """);
                statement.execute("CREATE INDEX IF NOT EXISTS idx_dedup_seen ON dedup_keys(first_seen DESC)");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS settings (
                            key TEXT PRIMARY KEY,
                            json TEXT NOT NULL
                        )
                        """);
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS role_cards (
                            id TEXT PRIMARY KEY,
                            json TEXT NOT NULL
                        )
                        """);
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS model_entries (
                            key TEXT PRIMARY KEY,
                            json TEXT NOT NULL
                        )
                        """);
                ensureColumn(statement, "sessions", "discovery_json", "TEXT");
            }
        }
        catch (Exception exception)
        {
            closeQuietly();
            throw new StoreException("无法打开 SQLite 数据库：" + databaseFile, exception);
        }
    }

    @Override
    public boolean isPersistent()
    {
        return true;
    }

    @Override
    public synchronized StoreSnapshot loadSnapshot(int recentEventsPerSession)
    {
        ensureOpen();
        List<SessionRecord> sessions = new ArrayList<>();
        List<PendingRecord> pendings = new ArrayList<>();
        Map<String, Instant> dedup = new LinkedHashMap<>();
        Map<String, List<EventRecord>> recent = new LinkedHashMap<>();
        AppSettings settings = AppSettings.defaults();
        List<RoleCard> cards = new ArrayList<>();
        List<ModelEntry> models = new ArrayList<>();
        try
        {
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery("SELECT * FROM sessions"))
            {
                while (result.next())
                {
                    sessions.add(readSession(result));
                }
            }
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery("SELECT * FROM pending_requests ORDER BY updated_at DESC"))
            {
                while (result.next())
                {
                    pendings.add(readPending(result));
                }
            }
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery(
                         "SELECT dedup_key, first_seen FROM dedup_keys ORDER BY first_seen DESC LIMIT 50000"))
            {
                while (result.next())
                {
                    dedup.put(result.getString("dedup_key"), instant(result.getString("first_seen")));
                }
            }
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery("SELECT json FROM settings WHERE key = '" + SETTINGS_KEY + "'"))
            {
                if (result.next())
                {
                    settings = Json.mapper().readValue(result.getString(1), AppSettings.class);
                }
            }
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery("SELECT json FROM role_cards"))
            {
                while (result.next())
                {
                    cards.add(Json.mapper().readValue(result.getString(1), RoleCard.class));
                }
            }
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery("SELECT json FROM model_entries"))
            {
                while (result.next())
                {
                    models.add(Json.mapper().readValue(result.getString(1), ModelEntry.class));
                }
            }
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery(
                         "SELECT * FROM events ORDER BY received_at DESC LIMIT 5000"))
            {
                while (result.next())
                {
                    EventRecord event = readEvent(result);
                    List<EventRecord> list = recent.computeIfAbsent(
                            event.sessionKey().storageKey(), ignored -> new ArrayList<>());
                    if (list.size() < recentEventsPerSession)
                    {
                        list.add(event);
                    }
                }
            }
        }
        catch (SQLException | IOException exception)
        {
            throw new StoreException("读取本地数据失败", exception);
        }
        if (settings == null)
        {
            settings = AppSettings.defaults();
        }
        return new StoreSnapshot(sessions, pendings, dedup, settings, cards, models, recent);
    }

    @Override
    public synchronized void applyIngest(IngestCommit commit)
    {
        ensureOpen();
        try
        {
            connection.setAutoCommit(false);
            try
            {
                try (PreparedStatement statement = connection.prepareStatement(
                        "INSERT OR REPLACE INTO events (event_key, storage_key, agent, connector_id, "
                                + "native_session_id, kind, occurred_at, received_at, summary, detail, "
                                + "tool_name, outcome, source_event_id, request_id, delivery_id, late, "
                                + "sequence, model) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)"))
                {
                    bindEvent(statement, commit.event());
                    statement.executeUpdate();
                }
                saveSessionStatement(commit.session());
                for (PendingRecord pending : commit.pendings())
                {
                    savePendingStatement(pending);
                }
                try (PreparedStatement statement = connection.prepareStatement(
                        "INSERT OR REPLACE INTO dedup_keys (dedup_key, first_seen) VALUES (?,?)"))
                {
                    statement.setString(1, commit.dedupKey());
                    statement.setString(2, commit.receivedAt().toString());
                    statement.executeUpdate();
                }
                connection.commit();
            }
            catch (SQLException exception)
            {
                connection.rollback();
                throw exception;
            }
            finally
            {
                connection.setAutoCommit(true);
            }
        }
        catch (SQLException exception)
        {
            throw new StoreException("写入事件失败", exception);
        }
    }

    @Override
    public synchronized void saveSession(SessionRecord session)
    {
        ensureOpen();
        try
        {
            connection.setAutoCommit(false);
            saveSessionStatement(session);
            connection.commit();
            connection.setAutoCommit(true);
        }
        catch (SQLException exception)
        {
            rollbackQuietly();
            throw new StoreException("保存会话失败", exception);
        }
    }

    @Override
    public synchronized void savePendings(List<PendingRecord> pendings)
    {
        ensureOpen();
        try
        {
            connection.setAutoCommit(false);
            for (PendingRecord pending : pendings)
            {
                savePendingStatement(pending);
            }
            connection.commit();
            connection.setAutoCommit(true);
        }
        catch (SQLException exception)
        {
            rollbackQuietly();
            throw new StoreException("保存待处理请求失败", exception);
        }
    }

    private void saveSessionStatement(SessionRecord session) throws SQLException
    {
        try (PreparedStatement statement = connection.prepareStatement("""
                INSERT OR REPLACE INTO sessions (
                    storage_key, agent, connector_id, native_session_id, project_name, project_path,
                    first_seen, last_activity, last_event, last_connected, last_event_occurred,
                    model_json, context_json, quotas_json, connection_state, connection_updated,
                    connection_note, activity, outcome, outcome_note, outcome_updated, last_sequence,
                    late_count, last_turn_ended, last_error_summary, last_error_at, discovery_json
                ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """))
        {
            int index = 1;
            statement.setString(index++, session.getKey().storageKey());
            statement.setString(index++, session.getKey().agent().name());
            statement.setString(index++, session.getKey().connectorId());
            statement.setString(index++, session.getKey().nativeSessionId());
            statement.setString(index++, session.getProjectName());
            statement.setString(index++, session.getProjectPath());
            statement.setString(index++, time(session.getFirstSeenAt()));
            statement.setString(index++, time(session.getLastActivityAt()));
            statement.setString(index++, time(session.getLastEventAt()));
            statement.setString(index++, time(session.getLastConnectedAt()));
            statement.setString(index++, time(session.getLastEventOccurredAt()));
            statement.setString(index++, jsonUnchecked(session.getModel()));
            statement.setString(index++, jsonUnchecked(session.getContext()));
            statement.setString(index++, jsonUnchecked(session.getQuotas()));
            statement.setString(index++, session.getConnectionState().name());
            statement.setString(index++, time(session.getConnectionUpdatedAt()));
            statement.setString(index++, session.getConnectionNote());
            statement.setString(index++, session.getActivity().name());
            statement.setString(index++, session.getOutcome().name());
            statement.setString(index++, session.getOutcomeNote());
            statement.setString(index++, time(session.getOutcomeUpdatedAt()));
            statement.setLong(index++, session.getLastSequence());
            statement.setLong(index, session.getLateCount());
            index++;
            statement.setString(index++, time(session.getLastTurnEndedAt()));
            statement.setString(index++, session.getLastErrorSummary());
            statement.setString(index++, time(session.getLastErrorAt()));
            statement.setString(index, jsonUnchecked(session.getDiscovery()));
            statement.executeUpdate();
        }
    }

    private void savePendingStatement(PendingRecord pending) throws SQLException
    {
        try (PreparedStatement statement = connection.prepareStatement("""
                INSERT OR REPLACE INTO pending_requests (
                    request_key, storage_key, kind, request_id, summary, created_at, updated_at,
                    status, read, bubble_collapsed, resolution_note, source_event_key
                ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                """))
        {
            int index = 1;
            statement.setString(index++, pending.getRequestKey());
            statement.setString(index++, pending.getSessionKey().storageKey());
            statement.setString(index++, pending.getKind().name());
            statement.setString(index++, pending.getRequestId());
            statement.setString(index++, pending.getSummary());
            statement.setString(index++, time(pending.getCreatedAt()));
            statement.setString(index++, time(pending.getUpdatedAt()));
            statement.setString(index++, pending.getStatus().name());
            statement.setInt(index++, pending.isRead() ? 1 : 0);
            statement.setInt(index++, pending.isBubbleCollapsed() ? 1 : 0);
            statement.setString(index++, pending.getResolutionNote());
            statement.setString(index, pending.getSourceEventKey());
            statement.executeUpdate();
        }
    }

    private void bindEvent(PreparedStatement statement, EventRecord event) throws SQLException
    {
        int index = 1;
        statement.setString(index++, event.eventKey());
        statement.setString(index++, event.sessionKey().storageKey());
        statement.setString(index++, event.sessionKey().agent().name());
        statement.setString(index++, event.sessionKey().connectorId());
        statement.setString(index++, event.sessionKey().nativeSessionId());
        statement.setString(index++, event.kind().name());
        statement.setString(index++, time(event.occurredAt()));
        statement.setString(index++, time(event.receivedAt()));
        statement.setString(index++, event.summary());
        statement.setString(index++, event.detail());
        statement.setString(index++, event.toolName());
        statement.setString(index++, event.outcome());
        statement.setString(index++, event.sourceEventId());
        statement.setString(index++, event.requestId());
        statement.setString(index++, event.deliveryId());
        statement.setInt(index++, event.late() ? 1 : 0);
        if (event.sequence() == null)
        {
            statement.setNull(index++, java.sql.Types.INTEGER);
        }
        else
        {
            statement.setLong(index++, event.sequence());
        }
        statement.setString(index, event.model());
    }

    private SessionRecord readSession(ResultSet result) throws SQLException, IOException
    {
        SessionRecord session = new SessionRecord();
        com.roaderagent.core.domain.AgentKind agent = com.roaderagent.core.domain.AgentKind
                .valueOf(result.getString("agent"));
        session.setKey(new com.roaderagent.core.domain.SessionKey(agent,
                result.getString("connector_id"), result.getString("native_session_id")));
        session.setProjectName(result.getString("project_name"));
        session.setProjectPath(result.getString("project_path"));
        session.setFirstSeenAt(instant(result.getString("first_seen")));
        session.setLastActivityAt(instant(result.getString("last_activity")));
        session.setLastEventAt(instant(result.getString("last_event")));
        session.setLastConnectedAt(instant(result.getString("last_connected")));
        session.setLastEventOccurredAt(instant(result.getString("last_event_occurred")));
        session.setModel(read(result.getString("model_json"),
                com.roaderagent.core.domain.ModelInfo.class,
                com.roaderagent.core.domain.ModelInfo.unknown("等待首次更新")));
        session.setContext(read(result.getString("context_json"),
                com.roaderagent.core.domain.ContextInfo.class,
                com.roaderagent.core.domain.ContextInfo.unknown("等待首次更新")));
        String quotas = result.getString("quotas_json");
        if (quotas != null)
        {
            com.roaderagent.core.domain.QuotaWindow[] windows = Json.mapper()
                    .readValue(quotas, com.roaderagent.core.domain.QuotaWindow[].class);
            session.setQuotas(List.of(windows));
        }
        session.setConnectionState(com.roaderagent.core.domain.ConnectionState
                .valueOf(result.getString("connection_state")));
        session.setConnectionUpdatedAt(instant(result.getString("connection_updated")));
        session.setConnectionNote(result.getString("connection_note"));
        session.setActivity(com.roaderagent.core.domain.SessionActivity
                .valueOf(result.getString("activity")));
        session.setOutcome(com.roaderagent.core.domain.TaskOutcome
                .valueOf(result.getString("outcome")));
        session.setOutcomeNote(result.getString("outcome_note"));
        session.setOutcomeUpdatedAt(instant(result.getString("outcome_updated")));
        session.setLastSequence(result.getLong("last_sequence"));
        session.setLateCount(result.getLong("late_count"));
        session.setLastTurnEndedAt(instant(result.getString("last_turn_ended")));
        session.setLastErrorSummary(result.getString("last_error_summary"));
        session.setLastErrorAt(instant(result.getString("last_error_at")));
        session.setDiscovery(read(result.getString("discovery_json"),
                com.roaderagent.core.domain.DiscoveryInfo.class,
                new com.roaderagent.core.domain.DiscoveryInfo()));
        return session;
    }

    private PendingRecord readPending(ResultSet result) throws SQLException, IOException
    {
        String storageKey = result.getString("storage_key");
        com.roaderagent.core.domain.SessionKey key = decodeKey(storageKey);
        return new PendingRecord(
                result.getString("request_key"),
                key,
                com.roaderagent.core.domain.EventKind.valueOf(result.getString("kind")),
                result.getString("request_id"),
                result.getString("summary"),
                instant(result.getString("created_at")),
                instant(result.getString("updated_at")),
                com.roaderagent.core.domain.PendingStatus.valueOf(result.getString("status")),
                result.getInt("read") != 0,
                result.getInt("bubble_collapsed") != 0,
                result.getString("resolution_note"),
                result.getString("source_event_key"));
    }

    private EventRecord readEvent(ResultSet result) throws SQLException, IOException
    {
        String storageKey = result.getString("storage_key");
        com.roaderagent.core.domain.SessionKey key = decodeKey(storageKey);
        Long sequence = result.getObject("sequence") == null ? null : result.getLong("sequence");
        return new EventRecord(
                result.getString("event_key"),
                key,
                com.roaderagent.core.domain.EventKind.valueOf(result.getString("kind")),
                instant(result.getString("occurred_at")),
                instant(result.getString("received_at")),
                result.getString("summary"),
                result.getString("detail"),
                result.getString("tool_name"),
                result.getString("outcome"),
                result.getString("source_event_id"),
                result.getString("request_id"),
                result.getString("delivery_id"),
                result.getInt("late") != 0,
                sequence,
                result.getString("model"));
    }

    private com.roaderagent.core.domain.SessionKey decodeKey(String storageKey)
    {
        String[] parts = storageKey.split("\u001f", -1);
        if (parts.length != 3)
        {
            throw new StoreException("会话键损坏，无法读取历史");
        }
        com.roaderagent.core.domain.AgentKind agent = com.roaderagent.core.domain.AgentKind
                .fromWire(parts[0])
                .orElseThrow(() -> new StoreException("会话键包含未知 Agent"));
        return new com.roaderagent.core.domain.SessionKey(agent, parts[1], parts[2]);
    }

    @Override
    public synchronized void saveSettings(AppSettings settings)
    {
        ensureOpen();
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT OR REPLACE INTO settings (key, json) VALUES (?,?)"))
        {
            statement.setString(1, SETTINGS_KEY);
            statement.setString(2, json(settings));
            statement.executeUpdate();
        }
        catch (SQLException | IOException exception)
        {
            throw new StoreException("保存设置失败", exception);
        }
    }

    @Override
    public synchronized AppSettings loadSettings()
    {
        ensureOpen();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT json FROM settings WHERE key = ?"))
        {
            statement.setString(1, SETTINGS_KEY);
            try (ResultSet result = statement.executeQuery())
            {
                if (result.next())
                {
                    return Json.mapper().readValue(result.getString(1), AppSettings.class);
                }
            }
        }
        catch (SQLException | IOException exception)
        {
            throw new StoreException("读取设置失败", exception);
        }
        return AppSettings.defaults();
    }

    @Override
    public synchronized void saveRoleCard(RoleCard card)
    {
        ensureOpen();
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT OR REPLACE INTO role_cards (id, json) VALUES (?,?)"))
        {
            statement.setString(1, card.id);
            statement.setString(2, json(card));
            statement.executeUpdate();
        }
        catch (SQLException | IOException exception)
        {
            throw new StoreException("保存角色卡失败", exception);
        }
    }

    @Override
    public synchronized List<RoleCard> loadRoleCards()
    {
        ensureOpen();
        List<RoleCard> cards = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT json FROM role_cards"))
        {
            while (result.next())
            {
                cards.add(Json.mapper().readValue(result.getString(1), RoleCard.class));
            }
        }
        catch (SQLException | IOException exception)
        {
            throw new StoreException("读取角色卡失败", exception);
        }
        return cards;
    }

    @Override
    public synchronized void saveModelEntries(List<ModelEntry> entries)
    {
        ensureOpen();
        try
        {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement())
            {
                statement.executeUpdate("DELETE FROM model_entries");
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "INSERT OR REPLACE INTO model_entries (key, json) VALUES (?,?)"))
            {
                for (ModelEntry entry : entries)
                {
                    statement.setString(1, entry.key);
                    statement.setString(2, json(entry));
                    statement.executeUpdate();
                }
            }
            connection.commit();
            connection.setAutoCommit(true);
        }
        catch (SQLException | IOException exception)
        {
            rollbackQuietly();
            throw new StoreException("保存模型索引失败", exception);
        }
    }

    @Override
    public synchronized List<ModelEntry> loadModelEntries()
    {
        ensureOpen();
        List<ModelEntry> entries = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT json FROM model_entries"))
        {
            while (result.next())
            {
                entries.add(Json.mapper().readValue(result.getString(1), ModelEntry.class));
            }
        }
        catch (SQLException | IOException exception)
        {
            throw new StoreException("读取模型索引失败", exception);
        }
        return entries;
    }

    @Override
    public synchronized void clearHistory(boolean keepOpenPendings)
    {
        ensureOpen();
        try
        {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement())
            {
                statement.executeUpdate("DELETE FROM events");
                if (keepOpenPendings)
                {
                    statement.executeUpdate("DELETE FROM pending_requests "
                            + "WHERE status NOT IN ('ACTIVE','UNVERIFIED')");
                }
                else
                {
                    statement.executeUpdate("DELETE FROM pending_requests");
                }
            }
            connection.commit();
            connection.setAutoCommit(true);
        }
        catch (SQLException exception)
        {
            rollbackQuietly();
            throw new StoreException("清除历史失败", exception);
        }
    }

    @Override
    public synchronized void trim(Instant before, int maxEvents)
    {
        ensureOpen();
        try
        {
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement(
                    "DELETE FROM events WHERE received_at < ?"))
            {
                statement.setString(1, before.toString());
                statement.executeUpdate();
            }
            try (Statement statement = connection.createStatement())
            {
                statement.executeUpdate("DELETE FROM events WHERE event_key NOT IN "
                        + "(SELECT event_key FROM events ORDER BY received_at DESC LIMIT " + Math.max(0, maxEvents) + ")");
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "DELETE FROM dedup_keys WHERE first_seen < ?"))
            {
                statement.setString(1, before.toString());
                statement.executeUpdate();
            }
            connection.commit();
            connection.setAutoCommit(true);
        }
        catch (SQLException exception)
        {
            rollbackQuietly();
            throw new StoreException("清理历史失败", exception);
        }
    }

    @Override
    public synchronized Map<String, Instant> dedupKeys()
    {
        ensureOpen();
        Map<String, Instant> keys = new LinkedHashMap<>();
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(
                     "SELECT dedup_key, first_seen FROM dedup_keys ORDER BY first_seen DESC LIMIT 50000"))
        {
            while (result.next())
            {
                keys.put(result.getString(1), instant(result.getString(2)));
            }
        }
        catch (SQLException exception)
        {
            throw new StoreException("读取去重索引失败", exception);
        }
        return keys;
    }

    @Override
    public synchronized void close()
    {
        closeQuietly();
    }

    private void ensureColumn(Statement statement, String table, String column, String type) throws SQLException
    {
        boolean present = false;
        try (ResultSet result = statement.executeQuery("PRAGMA table_info(" + table + ")"))
        {
            while (result.next())
            {
                if (column.equalsIgnoreCase(result.getString("name")))
                {
                    present = true;
                    break;
                }
            }
        }
        if (!present)
        {
            statement.execute("ALTER TABLE " + table + " ADD COLUMN " + column + " " + type);
        }
    }

    private void closeQuietly()
    {
        if (connection != null)
        {
            try
            {
                connection.close();
            }
            catch (SQLException ignored)
            {
                // Closing is best effort.
            }
            connection = null;
        }
    }

    private void ensureOpen()
    {
        if (connection == null)
        {
            throw new StoreException("SQLite 尚未初始化");
        }
    }

    private void rollbackQuietly()
    {
        try
        {
            connection.rollback();
            connection.setAutoCommit(true);
        }
        catch (SQLException ignored)
        {
            // Rollback is best effort.
        }
    }

    private String json(Object value) throws IOException
    {
        return Json.mapper().writeValueAsString(value);
    }

    private String jsonUnchecked(Object value)
    {
        try
        {
            return Json.mapper().writeValueAsString(value);
        }
        catch (IOException exception)
        {
            throw new StoreException("JSON 序列化失败", exception);
        }
    }

    private <T> T read(String value, Class<T> type, T fallback) throws IOException
    {
        if (value == null)
        {
            return fallback;
        }
        return Json.mapper().readValue(value, type);
    }

    private static String time(Instant value)
    {
        return value == null ? null : value.toString();
    }

    private static Instant instant(String value)
    {
        return value == null || value.isBlank() ? null : Instant.parse(value);
    }
}
