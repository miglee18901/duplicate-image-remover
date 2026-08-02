package org.example.finder;

import org.example.comparator.ImageComparator;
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

/**
 * Core business orchestrator that finds duplicate images by dimensions and RGB pixel values.
 */
public class DuplicateFinder {
    private static final Logger logger = LoggerFactory.getLogger(DuplicateFinder.class);

    private final ImageComparator comparator;

    public DuplicateFinder(ImageComparator comparator) {
        this.comparator = Objects.requireNonNull(comparator);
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

            // Sort files alphabetically to ensure "first found" is deterministic
            imagesWithSameDimensions.sort(Comparator.comparing(
                    image -> image.getPath().toAbsolutePath().toString().toLowerCase(Locale.ROOT)));

            Map<String, List<ImageInfo>> hashGroups = new LinkedHashMap<>();

            for (ImageInfo currentImage : imagesWithSameDimensions) {
                try {
                    String pixelHash = computePixelHash(currentImage.getPath());
                    currentImage.setPixelHash(pixelHash);

                    boolean isDuplicate = false;
                    if (hashGroups.containsKey(pixelHash)) {
                        // Confirm identical pixel values with comparison
                        for (ImageInfo originalCandidate : hashGroups.get(pixelHash)) {
                            if (comparator.haveSamePixels(originalCandidate.getPath(), currentImage.getPath())) {
                                duplicateToOriginalMap.put(currentImage.getPath(), originalCandidate.getPath());
                                isDuplicate = true;
                                logger.info("Duplicate found: [{}] -> Duplicate of [{}]", 
                                        currentImage.getPath().getFileName(),
                                        originalCandidate.getPath().getFileName());
                                break;
                            }
                        }
                    }

                    if (!isDuplicate) {
                        hashGroups.computeIfAbsent(pixelHash, ignored -> new ArrayList<>()).add(currentImage);
                    }
                } catch (IOException e) {
                    logger.warn("Could not read pixel content to calculate hash for: {}", currentImage.getPath(), e);
                }
            }
        }

        long elapsedTimeMillis = System.currentTimeMillis() - startedAtMillis;
        return new DuplicateSearchResult(
                scannedFileCount, totalDimensionGroups, duplicateToOriginalMap, elapsedTimeMillis);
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
        int[] pixels = new int[width * height];
        image.getRGB(0, 0, width, height, pixels, 0, width);

        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            
            // Allocate a buffer representing 3 bytes per pixel (R, G, B)
            byte[] rgbBuffer = new byte[width * height * 3];
            int bufferIndex = 0;
            for (int pixel : pixels) {
                rgbBuffer[bufferIndex++] = (byte) ((pixel >> 16) & 0xFF); // Red
                rgbBuffer[bufferIndex++] = (byte) ((pixel >> 8) & 0xFF);  // Green
                rgbBuffer[bufferIndex++] = (byte) (pixel & 0xFF);         // Blue
            }
            
            digest.update(rgbBuffer);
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
