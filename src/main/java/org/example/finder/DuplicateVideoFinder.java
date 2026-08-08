package org.example.finder;

import org.example.cache.FingerprintCache;
import org.example.cache.FingerprintCache.MediaKind;
import org.example.catalog.SqliteMediaCatalog;
import org.example.reporter.ProgressListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Finds byte-identical videos using a size-first, streaming-hash pipeline. */
public class DuplicateVideoFinder {
    private static final Logger logger = LoggerFactory.getLogger(DuplicateVideoFinder.class);
    private static final int BUFFER_SIZE = 1024 * 1024;
    private final FingerprintCache fingerprintCache;
    private final int workerCount;
    private final ThreadLocal<byte[]> buffers = ThreadLocal.withInitial(() -> new byte[BUFFER_SIZE]);

    public DuplicateVideoFinder() {
        this(FingerprintCache.disabled(), 1);
    }

    public DuplicateVideoFinder(FingerprintCache fingerprintCache, int workerCount) {
        this.fingerprintCache = Objects.requireNonNull(fingerprintCache);
        this.workerCount = Math.max(1, workerCount);
    }

    public DuplicateVideoSearchResult findDuplicates(
            List<Path> candidatePaths, ProgressListener progressListener) {
        long startedAtMillis = System.currentTimeMillis();
        Map<Long, List<Path>> sizeGroups = new LinkedHashMap<>();

        for (Path path : candidatePaths) {
            try {
                sizeGroups.computeIfAbsent(Files.size(path), ignored -> new ArrayList<>()).add(path);
            } catch (IOException e) {
                logger.warn("Could not read video size: {}", path, e);
            }
        }

        List<VideoCandidate> candidatesToHash = sizeGroups.entrySet().stream()
                .filter(entry -> entry.getValue().size() > 1)
                .flatMap(entry -> entry.getValue().stream()
                        .map(path -> new VideoCandidate(path, entry.getKey())))
                .sorted(Comparator.comparing(
                        candidate -> candidate.path().toAbsolutePath().toString().toLowerCase(Locale.ROOT)))
                .collect(Collectors.toList());

        Map<VideoFingerprint, Path> originalByFingerprint = new LinkedHashMap<>();
        Map<Path, Path> duplicateToOriginalMap = new LinkedHashMap<>();
        int current = 0;

        ExecutorService executor = Executors.newFixedThreadPool(workerCount);
        try {
            processCandidates(candidatesToHash, originalByFingerprint, duplicateToOriginalMap,
                    executor, progressListener, 0, candidatesToHash.size());
        } finally {
            executor.shutdownNow();
            buffers.remove();
        }

        return new DuplicateVideoSearchResult(candidatePaths.size(), sizeGroups.size(),
                duplicateToOriginalMap, System.currentTimeMillis() - startedAtMillis);
    }

    public DuplicateVideoSearchResult findDuplicates(SqliteMediaCatalog catalog,
                                                      ProgressListener progressListener) throws IOException {
        long startedAtMillis = System.currentTimeMillis();
        List<Long> duplicateSizes = catalog.duplicateVideoSizes();
        Map<VideoFingerprint, Path> originals = new LinkedHashMap<>();
        Map<Path, Path> duplicates = new LinkedHashMap<>();
        int totalCandidates = 0;
        for (long size : duplicateSizes) totalCandidates += catalog.videosWithSize(size).size();

        ExecutorService executor = Executors.newFixedThreadPool(workerCount);
        int completed = 0;
        try {
            for (long size : duplicateSizes) {
                List<VideoCandidate> group = catalog.videosWithSize(size).stream()
                        .map(path -> new VideoCandidate(path, size)).collect(Collectors.toList());
                processCandidates(group, originals, duplicates, executor, progressListener,
                        completed, totalCandidates);
                completed += group.size();
            }
        } finally {
            executor.shutdownNow();
            buffers.remove();
        }
        return new DuplicateVideoSearchResult(catalog.videoCount(), duplicateSizes.size(), duplicates,
                System.currentTimeMillis() - startedAtMillis);
    }

    private void processCandidates(List<VideoCandidate> candidates,
                                   Map<VideoFingerprint, Path> originals,
                                   Map<Path, Path> duplicates,
                                   ExecutorService executor,
                                   ProgressListener progressListener,
                                   int completedBefore,
                                   int totalCandidates) {
        int windowSize = workerCount * 4;
        for (int offset = 0; offset < candidates.size(); offset += windowSize) {
            int end = Math.min(offset + windowSize, candidates.size());
            Map<VideoCandidate, Future<String>> tasks = new LinkedHashMap<>();
            for (VideoCandidate candidate : candidates.subList(offset, end)) {
                tasks.put(candidate, executor.submit(() -> getOrComputeHash(candidate)));
            }
            for (int index = offset; index < end; index++) {
                VideoCandidate candidate = candidates.get(index);
                if (progressListener != null) {
                    progressListener.onProgress("Hashing duplicate video candidates",
                            completedBefore + index + 1, totalCandidates);
                }
                try {
                    VideoFingerprint fingerprint = new VideoFingerprint(
                            candidate.size(), tasks.get(candidate).get());
                    Path original = originals.putIfAbsent(fingerprint, candidate.path());
                    if (original != null) {
                        duplicates.put(candidate.path(), original);
                        logger.info("Duplicate video found: [{}] -> Duplicate of [{}]",
                                candidate.path().getFileName(), original.getFileName());
                    }
                } catch (InterruptedException | ExecutionException e) {
                    if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                    logger.warn("Could not hash video: {}", candidate.path(), e);
                }
            }
        }
    }

    private String getOrComputeHash(VideoCandidate candidate) throws IOException {
        long modifiedMillis = Files.getLastModifiedTime(candidate.path()).toMillis();
        Optional<String> cached = fingerprintCache.get(candidate.path(), candidate.size(), modifiedMillis,
                MediaKind.VIDEO_BYTES, 0, 0);
        if (cached.isPresent()) {
            return cached.get();
        }
        String hash = sha256(candidate.path());
        fingerprintCache.put(candidate.path(), candidate.size(), modifiedMillis,
                MediaKind.VIDEO_BYTES, 0, 0, hash);
        return hash;
    }

    private String sha256(Path path) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = buffers.get();
            try (InputStream input = new BufferedInputStream(Files.newInputStream(path), BUFFER_SIZE)) {
                int bytesRead;
                while ((bytesRead = input.read(buffer)) != -1) {
                    digest.update(buffer, 0, bytesRead);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private record VideoFingerprint(long size, String hash) {}
    private record VideoCandidate(Path path, long size) {}

    public record DuplicateVideoSearchResult(
            int scannedFileCount,
            int sizeGroupCount,
            Map<Path, Path> duplicateToOriginalMap,
            long elapsedTimeMillis
    ) {}
}
