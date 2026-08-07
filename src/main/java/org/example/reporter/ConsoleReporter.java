package org.example.reporter;

import org.example.finder.DuplicateFinder.DuplicateSearchResult;
import org.example.finder.DuplicateVideoFinder.DuplicateVideoSearchResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.Map;

/**
 * Handles displaying progress updates, duplicate pairs, and final execution metrics to the console.
 */
public class ConsoleReporter implements ProgressListener {
    private static final Logger logger = LoggerFactory.getLogger(ConsoleReporter.class);

    @Override
    public void onProgress(String message, int current, int total) {
        double percentage = (total > 0) ? ((double) current / total) * 100 : 0;
        // Print progress line with a carriage return to show dynamic update in terminal
        System.out.printf("\r[PROGRESS] %-60s | %d/%d (%.1f%%)", message, current, total, percentage);
        if (current == total) {
            System.out.println(); // New line when done
        }
    }

    /**
     * Prints details of all duplicate image pairs detected.
     *
     * @param duplicateToOriginalMap the map container mapping duplicates to originals
     */
    public void reportDuplicatePairs(Map<Path, Path> duplicateToOriginalMap) {
        System.out.println("\n----------------------------------------------------------------------");
        System.out.println("DETAILED DUPLICATE IDENTIFICATION:");
        System.out.println("----------------------------------------------------------------------");
        if (duplicateToOriginalMap.isEmpty()) {
            System.out.println("No duplicate images detected.");
        } else {
            int index = 0;
            for (Map.Entry<Path, Path> entry : duplicateToOriginalMap.entrySet()) {
                index++;
                System.out.printf("[%d] DUPLICATE: %s\n    ORIGINAL : %s\n\n",
                        index,
                        entry.getKey().toAbsolutePath().normalize(),
                        entry.getValue().toAbsolutePath().normalize()
                );
            }
        }
        System.out.println("----------------------------------------------------------------------\n");
    }

    /**
     * Prints complete statistics of the run inside console.
     *
     * @param result          the result containing original dimensions and stats
     * @param movedFilesCount count of files moved successfully to Duplicates directory
     */
    public void reportStatistics(DuplicateSearchResult result, int movedFileCount) {
        reportStatistics(result, null, movedFileCount);
    }

    public void reportStatistics(DuplicateSearchResult result,
                                 DuplicateVideoSearchResult videoResult,
                                 int movedFileCount) {
        long durationMillis = result.elapsedTimeMillis();
        if (videoResult != null) {
            durationMillis += videoResult.elapsedTimeMillis();
        }
        long minutes = (durationMillis / 1000) / 60;
        long seconds = (durationMillis / 1000) % 60;
        long milliseconds = durationMillis % 1000;

        System.out.println("======================================================================");
        System.out.println("                         EXECUTION STATISTICS");
        System.out.println("======================================================================");
        int videoCount = videoResult != null ? videoResult.scannedFileCount() : 0;
        int videoDuplicates = videoResult != null ? videoResult.duplicateToOriginalMap().size() : 0;
        System.out.printf(" * Image Files Scanned        : %d\n", result.scannedFileCount());
        System.out.printf(" * Video Files Scanned        : %d\n", videoCount);
        System.out.printf(" * Resolution Groups Analyzed : %d\n", result.dimensionGroupCount());
        System.out.printf(" * Duplicate Images Detected  : %d\n", result.duplicateToOriginalMap().size());
        System.out.printf(" * Duplicate Videos Detected  : %d\n", videoDuplicates);
        System.out.printf(" * Files Safely Relocated     : %d\n", movedFileCount);
        System.out.printf(" * Total Processing Duration  : %d min %d sec %d ms\n",
                minutes, seconds, milliseconds);
        System.out.println("======================================================================\n");
    }
}
