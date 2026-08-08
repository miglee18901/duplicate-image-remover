package org.example.cache;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;

/** Persistent cache for expensive media fingerprints. */
public interface FingerprintCache extends AutoCloseable {
    Optional<String> get(Path path, long size, long lastModifiedMillis,
                         MediaKind kind, int width, int height) throws IOException;

    void put(Path path, long size, long lastModifiedMillis,
             MediaKind kind, int width, int height, String hash) throws IOException;

    @Override
    default void close() throws Exception {}

    enum MediaKind { IMAGE_RGB, VIDEO_BYTES }

    static FingerprintCache disabled() {
        return DisabledFingerprintCache.INSTANCE;
    }

    enum DisabledFingerprintCache implements FingerprintCache {
        INSTANCE;

        @Override
        public Optional<String> get(Path path, long size, long lastModifiedMillis,
                                    MediaKind kind, int width, int height) {
            return Optional.empty();
        }

        @Override
        public void put(Path path, long size, long lastModifiedMillis,
                        MediaKind kind, int width, int height, String hash) {}
    }
}
