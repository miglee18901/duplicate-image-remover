package org.example.finder;

import org.example.comparator.ImageComparator;
import org.example.cache.FingerprintCache;
import org.example.cache.FingerprintCache.MediaKind;
import org.example.catalog.SqliteMediaCatalog;
import org.example.model.ImageDimension;
import org.example.model.ImageInfo;
import org.example.reporter.ProgressListener;
import org.example.util.ImageDimensionReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.stream.Collectors;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Core business orchestrator that finds duplicate images by dimensions and RGB pixel values.
 */
public class DuplicateFinder {
    private static final Logger logger = LoggerFactory.getLogger(DuplicateFinder.class);

    private final FingerprintCache fingerprintCache;
    private final int workerCount;

    public DuplicateFinder(ImageComparator comparator) {
        this(comparator, FingerprintCache.disabled(), 1);
    }

    public DuplicateFinder(ImageComparator comparator, FingerprintCache fingerprintCache, int workerCount) {
        Objects.requireNonNull(comparator); // Retained for source compatibility.
        this.fingerprintCache = Objects.requireNonNull(fingerprintCache);
        this.workerCount = Math.max(1, workerCount);
    }

    /**
     * Finds duplicate images from a list of candidate files.
     *
     * @param candidatePaths   list of candidate image paths
     * @param progressListener listener to report scanning and execution progress
     * @return a DuplicateSearchResult containing found duplicates and statistics
     */
    public DuplicateSearchResult findDuplicates(List<Path> candidatePaths, ProgressListener progressListener) {
        long startedAtMillis = System.currentTimeMillis();
        int scannedFileCount = candidatePaths.size();
        
        List<ImageInfo> validImages = new ArrayList<>();
        
        // 1. Reading image dimensions
        int index = 0;
        for (Path path : candidatePaths) {
            index++;
            if (progressListener != null) {
                progressListener.onProgress("Reading dimensions", index, scannedFileCount);
            }
            
            try {
                ImageDimension dimension = ImageDimensionReader.readDimension(path);
                if (dimension != null) {
                    long fileSize = path.toFile().length();
                    validImages.add(new ImageInfo(path, dimension.width(), dimension.height(), fileSize));
                } else {
                    logger.debug("Skipping non-image or unreadable file: {}", path);
                }
            } catch (Exception e) {
                logger.warn("Error reading dimension for file: {}", path, e);
            }
        }

        // 2. Group by dimensions
        Map<ImageDimension, List<ImageInfo>> dimensionGroups = validImages.stream()
                .collect(Collectors.groupingBy(ImageInfo::getDimension));

        int totalDimensionGroups = dimensionGroups.size();
        Map<Path, Path> duplicateToOriginalMap = new LinkedHashMap<>();

        // Get groups that have more than 1 image (potential duplicates)
        List<Map.Entry<ImageDimension, List<ImageInfo>>> potentialGroups = dimensionGroups.entrySet().stream()
                .filter(entry -> entry.getValue().size() > 1)
                .collect(Collectors.toList());

        int totalPotentialGroups = potentialGroups.size();
        int groupIndex = 0;

        ExecutorService executor = Executors.newFixedThreadPool(workerCount);
        try {
        // 3. Process each group to find duplicates
        for (Map.Entry<ImageDimension, List<ImageInfo>> entry : potentialGroups) {
            groupIndex++;
            ImageDimension dimension = entry.getKey();
            List<ImageInfo> imagesWithSameDimensions = entry.getValue();

            if (progressListener != null) {
                progressListener.onProgress(
                        String.format("Comparing group %d/%d (Resolution: %s, Elements: %d)",
                                groupIndex, totalPotentialGroups, dimension, imagesWithSameDimensions.size()),
                        groupIndex, totalPotentialGroups
                );
            }

            processDimensionGroup(imagesWithSameDimensions, duplicateToOriginalMap, executor);
        }
        } finally {
            executor.shutdownNow();
        }

        long elapsedTimeMillis = System.currentTimeMillis() - startedAtMillis;
        return new DuplicateSearchResult(
                scannedFileCount, totalDimensionGroups, duplicateToOriginalMap, elapsedTimeMillis);
    }

