package org.example;

import org.example.comparator.ImageComparator;
import org.example.config.AppConfig;
import org.example.finder.DuplicateFinder;
import org.example.finder.DuplicateFinder.DuplicateSearchResult;
import org.example.reporter.ConsoleReporter;
import org.example.scanner.ImageScanner;
import org.example.service.DuplicateImageMover;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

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
            ImageScanner scanner = new ImageScanner();
            ImageComparator comparator = new ImageComparator();
            DuplicateFinder finder = new DuplicateFinder(comparator);
            DuplicateImageMover duplicateImageMover =
                    new DuplicateImageMover(sourceDirectory, duplicateDirectory);
            ConsoleReporter reporter = new ConsoleReporter();

            // 1. Scan directory
            logger.info("Scanning for images inside: {}", sourceDirectory.toAbsolutePath());
            List<Path> candidateFiles = scanner.scan(sourceDirectory, duplicateDirectory);
            System.out.println("Found " + candidateFiles.size() + " candidate files matching image formats.");

            if (candidateFiles.isEmpty()) {
                System.out.println("No matching image files found to process. Application closing.");
                System.exit(0);
            }

            // 2. Identify duplicates
            logger.info("Analyzing images for dimensions and pixel contents duplicates...");
            DuplicateSearchResult searchResult = finder.findDuplicates(candidateFiles, reporter);

            // 3. Report duplicate pairs discovered
            reporter.reportDuplicatePairs(searchResult.duplicateToOriginalMap());

            // 4. Move duplicates to processing directory
            int movedFileCount = 0;
            if (!searchResult.duplicateToOriginalMap().isEmpty()) {
                logger.info("Moving duplicate images to safety directory: {}",
                        duplicateDirectory.toAbsolutePath());
                int duplicateFileCount = searchResult.duplicateToOriginalMap().size();
                int processedDuplicateCount = 0;

                for (Path duplicatePath : searchResult.duplicateToOriginalMap().keySet()) {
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
            reporter.reportStatistics(searchResult, movedFileCount);

        } catch (Exception e) {
            logger.error("Critical execution failure occurred: {}", e.getMessage(), e);
            System.err.println("Execution failed: " + e.getMessage());
            System.exit(1);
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
