package org.example.comparator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;

/**
 * Responsible for comparing the pixel data of two image files.
 */
public class ImageComparator {
    private static final Logger logger = LoggerFactory.getLogger(ImageComparator.class);

    /**
     * Compares the RGB pixel values of two images.
     * Dimensions must be identical, and all pixels must match on the RGB channels (ignoring alpha and metadata).
     *
     * @param path1 path of the first image
     * @param path2 path of the second image
     * @return true if the RGB pixels are identical; false otherwise
     * @throws IOException if either file cannot be read
     */
    public boolean haveSamePixels(Path firstImagePath, Path secondImagePath) throws IOException {
        BufferedImage firstImage = ImageIO.read(firstImagePath.toFile());
        BufferedImage secondImage = ImageIO.read(secondImagePath.toFile());

        if (firstImage == null || secondImage == null) {
            throw new IOException("Failed to load image content for: "
                    + (firstImage == null ? firstImagePath : secondImagePath));
        }

        int firstWidth = firstImage.getWidth();
        int firstHeight = firstImage.getHeight();
        int secondWidth = secondImage.getWidth();
        int secondHeight = secondImage.getHeight();

        if (firstWidth != secondWidth || firstHeight != secondHeight) {
            return false;
        }

        int[] firstPixels = new int[firstWidth * firstHeight];
        int[] secondPixels = new int[secondWidth * secondHeight];

        firstImage.getRGB(0, 0, firstWidth, firstHeight, firstPixels, 0, firstWidth);
        secondImage.getRGB(0, 0, secondWidth, secondHeight, secondPixels, 0, secondWidth);

        // Compare all pixels on RGB channels (masking out alpha channel)
        for (int pixelIndex = 0; pixelIndex < firstPixels.length; pixelIndex++) {
            if ((firstPixels[pixelIndex] & 0x00FFFFFF) != (secondPixels[pixelIndex] & 0x00FFFFFF)) {
                return false;
            }
        }
        return true;
    }
}
