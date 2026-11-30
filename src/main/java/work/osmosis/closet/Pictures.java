package work.osmosis.closet;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Every picture the app keeps (twins, places, looks, garment cards), one file each under data/pictures,
 * shared by both running copies and kept across releases. A picture never changes once written: a new
 * one gets a new name, so the phone may keep each for good.
 */
@Component
public class Pictures {

    private final Path dir;

    public Pictures(@Value("${closet.data-dir:./data}") String dataDir) {
        this.dir = Path.of(dataDir, "pictures");
    }

    /** Saves the bytes under a new name and returns it. */
    public String save(byte[] bytes, String extension) {
        try {
            Files.createDirectories(dir);
            String name = UUID.randomUUID() + "." + extension;
            Files.write(dir.resolve(name), bytes);
            return name;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public Path file(String name) {
        return dir.resolve(name);
    }

    public byte[] read(String name) {
        try {
            return Files.readAllBytes(dir.resolve(name));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void delete(String name) {
        if (name == null) {
            return;
        }
        try {
            Files.deleteIfExists(dir.resolve(name));
        } catch (IOException e) {
            // A file left behind costs a little disk; it must not stop the change itself.
        }
    }
}
