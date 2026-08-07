package org.example.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Responsible for loading the default settings for the tool.
 */
public class AppConfig {
    private static final Logger logger = LoggerFactory.getLogger(AppConfig.class);
    private static final String DEFAULT_CONFIG_PATH = "etc/config.properties";

    private String sourceDirectory = "";
    private String duplicateDirectory = "";
    private String fingerprintCachePath = "etc/fingerprint-cache.db";
    private int imageWorkers = Math.min(4, Runtime.getRuntime().availableProcessors());
    private int videoWorkers = Math.min(2, Runtime.getRuntime().availableProcessors());

    /**
     * Loads settings from the default location (etc/config.properties).
     *
     * @throws IOException if file reading fails
     */
    public void load() throws IOException {
        load(Path.of(DEFAULT_CONFIG_PATH));
    }

    /**
     * Loads settings from a custom properties file.
     *
     * @param configPath path to the config file
     * @throws IOException if reading the file fails
     */
    public void load(Path configPath) throws IOException {
        if (!Files.exists(configPath)) {
            logger.warn("Config file was not found under: {}. Will depend on arguments.", configPath);
            return;
        }

        Properties properties = new Properties();
        try (InputStream input = new FileInputStream(configPath.toFile())) {
            properties.load(input);
            this.sourceDirectory = properties.getProperty("input.dir", "").trim();
            this.duplicateDirectory = properties.getProperty("duplicate.dir", "").trim();
            this.fingerprintCachePath = properties.getProperty(
                    "fingerprint.cache.path", fingerprintCachePath).trim();
            this.imageWorkers = positiveInt(properties, "image.workers", imageWorkers);
            this.videoWorkers = positiveInt(properties, "video.workers", videoWorkers);
            logger.info("Configuration successfully loaded from: {}", configPath.toAbsolutePath().normalize());
        }
    }

    public String getSourceDirectory() {
        return sourceDirectory;
    }

    public void setSourceDirectory(String sourceDirectory) {
        this.sourceDirectory = sourceDirectory;
    }

    public String getDuplicateDirectory() {
        return duplicateDirectory;
    }

    public void setDuplicateDirectory(String duplicateDirectory) {
        this.duplicateDirectory = duplicateDirectory;
    }

    public String getFingerprintCachePath() {
        return fingerprintCachePath;
    }

    public int getImageWorkers() {
        return imageWorkers;
    }

    public int getVideoWorkers() {
        return videoWorkers;
    }

    private int positiveInt(Properties properties, String key, int defaultValue) {
        String value = properties.getProperty(key);
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        try {
            return Math.max(1, Integer.parseInt(value.trim()));
        } catch (NumberFormatException e) {
            logger.warn("Invalid integer for {}: {}. Using {}.", key, value, defaultValue);
            return defaultValue;
        }
    }
}
