package org.example;

import org.example.cache.FingerprintCache;
import org.example.cache.SqliteFingerprintCache;
import org.example.catalog.SqliteMediaCatalog;
import org.example.comparator.ImageComparator;
import org.example.config.AppConfig;
import org.example.finder.DuplicateFinder;
import org.example.finder.DuplicateFinder.DuplicateSearchResult;
import org.example.finder.DuplicateVideoFinder;
import org.example.finder.DuplicateVideoFinder.DuplicateVideoSearchResult;
import org.example.reporter.ConsoleReporter;
import org.example.scanner.ImageScanner;
import org.example.service.DuplicateImageMover;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Main entry point for the Duplicate Image Remover tool.
 */
public class Main {
    private static Logger logger;

    public static void main(String[] args) {
        // Initialize logging context from etc/logback.xml
        initLoggerConfig();
        logger = LoggerFactory.getLogger(Main.class);

        logger.info("Initializing Duplicate Image Remover...");

        // Load config from etc/config.properties
        AppConfig config = new AppConfig();
        try {
            config.load();
        } catch (IOException e) {
            logger.warn("Could not load configuration file etc/config.properties. Proceeding with command arguments or defaults.", e);
        }

        // Support command-line overrides
        if (args.length >= 1) {
            config.setSourceDirectory(args[0]);
        }
        if (args.length >= 2) {
            config.setDuplicateDirectory(args[1]);
        }

        String sourceDirectoryValue = config.getSourceDirectory();
        String duplicateDirectoryValue = config.getDuplicateDirectory();

        if (sourceDirectoryValue.isEmpty() || duplicateDirectoryValue.isEmpty()) {
            System.out.println("======================================================================");
            System.out.println("                       Duplicate Image Remover");
            System.out.println("======================================================================");
            System.out.println("Usage:");
            System.out.println("  1. Configure properties in: etc/config.properties");
            System.out.println("  2. Run via command-line:");
            System.out.println("     java -jar duplicate-image-remover.jar <input_directory> <duplicate_directory>");
            System.out.println();
            System.out.println("Current Configuration Properties:");
            System.out.println("  input.dir     = \"" + sourceDirectoryValue + "\"");
            System.out.println("  duplicate.dir = \"" + duplicateDirectoryValue + "\"");
            System.out.println("======================================================================\n");
            System.err.println("Error: Both input directory and duplicate directory must be specified.");
            System.exit(1);
        }

        Path sourceDirectory = Path.of(sourceDirectoryValue);
        Path duplicateDirectory = Path.of(duplicateDirectoryValue);

        if (!Files.exists(sourceDirectory) || !Files.isDirectory(sourceDirectory)) {
            System.err.println("Error: Input directory does not exist or is not a directory: "
                    + sourceDirectory.toAbsolutePath());
            System.exit(1);
        }

        // Validate that source and destination are not identical
        if (sourceDirectory.toAbsolutePath().normalize()
                .equals(duplicateDirectory.toAbsolutePath().normalize())) {
            System.err.println("Error: Input directory and duplicate directory cannot be the same!");
            System.exit(1);
        }

        try {
            FingerprintCache fingerprintCache = createFingerprintCache(config);
            try (fingerprintCache) {
            ImageScanner scanner = new ImageScanner();
            ImageComparator comparator = new ImageComparator();
            DuplicateFinder finder = new DuplicateFinder(
                    comparator, fingerprintCache, config.getImageWorkers());
            DuplicateVideoFinder videoFinder = new DuplicateVideoFinder(
                    fingerprintCache, config.getVideoWorkers());
            DuplicateImageMover duplicateImageMover =
                    new DuplicateImageMover(sourceDirectory, duplicateDirectory);
            ConsoleReporter reporter = new ConsoleReporter();

            // 1. Scan directory
            logger.info("Scanning for images inside: {}", sourceDirectory.toAbsolutePath());
            DuplicateSearchResult searchResult;
            DuplicateVideoSearchResult videoSearchResult;
            SqliteMediaCatalog mediaCatalog = createMediaCatalog(config);
            try (mediaCatalog) {
                if (mediaCatalog != null) {
                    ImageScanner.MediaScanCounts counts = scanner.scanMedia(
                            sourceDirectory, duplicateDirectory, mediaCatalog);
                    System.out.printf("Found %d images and %d videos matching supported formats.%n",
                            counts.images(), counts.videos());
                    logger.info("Analyzing images for dimensions and pixel contents duplicates...");
                    searchResult = finder.findDuplicates(mediaCatalog, reporter);
                    logger.info("Analyzing videos for byte-identical duplicates...");
                    videoSearchResult = videoFinder.findDuplicates(mediaCatalog, reporter);
                } else {
                    ImageScanner.MediaScanResult mediaFiles = scanner.scanMedia(
                            sourceDirectory, duplicateDirectory);
                    List<Path> candidateFiles = mediaFiles.images();
                    List<Path> candidateVideos = mediaFiles.videos();
                    System.out.printf("Found %d images and %d videos matching supported formats.%n",
                            candidateFiles.size(), candidateVideos.size());
                    logger.info("Analyzing images for dimensions and pixel contents duplicates...");
                    searchResult = finder.findDuplicates(candidateFiles, reporter);
                    logger.info("Analyzing videos for byte-identical duplicates...");
                    videoSearchResult = videoFinder.findDuplicates(candidateVideos, reporter);
                }
            }

            Map<Path, Path> allDuplicates = new LinkedHashMap<>();
            allDuplicates.putAll(searchResult.duplicateToOriginalMap());
            allDuplicates.putAll(videoSearchResult.duplicateToOriginalMap());

            // 3. Report duplicate pairs discovered
            reporter.reportDuplicatePairs(allDuplicates);

            // 4. Move duplicates to processing directory
            int movedFileCount = 0;
            if (!allDuplicates.isEmpty()) {
                logger.info("Moving duplicate media to safety directory: {}",
                        duplicateDirectory.toAbsolutePath());
                int duplicateFileCount = allDuplicates.size();
                int processedDuplicateCount = 0;

                for (Path duplicatePath : allDuplicates.keySet()) {
                    processedDuplicateCount++;
                    reporter.onProgress(
                            "Moving duplicates", processedDuplicateCount, duplicateFileCount);
                    try {
                        duplicateImageMover.move(duplicatePath);
                        movedFileCount++;
                    } catch (IOException e) {
                        logger.error("Failed to move duplicate file: {} Error: {}",
                                duplicatePath, e.getMessage(), e);
                    }
                }
            }

            // 5. Final Statistics Reporting
            reporter.reportStatistics(searchResult, videoSearchResult, movedFileCount);
            }

        } catch (Exception e) {
            logger.error("Critical execution failure occurred: {}", e.getMessage(), e);
            System.err.println("Execution failed: " + e.getMessage());
            System.exit(1);
        }
    }

