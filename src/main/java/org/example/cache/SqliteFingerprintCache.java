package org.example.cache;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Optional;

/** SQLite-backed fingerprint cache. Methods are synchronized for bounded worker safety. */
public final class SqliteFingerprintCache implements FingerprintCache {
    private final Connection connection;

    public SqliteFingerprintCache(Path databasePath) throws IOException {
        try {
            Path absolutePath = databasePath.toAbsolutePath().normalize();
            if (absolutePath.getParent() != null) {
                Files.createDirectories(absolutePath.getParent());
            }
            connection = DriverManager.getConnection("jdbc:sqlite:" + absolutePath);
            try (Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA journal_mode=WAL");
                statement.execute("PRAGMA synchronous=NORMAL");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS fingerprints (
                          path TEXT PRIMARY KEY,
                          size INTEGER NOT NULL,
                          modified_ms INTEGER NOT NULL,
                          kind TEXT NOT NULL,
                          width INTEGER NOT NULL,
                          height INTEGER NOT NULL,
                          hash TEXT NOT NULL
                        )
                        """);
                statement.execute("CREATE INDEX IF NOT EXISTS idx_fingerprint_group "
                        + "ON fingerprints(kind, size, width, height, hash)");
            }
        } catch (SQLException e) {
            throw new IOException("Could not open SQLite fingerprint cache", e);
        }
    }

    @Override
    public synchronized Optional<String> get(Path path, long size, long lastModifiedMillis,
                                              MediaKind kind, int width, int height) throws IOException {
        String sql = "SELECT hash FROM fingerprints WHERE path = ? AND size = ? "
                + "AND modified_ms = ? AND kind = ? AND width = ? AND height = ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bindKey(statement, path, size, lastModifiedMillis, kind, width, height);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? Optional.of(result.getString(1)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new IOException("Could not read fingerprint cache", e);
        }
    }

    @Override
    public synchronized void put(Path path, long size, long lastModifiedMillis,
                                 MediaKind kind, int width, int height, String hash) throws IOException {
        String sql = "INSERT INTO fingerprints(path,size,modified_ms,kind,width,height,hash) "
                + "VALUES(?,?,?,?,?,?,?) ON CONFLICT(path) DO UPDATE SET "
                + "size=excluded.size, modified_ms=excluded.modified_ms, kind=excluded.kind, "
                + "width=excluded.width, height=excluded.height, hash=excluded.hash";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bindKey(statement, path, size, lastModifiedMillis, kind, width, height);
            statement.setString(7, hash);
            statement.executeUpdate();
        } catch (SQLException e) {
            throw new IOException("Could not write fingerprint cache", e);
        }
    }

    private void bindKey(PreparedStatement statement, Path path, long size,
                         long lastModifiedMillis, MediaKind kind, int width, int height)
            throws SQLException {
        statement.setString(1, path.toAbsolutePath().normalize().toString());
        statement.setLong(2, size);
        statement.setLong(3, lastModifiedMillis);
        statement.setString(4, kind.name());
        statement.setInt(5, width);
        statement.setInt(6, height);
    }

    @Override
    public synchronized void close() throws SQLException {
        connection.close();
    }
}
