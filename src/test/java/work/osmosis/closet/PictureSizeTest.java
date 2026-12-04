package work.osmosis.closet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

/** A picture too large to unpack in the app's memory is refused before it is unpacked, so it cannot stop the app. */
class PictureSizeTest {

    private static byte[] png(int w, int h) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    @Test
    void aShopsHugePhotoIsLeftOutInsteadOfUnpacked() throws Exception {
        assertThat(ShopLink.asJpeg(png(5000, 5000))).isNull();
    }

    @Test
    void anUploadedHugePhotoIsRefusedWithAReason() throws Exception {
        byte[] huge = png(5000, 5000);
        assertThatThrownBy(() -> Studio.read(huge)).isInstanceOf(ResponseStatusException.class).hasMessageContaining("too large");
    }

    @Test
    void anOrdinaryPhotoStillReads() throws Exception {
        assertThat(Studio.read(png(3000, 4000))).isNotNull();
        assertThat(ShopLink.asJpeg(png(3000, 4000))).isNotNull();
    }
}
