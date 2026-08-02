package org.example;

import org.example.comparator.ImageComparator;
import org.example.finder.DuplicateFinder;
import org.example.finder.DuplicateFinder.DuplicateSearchResult;
import org.example.scanner.ImageScanner;
import org.example.service.DuplicateImageMover;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DuplicateImageRemoverTest {

    @TempDir
    Path tempDir;

    private Path inputDir;
    private Path duplicateDir;

    @BeforeEach
    public void setUp() throws IOException {
        inputDir = tempDir.resolve("input");
        duplicateDir = tempDir.resolve("duplicate");

        Files.createDirectories(inputDir);
        Files.createDirectories(duplicateDir);
    }

    @AfterEach
    public void tearDown() {
        // Cleaned up automatically by @TempDir
    }

    @Test
    void completePipelineFindsAndMovesDuplicateImages() throws IOException {
        // Create sample images:
        // 1. img1: 100x100 RED
        Path img1 = createColoredImage(inputDir, "img1.png", 100, 100, Color.RED);

        // 2. img2: 100x100 RED (exact duplicate of img1)
        Path img2 = createColoredImage(inputDir, "img2.png", 100, 100, Color.RED);

        // 3. img3: 100x100 BLUE (different color, same dimension, NOT duplicate)
        Path img3 = createColoredImage(inputDir, "img3.png", 100, 100, Color.BLUE);

        // 4. img4: 200x200 RED (different size, same color, NOT duplicate)
        Path img4 = createColoredImage(inputDir, "img4.png", 200, 200, Color.RED);

        // 5. sub/img5: 100x100 RED (inside subdirectory, duplicate of img1 & img2)
        Path subDir = inputDir.resolve("sub");
        Files.createDirectories(subDir);
        Path img5 = createColoredImage(subDir, "img5.png", 100, 100, Color.RED);

        // 6. txtFile: a text file to ensure the scanner ignores it
        Path txtFile = inputDir.resolve("test.txt");
        Files.writeString(txtFile, "This is not an image");

        // ----------------- TEST SCANNER -----------------
        ImageScanner scanner = new ImageScanner();
        List<Path> scannedFiles = scanner.scan(inputDir, duplicateDir);
        
        // Sort scanned fields to ensure assertions are deterministic
        scannedFiles.sort(Comparator.comparing(Path::toString));

        assertEquals(5, scannedFiles.size(), "Should find 5 valid images (img1, img2, img3, img4, sub/img5) and skip the text file.");
        assertTrue(scannedFiles.contains(img1));
        assertTrue(scannedFiles.contains(img2));
        assertTrue(scannedFiles.contains(img3));
        assertTrue(scannedFiles.contains(img4));
        assertTrue(scannedFiles.contains(img5));

        // ----------------- TEST COMPARATOR -----------------
        ImageComparator comparator = new ImageComparator();
        // Compare same pixel content
        assertTrue(comparator.haveSamePixels(img1, img2));
        // Compare different pixel content (same size)
        assertFalse(comparator.haveSamePixels(img1, img3));

        // ----------------- TEST FINDER -----------------
        DuplicateFinder finder = new DuplicateFinder(comparator);
        DuplicateSearchResult result = finder.findDuplicates(scannedFiles, (message, current, total) -> {});

        // Expected duplicates mapping:
        // img1, img2, img5 are 100x100 RED.
        // Since we sort alphabetically:
        // img1: .../input/img1.png
        // img2: .../input/img2.png
        // img5: .../input/sub/img5.png
        // Lexicographically: img1 < img2 < sub/img5
        // So img1 is the main original image.
        // img2 and img5 are duplicates of img1.
        
        Map<Path, Path> dupMap = result.duplicateToOriginalMap();
        assertEquals(2, dupMap.size(), "Should detect exactly 2 duplicate files.");
        
        // img2 should map to img1 as original
        assertEquals(img1.toAbsolutePath().normalize(), dupMap.get(img2).toAbsolutePath().normalize());
        // img5 should map to img1 as original
        assertEquals(img1.toAbsolutePath().normalize(), dupMap.get(img5).toAbsolutePath().normalize());

        // ----------------- TEST MOVE SERVICE -----------------
        DuplicateImageMover duplicateImageMover = new DuplicateImageMover(inputDir, duplicateDir);
        
        // Move img2 (duplicate of img1, in root input folder)
        Path movedImg2 = duplicateImageMover.move(img2);
        // Verify relative path is preserved: duplicate/img2.png
        Path expectedImg2Path = duplicateDir.resolve("img2.png");
        assertEquals(expectedImg2Path.toAbsolutePath().normalize(), movedImg2.toAbsolutePath().normalize());
        assertTrue(Files.exists(expectedImg2Path));
        assertFalse(Files.exists(img2)); // Moved, so source file must be gone!

        // Move img5 (duplicate of img1, in input/sub/img5.png)
        Path movedImg5 = duplicateImageMover.move(img5);
        // Verify subfolder structure is preserved: duplicate/sub/img5.png
        Path expectedImg5Path = duplicateDir.resolve("sub").resolve("img5.png");
        assertEquals(expectedImg5Path.toAbsolutePath().normalize(), movedImg5.toAbsolutePath().normalize());
        assertTrue(Files.exists(expectedImg5Path));
        assertFalse(Files.exists(img5)); // Source gone

        // ----------------- TEST RENAME CONFLIC ON MOVE -----------------
        // Create another image at input/img2.png (same filename) and run move.
        // If we move it, it should rename it to "img2 (1).png" because "img2.png" already exists in duplicateDir.
        Path newImg2 = createColoredImage(inputDir, "img2.png", 100, 100, Color.GREEN);
        Path relocatedNewImg2 = duplicateImageMover.move(newImg2);
        
        Path expectedRelocatedNewImg2 = duplicateDir.resolve("img2 (1).png");
        assertEquals(expectedRelocatedNewImg2.toAbsolutePath().normalize(), relocatedNewImg2.toAbsolutePath().normalize());
        assertTrue(Files.exists(expectedRelocatedNewImg2));
        assertFalse(Files.exists(newImg2));
    }

    private Path createColoredImage(Path parent, String name, int w, int h, Color color) throws IOException {
        Path path = parent.resolve(name);
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g2d = image.createGraphics();
        g2d.setColor(color);
        g2d.fillRect(0, 0, w, h);
        g2d.dispose();
        ImageIO.write(image, "png", path.toFile());
        return path;
    }
}
