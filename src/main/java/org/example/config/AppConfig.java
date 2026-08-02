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
}
