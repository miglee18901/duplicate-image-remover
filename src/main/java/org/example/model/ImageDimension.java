package org.example.model;

/**
 * Represents the width and height dimensions of an image.
 *
 * @param width  the width of the image in pixels
 * @param height the height of the image in pixels
 */
public record ImageDimension(int width, int height) {
    @Override
    public String toString() {
        return width + "x" + height;
    }
}
