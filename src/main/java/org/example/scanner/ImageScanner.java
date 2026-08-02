package org.example.scanner;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Scans directories recursively for supported image file formats.
 */
public class ImageScanner {
    private static final Logger logger = LoggerFactory.getLogger(ImageScanner.class);
    private static final Set<String> SUPPORTED_EXTENSIONS = Set.of("jpg", "jpeg", "png", "bmp");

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

        try (Stream<Path> stream = Files.walk(sourceDirectory)) {
            return stream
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
                    .filter(this::isSupportedExtension)
                    .collect(Collectors.toList());
        }
    }

    private boolean isSupportedExtension(Path path) {
        String fileName = path.getFileName().toString().toLowerCase();
        int dotIndex = fileName.lastIndexOf('.');
        if (dotIndex == -1 || dotIndex == fileName.length() - 1) {
            return false;
        }
        String extension = fileName.substring(dotIndex + 1);
        return SUPPORTED_EXTENSIONS.contains(extension);
    }
}
