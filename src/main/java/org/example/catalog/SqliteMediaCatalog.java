package org.example.catalog;

import org.example.model.ImageDimension;
import org.example.model.ImageInfo;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/** Disk-backed catalog used to avoid retaining very large scan/grouping results in heap. */
public final class SqliteMediaCatalog implements AutoCloseable {
    private static final int BATCH_SIZE = 1_000;
    private final Connection connection;
    private final PreparedStatement insertStatement;
    private final PreparedStatement dimensionStatement;
    private int pendingWrites;
    private int pendingDimensions;
    private int imageCount;
    private int videoCount;

    public SqliteMediaCatalog(Path databasePath) throws IOException {
        Connection openedConnection = null;
        try {
            openedConnection = DriverManager.getConnection(
                    "jdbc:sqlite:" + databasePath.toAbsolutePath().normalize());
            try (Statement statement = openedConnection.createStatement()) {
                statement.execute("PRAGMA journal_mode=WAL");
                statement.execute("PRAGMA synchronous=NORMAL");
                statement.execute("DROP TABLE IF EXISTS current_scan_media");
                statement.execute("""
                        CREATE TABLE current_scan_media (
                          path TEXT PRIMARY KEY,
                          kind TEXT NOT NULL,
                          size INTEGER NOT NULL,
                          modified_ms INTEGER NOT NULL,
                          width INTEGER,
                          height INTEGER
                        ) WITHOUT ROWID
                        """);
                statement.execute("CREATE INDEX idx_scan_video_size "
                        + "ON current_scan_media(kind, size)");
                statement.execute("CREATE INDEX idx_scan_image_dimension "
                        + "ON current_scan_media(kind, width, height)");
            }
            openedConnection.setAutoCommit(false);
            connection = openedConnection;
            insertStatement = connection.prepareStatement(
                    "INSERT OR REPLACE INTO current_scan_media"
                            + "(path,kind,size,modified_ms) VALUES(?,?,?,?)");
            dimensionStatement = connection.prepareStatement(
                    "UPDATE current_scan_media SET width=?,height=? WHERE path=?");
        } catch (SQLException e) {
            if (openedConnection != null) {
                try {
                    openedConnection.close();
                } catch (SQLException closeError) {
                    e.addSuppressed(closeError);
                }
            }
            throw new IOException("Could not create SQLite media catalog", e);
        }
    }

    public void add(Path path, MediaType type, long size, long modifiedMillis) throws IOException {
        try {
            insertStatement.setString(1, path.toAbsolutePath().normalize().toString());
            insertStatement.setString(2, type.name());
            insertStatement.setLong(3, size);
            insertStatement.setLong(4, modifiedMillis);
            insertStatement.addBatch();
            pendingWrites++;
            if (type == MediaType.IMAGE) imageCount++; else videoCount++;
            if (pendingWrites >= BATCH_SIZE) flush();
        } catch (SQLException e) {
            throw new IOException("Could not index media path: " + path, e);
        }
    }

    public void finishScan() throws IOException {
        flush();
    }

    private void flush() throws IOException {
        if (pendingWrites == 0) return;
        try {
            insertStatement.executeBatch();
            connection.commit();
            pendingWrites = 0;
        } catch (SQLException e) {
            throw new IOException("Could not flush SQLite media catalog", e);
        }
    }

    public void forEachImage(ImagePathConsumer consumer) throws IOException {
        finishScan();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT path,size FROM current_scan_media WHERE kind='IMAGE' ORDER BY path");
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                consumer.accept(Path.of(result.getString(1)), result.getLong(2));
            }
        } catch (SQLException e) {
            throw new IOException("Could not read indexed images", e);
        }
    }

    public void setImageDimension(Path path, int width, int height) throws IOException {
        try {
            dimensionStatement.setInt(1, width);
            dimensionStatement.setInt(2, height);
            dimensionStatement.setString(3, path.toAbsolutePath().normalize().toString());
            dimensionStatement.addBatch();
            pendingDimensions++;
            if (pendingDimensions >= BATCH_SIZE) flushDimensions();
        } catch (SQLException e) {
            throw new IOException("Could not update image dimension", e);
        }
    }

    public void flushDimensions() throws IOException {
        if (pendingDimensions == 0) return;
        try {
            dimensionStatement.executeBatch();
            connection.commit();
            pendingDimensions = 0;
        } catch (SQLException e) {
            throw new IOException("Could not flush image dimensions", e);
        }
    }

    public List<ImageDimension> duplicateImageDimensions() throws IOException {
        String sql = "SELECT width,height FROM current_scan_media WHERE kind='IMAGE' "
                + "AND width IS NOT NULL GROUP BY width,height HAVING COUNT(*) > 1";
        List<ImageDimension> dimensions = new ArrayList<>();
        try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery(sql)) {
            while (result.next()) dimensions.add(new ImageDimension(result.getInt(1), result.getInt(2)));
            return dimensions;
        } catch (SQLException e) {
            throw new IOException("Could not group image dimensions", e);
        }
    }

    public List<ImageInfo> imagesWithDimension(ImageDimension dimension) throws IOException {
        List<ImageInfo> images = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT path,size FROM current_scan_media WHERE kind='IMAGE' AND width=? AND height=? ORDER BY path")) {
            statement.setInt(1, dimension.width());
            statement.setInt(2, dimension.height());
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    images.add(new ImageInfo(Path.of(result.getString(1)), dimension.width(),
                            dimension.height(), result.getLong(2)));
                }
            }
            return images;
        } catch (SQLException e) {
            throw new IOException("Could not read image dimension group", e);
        }
    }

    public List<Long> duplicateVideoSizes() throws IOException {
        List<Long> sizes = new ArrayList<>();
        String sql = "SELECT size FROM current_scan_media WHERE kind='VIDEO' "
                + "GROUP BY size HAVING COUNT(*) > 1";
        try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery(sql)) {
            while (result.next()) sizes.add(result.getLong(1));
            return sizes;
        } catch (SQLException e) {
            throw new IOException("Could not group video sizes", e);
        }
    }

    public List<Path> videosWithSize(long size) throws IOException {
        List<Path> paths = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT path FROM current_scan_media WHERE kind='VIDEO' AND size=? ORDER BY path")) {
            statement.setLong(1, size);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) paths.add(Path.of(result.getString(1)));
            }
            return paths;
        } catch (SQLException e) {
            throw new IOException("Could not read video size group", e);
        }
    }

    public int imageCount() { return imageCount; }
    public int videoCount() { return videoCount; }

    @Override
    public void close() throws Exception {
        try {
            insertStatement.close();
            dimensionStatement.close();
        } finally {
            connection.close();
        }
    }

    public enum MediaType { IMAGE, VIDEO }

    @FunctionalInterface
    public interface ImagePathConsumer {
        void accept(Path path, long size) throws IOException;
    }
}