    public DuplicateSearchResult findDuplicates(SqliteMediaCatalog catalog,
                                                 ProgressListener progressListener) throws IOException {
        long startedAtMillis = System.currentTimeMillis();
        int[] current = {0};
        catalog.forEachImage((path, size) -> {
            current[0]++;
            if (progressListener != null) {
                progressListener.onProgress("Reading dimensions", current[0], catalog.imageCount());
            }
            ImageDimension dimension = ImageDimensionReader.readDimension(path);
            if (dimension != null) {
                catalog.setImageDimension(path, dimension.width(), dimension.height());
            }
        });
        catalog.flushDimensions();

        List<ImageDimension> dimensions = catalog.duplicateImageDimensions();
        Map<Path, Path> duplicates = new LinkedHashMap<>();
        ExecutorService executor = Executors.newFixedThreadPool(workerCount);
        try {
            for (int index = 0; index < dimensions.size(); index++) {
                ImageDimension dimension = dimensions.get(index);
                List<ImageInfo> group = catalog.imagesWithDimension(dimension);
                if (progressListener != null) {
                    progressListener.onProgress(String.format(
                            "Comparing group %d/%d (Resolution: %s, Elements: %d)",
                            index + 1, dimensions.size(), dimension, group.size()),
                            index + 1, dimensions.size());
                }
                processDimensionGroup(group, duplicates, executor);
            }
        } finally {
            executor.shutdownNow();
        }
        return new DuplicateSearchResult(catalog.imageCount(), dimensions.size(), duplicates,
                System.currentTimeMillis() - startedAtMillis);
    }

    private void processDimensionGroup(List<ImageInfo> images,
                                       Map<Path, Path> duplicates,
                                       ExecutorService executor) {
        images.sort(Comparator.comparing(
                image -> image.getPath().toAbsolutePath().toString().toLowerCase(Locale.ROOT)));
        Map<String, ImageInfo> originalByHash = new LinkedHashMap<>();
        int windowSize = workerCount * 4;
        for (int offset = 0; offset < images.size(); offset += windowSize) {
            int end = Math.min(offset + windowSize, images.size());
            Map<ImageInfo, Future<String>> tasks = new LinkedHashMap<>();
            for (ImageInfo image : images.subList(offset, end)) {
                tasks.put(image, executor.submit(() -> getOrComputePixelHash(image)));
            }
            for (ImageInfo image : images.subList(offset, end)) {
                try {
                    String hash = tasks.get(image).get();
                    image.setPixelHash(hash);
                    ImageInfo original = originalByHash.putIfAbsent(hash, image);
                    if (original != null) {
                        duplicates.put(image.getPath(), original.getPath());
                        logger.info("Duplicate found: [{}] -> Duplicate of [{}]",
                                image.getPath().getFileName(), original.getPath().getFileName());
                    }
                } catch (InterruptedException | ExecutionException e) {
                    if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                    logger.warn("Could not calculate pixel hash for: {}", image.getPath(), e);
                }
            }
        }
    }

    private String getOrComputePixelHash(ImageInfo imageInfo) throws IOException {
        Path path = imageInfo.getPath();
        long modifiedMillis = java.nio.file.Files.getLastModifiedTime(path).toMillis();
        Optional<String> cached = fingerprintCache.get(path, imageInfo.getFileSize(), modifiedMillis,
                MediaKind.IMAGE_RGB, imageInfo.getWidth(), imageInfo.getHeight());
        if (cached.isPresent()) {
            return cached.get();
        }

        String hash = computePixelHash(path);
        fingerprintCache.put(path, imageInfo.getFileSize(), modifiedMillis,
                MediaKind.IMAGE_RGB, imageInfo.getWidth(), imageInfo.getHeight(), hash);
        return hash;
    }

    /**
     * Compute a SHA-256 hash of RGB values (ignoring alpha channel and metadata).
     */
    private String computePixelHash(Path path) throws IOException {
        BufferedImage image = ImageIO.read(path.toFile());
        if (image == null) {
            throw new IOException("Failed to load image for hashing: " + path);
        }

        int width = image.getWidth();
        int height = image.getHeight();
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");

            // Hash one row at a time. Memory is O(width), not O(width * height).
            int[] pixelRow = new int[width];
            byte[] rgbRow = new byte[width * 3];
            for (int y = 0; y < height; y++) {
                image.getRGB(0, y, width, 1, pixelRow, 0, width);
                int bufferIndex = 0;
                for (int pixel : pixelRow) {
                    rgbRow[bufferIndex++] = (byte) ((pixel >> 16) & 0xFF);
                    rgbRow[bufferIndex++] = (byte) ((pixel >> 8) & 0xFF);
                    rgbRow[bufferIndex++] = (byte) (pixel & 0xFF);
                }
                digest.update(rgbRow);
            }
            byte[] encodedHash = digest.digest();

            // Convert to hex string
            StringBuilder hexString = new StringBuilder(2 * encodedHash.length);
            for (byte b : encodedHash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) {
                    hexString.append('0');
                }
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256 algorithm is missing from System", e);
        }
    }

    /**
     * Statistics result returned by DuplicateFinder.
     */
    public record DuplicateSearchResult(
            int scannedFileCount,
            int dimensionGroupCount,
            Map<Path, Path> duplicateToOriginalMap,
            long elapsedTimeMillis
    ) {}
}