    private static FingerprintCache createFingerprintCache(AppConfig config) {
        try {
            FingerprintCache cache = new SqliteFingerprintCache(
                    Path.of(config.getFingerprintCachePath()));
            logger.info("Fingerprint cache enabled: {}", config.getFingerprintCachePath());
            return cache;
        } catch (Exception e) {
            logger.warn("Fingerprint cache unavailable; continuing without cache: {}", e.getMessage());
            return FingerprintCache.disabled();
        }
    }

    private static SqliteMediaCatalog createMediaCatalog(AppConfig config) {
        try {
            SqliteMediaCatalog catalog = new SqliteMediaCatalog(
                    Path.of(config.getFingerprintCachePath()));
            logger.info("Disk-backed media grouping enabled");
            return catalog;
        } catch (Exception e) {
            logger.warn("Disk-backed grouping unavailable; using in-memory grouping: {}", e.getMessage());
            return null;
        }
    }

    private static void initLoggerConfig() {
        Path logbackXml = Path.of("etc/logback.xml");
        if (Files.exists(logbackXml)) {
            try {
                ch.qos.logback.classic.LoggerContext context =
                        (ch.qos.logback.classic.LoggerContext) org.slf4j.LoggerFactory.getILoggerFactory();
                ch.qos.logback.classic.joran.JoranConfigurator configurator =
                        new ch.qos.logback.classic.joran.JoranConfigurator();
                configurator.setContext(context);
                context.reset();
                configurator.doConfigure(logbackXml.toFile());
            } catch (Exception e) {
                System.err.println("Could not configure logback from etc/logback.xml: " + e.getMessage());
            }
        }
    }
}
