package work.osmosis.closet.web;

import eu.osmosis.auth.core.RequiresPrivilege;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import work.osmosis.closet.Pictures;

/** A stored picture by its file name. The name changes with every new picture, so the phone may keep it for good. */
@RestController
public class PictureController {

    private final Pictures pictures;

    public PictureController(Pictures pictures) {
        this.pictures = pictures;
    }

    @GetMapping("/pictures/{name:[0-9a-f-]{36}\\.(?:jpg|png)}")
    @RequiresPrivilege("closet:view")
    public ResponseEntity<byte[]> read(@PathVariable String name) throws IOException {
        Path file = pictures.file(name);
        if (!Files.isRegularFile(file)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return ResponseEntity.ok()
                .contentType(name.endsWith(".png") ? MediaType.IMAGE_PNG : MediaType.IMAGE_JPEG)
                .cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePrivate().immutable())
                .body(Files.readAllBytes(file));
    }

    /**
     * A look's clip. Answered as a file, so a phone can ask for parts of it (iPhones play no video they cannot
     * fetch in ranges).
     */
    @GetMapping("/pictures/{name:[0-9a-f-]{36}\\.mp4}")
    @RequiresPrivilege("closet:view")
    public ResponseEntity<Resource> clip(@PathVariable String name) {
        Path file = pictures.file(name);
        if (!Files.isRegularFile(file)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("video/mp4"))
                .cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePrivate().immutable())
                .body(new FileSystemResource(file));
    }
}
