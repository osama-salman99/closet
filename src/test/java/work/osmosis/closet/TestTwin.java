package work.osmosis.closet;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import javax.imageio.ImageIO;
import work.osmosis.closet.domain.TwinPicture;
import work.osmosis.closet.domain.TwinPictureRepository;

/** The owner's one twin, as the server's inbox leaves it: Closet itself never draws a twin. */
final class TestTwin {

    private TestTwin() {
    }

    static byte[] jpeg(Color colour) {
        BufferedImage image = new BufferedImage(48, 64, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(colour);
        g.fillRect(0, 0, 48, 64);
        g.dispose();
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "jpg", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static TwinPicture give(TwinPictureRepository twins, Pictures pictures) {
        TwinPicture twin = new TwinPicture(pictures.save(jpeg(Color.GRAY), "jpg"));
        twin.setChosen(true);
        return twins.save(twin);
    }
}
