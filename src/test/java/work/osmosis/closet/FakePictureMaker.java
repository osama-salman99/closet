package work.osmosis.closet;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import work.osmosis.closet.ai.PictureMaker;

/**
 * Stands in for Cloudflare in the tests: answers a real (plain-coloured) JPEG of the right size at once,
 * remembers what it was asked, and can be told to refuse like the real one does.
 */
public class FakePictureMaker implements PictureMaker {

    public record Asked(String prompt, long seed, int pictures) {
    }

    public final List<Asked> asked = new ArrayList<>();
    /** null: answer a picture; otherwise thrown instead. */
    public RuntimeException refuse;
    private int shade;

    @Override
    public synchronized byte[] make(String prompt, long seed, List<byte[]> images) {
        asked.add(new Asked(prompt, seed, images.size()));
        if (refuse != null) {
            throw refuse;
        }
        try {
            BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
            var g = image.createGraphics();
            g.setColor(new Color(40 + (shade++ * 37) % 200, 90, 140));
            g.fillRect(0, 0, WIDTH, HEIGHT);
            g.dispose();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "jpg", out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public void reset() {
        asked.clear();
        refuse = null;
    }

    @TestConfiguration
    public static class Config {
        @Bean
        @Primary
        FakePictureMaker fakePictureMaker() {
            return new FakePictureMaker();
        }
    }
}
