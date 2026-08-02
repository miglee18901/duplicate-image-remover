package org.example.model;

import java.nio.file.Path;
import java.util.Objects;

/**
 * Stores information about an image file, including its path, dimensions,
 * file size, and lazily calculated pixel hash.
 */
public class ImageInfo {
    private final Path path;
    private final ImageDimension dimension;
    private final long fileSize;
    private String pixelHash;

    /**
     * Constructs a new ImageInfo.
     *
     * @param path      the path of the image file
     * @param width     the width of the image
     * @param height    the height of the image
     * @param fileSize  the size of the file in bytes
     */
    public ImageInfo(Path path, int width, int height, long fileSize) {
        this.path = Objects.requireNonNull(path);
        this.dimension = new ImageDimension(width, height);
        this.fileSize = fileSize;
    }

    public Path getPath() {
        return path;
    }

    public ImageDimension getDimension() {
        return dimension;
    }

    public int getWidth() {
        return dimension.width();
    }

    public int getHeight() {
        return dimension.height();
    }

    public long getFileSize() {
        return fileSize;
    }

    public String getPixelHash() {
        return pixelHash;
    }

    public void setPixelHash(String pixelHash) {
        this.pixelHash = pixelHash;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        ImageInfo imageInfo = (ImageInfo) o;
        return path.equals(imageInfo.path);
    }

    @Override
    public int hashCode() {
        return Objects.hash(path);
    }

    @Override
    public String toString() {
        return "ImageInfo{" +
                "path=" + path.getFileName() +
                ", dimension=" + dimension +
                ", fileSize=" + fileSize +
                ", hasPixelHash=" + (pixelHash != null) +
                '}';
    }
}
