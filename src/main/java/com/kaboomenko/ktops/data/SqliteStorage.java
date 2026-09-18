package com.kaboomenko.ktops.data;

import org.slf4j.Logger;

import java.io.File;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * SQLite-хранилище. Вся запись идёт на отдельном однопоточном executor'е батчами в одной транзакции;
 * главный поток сервера базу не трогает (кроме загрузки при старте).
 */
public final class SqliteStorage implements AutoCloseable {

    private static final String CREATE_TABLE = """
            CREATE TABLE IF NOT EXISTS players (
              uuid TEXT PRIMARY KEY,
              name TEXT NOT NULL,
              balance REAL NOT NULL DEFAULT 0,
              kills INTEGER NOT NULL DEFAULT 0,
              playtime INTEGER NOT NULL DEFAULT 0,
              skin_value TEXT,
              skin_signature TEXT,
              last_seen INTEGER NOT NULL DEFAULT 0,
              flags INTEGER NOT NULL DEFAULT 0
            )""";

    private static final String UPSERT = """
            INSERT INTO players (uuid, name, balance, kills, playtime, skin_value, skin_signature, last_seen, flags)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(uuid) DO UPDATE SET
              name = excluded.name,
              balance = excluded.balance,
              kills = excluded.kills,
              playtime = excluded.playtime,
              skin_value = excluded.skin_value,
              skin_signature = excluded.skin_signature,
              last_seen = excluded.last_seen,
              flags = excluded.flags""";

    private static final String SELECT_ALL =
            "SELECT uuid, name, balance, kills, playtime, skin_value, skin_signature, last_seen, flags FROM players";

    private final Logger logger;
    private final File file;
    private final ExecutorService executor;
    private final Object lock = new Object();
    private Connection connection;

    public SqliteStorage(Logger logger, File file) {
        this.logger = logger;
        this.file = file;
        this.executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "kTops-Storage");
            t.setDaemon(true);
            return t;
        });
    }

    public void open() throws SQLException {
        File parent = file.getAbsoluteFile().getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new SQLException("Не удалось создать каталог " + parent);
        }
        String url = "jdbc:sqlite:" + file.getAbsolutePath();
        synchronized (lock) {
            connection = connect(url);
            try (Statement st = connection.createStatement()) {
                st.execute("PRAGMA journal_mode=WAL");
                st.execute("PRAGMA synchronous=NORMAL");
                st.execute(CREATE_TABLE);
            }
        }
    }

    private Connection connect(String url) throws SQLException {
        ClassLoader loader = getClass().getClassLoader();
        try {
            Class.forName("org.sqlite.JDBC", true, loader);
        } catch (ClassNotFoundException ignored) {
            // Драйвер может быть виден DriverManager'у и без явной загрузки.
        }
        try {
            return DriverManager.getConnection(url);
        } catch (SQLException e) {
            // DriverManager отказывает драйверам из чужого class loader'а — создаём драйвер напрямую.
            try {
                Driver driver = (Driver) Class.forName("org.sqlite.JDBC", true, loader)
                        .getDeclaredConstructor().newInstance();
                Connection c = driver.connect(url, new Properties());
                if (c != null) {
                    return c;
                }
            } catch (ReflectiveOperationException ignored) {
                // Ниже бросаем исходную ошибку.
            }
            throw e;
        }
    }

    /** Синхронная загрузка всех записей (вызывается один раз при включении плагина). */
    public List<PlayerRecord> loadAll() throws SQLException {
        List<PlayerRecord> result = new ArrayList<>();
        synchronized (lock) {
            try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(SELECT_ALL)) {
                while (rs.next()) {
                    UUID uuid;
                    try {
                        uuid = UUID.fromString(rs.getString(1));
                    } catch (IllegalArgumentException ex) {
                        logger.warn("Пропущена запись с некорректным UUID: {}", rs.getString(1));
                        continue;
                    }
                    result.add(new PlayerRecord(uuid, rs.getString(2), rs.getDouble(3), rs.getLong(4), rs.getLong(5),
                            rs.getString(6), rs.getString(7), rs.getLong(8), rs.getInt(9)));
                }
            }
        }
        return result;
    }

    /** Асинхронная запись батча. Возвращённый future завершается на потоке хранилища. */
    public CompletableFuture<Void> saveAsync(List<RowSnapshot> rows) {
        if (rows.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        return CompletableFuture.runAsync(() -> {
            try {
                write(rows);
            } catch (SQLException e) {
                throw new IllegalStateException("Ошибка записи в SQLite", e);
            }
        }, executor);
    }

    private void write(List<RowSnapshot> rows) throws SQLException {
        synchronized (lock) {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try (PreparedStatement ps = connection.prepareStatement(UPSERT)) {
                for (RowSnapshot row : rows) {
                    ps.setString(1, row.uuid().toString());
                    ps.setString(2, row.name());
                    ps.setDouble(3, row.balance());
                    ps.setLong(4, row.kills());
                    ps.setLong(5, row.playtime());
                    ps.setString(6, row.skinValue());
                    ps.setString(7, row.skinSignature());
                    ps.setLong(8, row.lastSeen());
                    ps.setInt(9, row.flags());
                    ps.addBatch();
                }
                ps.executeBatch();
                connection.commit();
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            } finally {
                connection.setAutoCommit(autoCommit);
            }
        }
    }

    /** Дожидается завершения всех запланированных записей и закрывает соединение. */
    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(20, TimeUnit.SECONDS)) {
                logger.warn("Поток хранилища не завершился за 20 секунд, часть данных могла не сохраниться");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        synchronized (lock) {
            if (connection != null) {
                try {
                    connection.close();
                } catch (SQLException e) {
                    logger.warn("Ошибка при закрытии SQLite", e);
                }
                connection = null;
            }
        }
    }
}
