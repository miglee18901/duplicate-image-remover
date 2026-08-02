package org.example.reporter;

/**
 * Functional interface to receive progress updates.
 */
@FunctionalInterface
public interface ProgressListener {
    /**
     * Called to report progress on an operation.
     *
     * @param message description of the current task
     * @param current current item count
     * @param total   total items to process
     */
    void onProgress(String message, int current, int total);
}
