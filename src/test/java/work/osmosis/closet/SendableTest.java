package work.osmosis.closet;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Color;
import java.awt.image.BufferedImage;
import org.junit.jupiter.api.Test;
import work.osmosis.closet.ai.Allowance;

/** A piece's photo goes to the picture maker small, so a look costs less of the day's free pictures. */
class SendableTest {

    private static byte[] photo(int w, int h) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        g.setColor(new Color(150, 60, 70));
        g.fillRect(0, 0, w, h);
        g.dispose();
        return Studio.jpeg(img);
    }

    @Test
    void aLargePhotoIsSentAt512OnItsLongerSide() {
        int[] s = Studio.size(Studio.sendable(photo(768, 1024)));
        assertThat(s).containsExactly(384, 512);
        assertThat(Allowance.cost(768, 1024, java.util.List.of(new int[] {768, 1024}, s))).isLessThanOrEqualTo(100);
    }

    @Test
    void aSmallPhotoGoesAsItIs() {
        byte[] small = photo(300, 400);
        assertThat(Studio.sendable(small)).isSameAs(small);
    }

    @Test
    void theLooksADayStillCoverAFourPieceLook() {
        int[] piece = {512, 512};
        int worst = Allowance.cost(768, 1024, java.util.List.of(new int[] {768, 1024}, piece, piece, piece, piece));
        assertThat(worst).isLessThanOrEqualTo(Allowance.PER_LOOK);
    }
}
