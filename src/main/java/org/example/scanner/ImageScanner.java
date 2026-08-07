package org.example.scanner;

import org.example.catalog.SqliteMediaCatalog;
import org.example.catalog.SqliteMediaCatalog.MediaType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import java.util.ArrayList;

/**
 * Scans directories recursively for supported image file formats.
 */
public class ImageScanner {
    private static final Logger logger = LoggerFactory.getLogger(ImageScanner.class);
    private static final Set<String> SUPPORTED_IMAGE_EXTENSIONS = Set.of("jpg", "jpeg", "png", "bmp");
    private static final Set<String> SUPPORTED_VIDEO_EXTENSIONS = Set.of(
            "mp4", "mkv", "mov", "avi", "wmv", "webm", "m4v", "mpeg", "mpg", "3gp");

    /**
     * Recursively scans the input directory for candidate image files.
     * Excludes files residing in the duplicate target directory.
     *
     * @param sourceDirectory          the directory to scan
     * @param excludedDirectory        the directory path to exclude from the scan, if any
     * @return a list of candidate image file Path objects
     * @throws IOException if an I/O error occurs
     */
    public List<Path> scan(Path sourceDirectory, Path excludedDirectory) throws IOException {
        return scanMedia(sourceDirectory, excludedDirectory).images();
    }

    /**
     * Scans the source tree once and separates supported images and videos.
     */
    public MediaScanResult scanMedia(Path sourceDirectory, Path excludedDirectory) throws IOException {
        if (!Files.exists(sourceDirectory) || !Files.isDirectory(sourceDirectory)) {
            throw new IllegalArgumentException(
                    "Scan directory path does not exist or is not a directory: " + sourceDirectory);
        }

        Path normalizedExcludedDirectory = excludedDirectory != null
                ? excludedDirectory.toAbsolutePath().normalize()
                : null;
        logger.info("Scanning input directory: {}", sourceDirectory.toAbsolutePath().normalize());
        if (normalizedExcludedDirectory != null) {
            logger.debug("Will ignore directory path: {}", normalizedExcludedDirectory);
        }

        List<Path> images = new ArrayList<>();
        List<Path> videos = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(sourceDirectory)) {
            stream
                    .filter(Files::isRegularFile)
                    .filter(path -> {
                        if (normalizedExcludedDirectory != null) {
                            Path absolutePath = path.toAbsolutePath().normalize();
                            if (absolutePath.startsWith(normalizedExcludedDirectory)) {
                                return false; // Ignore files in the duplicates directory
                            }
                        }
                        return true;
                    })
                    .forEach(path -> {
                        String extension = extensionOf(path);
                        if (SUPPORTED_IMAGE_EXTENSIONS.contains(extension)) {
                            images.add(path);
                        } else if (SUPPORTED_VIDEO_EXTENSIONS.contains(extension)) {
                            videos.add(path);
                        }
                    });
        }
        return new MediaScanResult(images, videos);
    }

    /** Streams scan results into SQLite so very large path sets do not remain in heap. */
    public MediaScanCounts scanMedia(Path sourceDirectory, Path excludedDirectory,
                                     SqliteMediaCatalog catalog) throws IOException {
        validateSource(sourceDirectory);
        Path normalizedExcludedDirectory = excludedDirectory != null
                ? excludedDirectory.toAbsolutePath().normalize() : null;

        try (Stream<Path> stream = Files.walk(sourceDirectory)) {
            var iterator = stream.filter(Files::isRegularFile).iterator();
            while (iterator.hasNext()) {
                Path path = iterator.next();
                if (normalizedExcludedDirectory != null
                        && path.toAbsolutePath().normalize().startsWith(normalizedExcludedDirectory)) {
                    continue;
                }
                String extension = extensionOf(path);
                MediaType type = SUPPORTED_IMAGE_EXTENSIONS.contains(extension) ? MediaType.IMAGE
                        : SUPPORTED_VIDEO_EXTENSIONS.contains(extension) ? MediaType.VIDEO : null;
                if (type != null) {
                    catalog.add(path, type, Files.size(path),
                            Files.getLastModifiedTime(path).toMillis());
                }
            }
        }
        catalog.finishScan();
        return new MediaScanCounts(catalog.imageCount(), catalog.videoCount());
    }

    private void validateSource(Path sourceDirectory) {
        if (!Files.exists(sourceDirectory) || !Files.isDirectory(sourceDirectory)) {
            throw new IllegalArgumentException(
                    "Scan directory path does not exist or is not a directory: " + sourceDirectory);
        }
    }

    private String extensionOf(Path path) {
        String fileName = path.getFileName().toString().toLowerCase();
        int dotIndex = fileName.lastIndexOf('.');
        if (dotIndex == -1 || dotIndex == fileName.length() - 1) {
            return "";
        }
        return fileName.substring(dotIndex + 1);
    }

    public record MediaScanResult(List<Path> images, List<Path> videos) {}
    public record MediaScanCounts(int images, int videos) {}
}
