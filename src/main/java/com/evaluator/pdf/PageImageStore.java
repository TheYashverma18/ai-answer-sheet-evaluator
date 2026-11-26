package com.evaluator.pdf;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Keeps the rendered page images on disk: {@code <data.dir>/pages/<fileHash>/page-<n>.png}.
 *
 * <p>Why: the image sent to Gemini must be exactly the image used for the annotated PDF,
 * otherwise the boxes would not line up. Saving it once also means re-rendering is never
 * needed after a restart.
 */
public class PageImageStore {

    private final Path root;

    public PageImageStore(Path dataDir) {
        this.root = dataDir.resolve("pages");
    }

    public Path pathFor(String fileHash, int pageNo) {
        return root.resolve(fileHash).resolve("page-" + pageNo + ".png");
    }

    /** Saves (or replaces, e.g. after auto-rotation) a page image. PNG keeps it lossless. */
    public Path save(String fileHash, int pageNo, BufferedImage image) {
        Path file = pathFor(fileHash, pageNo);
        try {
            Files.createDirectories(file.getParent());
            ImageIO.write(image, "png", file.toFile());
            return file;
        } catch (IOException e) {
            throw new UncheckedIOException("Could not save page image " + file, e);
        }
    }

    public Optional<BufferedImage> load(String fileHash, int pageNo) {
        Path file = pathFor(fileHash, pageNo);
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(ImageIO.read(file.toFile()));
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read page image " + file, e);
        }
    }
}
