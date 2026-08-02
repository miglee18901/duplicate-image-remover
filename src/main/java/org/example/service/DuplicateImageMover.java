package org.example.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Handles moving duplicate files into the Duplicate directory.
 * Preserves subfolder hierarchies and resolves naming conflicts.
 */
public class DuplicateImageMover {
    private static final Logger logger = LoggerFactory.getLogger(DuplicateImageMover.class);

    private final Path sourceDirectory;
    private final Path duplicateDirectory;

    /**
     * Constructs a DuplicateImageMover.
     *
     * @param sourceDirectory    the root folder originally scanned
     * @param duplicateDirectory the folder to store duplicates
     */
    public DuplicateImageMover(Path sourceDirectory, Path duplicateDirectory) {
        this.sourceDirectory = sourceDirectory.toAbsolutePath().normalize();
        this.duplicateDirectory = duplicateDirectory.toAbsolutePath().normalize();
    }

    /**
     * Moves a duplicate file to the duplicate directory, preserving relative subdirectory structure.
     * If there's an existing file with the same name, standard renaming suffixes (e.g. (1), (2)...) are appended.
     *
     * @param file the duplicate file path to move
     * @return the final target path the file was moved to
     * @throws IOException if any I/O error occurs
     */
    public Path move(Path file) throws IOException {
        Path absoluteSourceFile = file.toAbsolutePath().normalize();

        // Relativize the file's path against the input directory root
        Path relativePath = sourceDirectory.relativize(absoluteSourceFile);

        // Map it directly under the duplicate destination directory
        Path targetPath = duplicateDirectory.resolve(relativePath).normalize();

        // Create missing parent directories
        Path parentDirectory = targetPath.getParent();
        if (parentDirectory != null) {
            Files.createDirectories(parentDirectory);
        }

        // Handle file naming conflicts/collisions
        Path finalTargetPath = resolveUniquePath(targetPath);

        // Perform the move atomic/replace if needed, but here we move
        Files.move(absoluteSourceFile, finalTargetPath);
        logger.debug("Successfully moved: {} -> {}", absoluteSourceFile, finalTargetPath);

        return finalTargetPath;
    }

    /**
     * Appends suffix indexes to targetPath if it already exists in file system.
     */
    private Path resolveUniquePath(Path targetPath) {
        if (!Files.exists(targetPath)) {
            return targetPath;
        }

        Path parent = targetPath.getParent();
        String fileName = targetPath.getFileName().toString();

        String baseName = fileName;
        String extension = "";

        int dotIndex = fileName.lastIndexOf('.');
        if (dotIndex != -1 && dotIndex < fileName.length() - 1) {
            baseName = fileName.substring(0, dotIndex);
            extension = fileName.substring(dotIndex); // E.g., ".png"
        }

        int suffix = 1;
        Path uniquePath;
        do {
            String newName = baseName + " (" + suffix + ")" + extension;
            uniquePath = parent != null ? parent.resolve(newName) : Path.of(newName);
            suffix++;
        } while (Files.exists(uniquePath));

        return uniquePath;
    }
}
