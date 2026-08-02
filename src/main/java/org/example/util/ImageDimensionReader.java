package org.example.util;

import org.example.model.ImageDimension;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Iterator;

/**
 * Utility for reading image dimensions efficiently without loading the entire pixel data.
 */
public class ImageDimensionReader {
    private static final Logger logger = LoggerFactory.getLogger(ImageDimensionReader.class);

    /**
     * Reads the dimension of an image. Tries to use metadata reader first (fast),
     * and falls back to full reading if that fails.
     *
     * @param path the path of the image file
     * @return the ImageDimension, or null if the file cannot be read as an image
     */
    public static ImageDimension readDimension(Path path) {
        // Method 1: Lightweight reader via ImageInputStream
        try (ImageInputStream in = ImageIO.createImageInputStream(path.toFile())) {
            if (in != null) {
                Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
                if (readers.hasNext()) {
                    ImageReader reader = readers.next();
                    try {
                        reader.setInput(in);
                        int width = reader.getWidth(0);
                        int height = reader.getHeight(0);
                        if (width > 0 && height > 0) {
                            return new ImageDimension(width, height);
                        }
                    } finally {
                        reader.dispose();
                    }
                }
            }
        } catch (Exception e) {
            logger.debug("Lightweight dimension parsing failed for: {}. Trying fallback.", path, e);
        }

        // Method 2: Fallback to full file decoding
        try {
            BufferedImage image = ImageIO.read(path.toFile());
            if (image != null) {
                return new ImageDimension(image.getWidth(), image.getHeight());
            }
        } catch (IOException e) {
            logger.warn("Could not read image content or dimensions: {}", path, e);
        }

        return null;
    }
}
