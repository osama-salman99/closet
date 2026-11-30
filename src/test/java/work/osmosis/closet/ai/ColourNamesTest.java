package work.osmosis.closet.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Color;
import java.awt.image.BufferedImage;
import org.junit.jupiter.api.Test;

/** A garment's photo is given the everyday name of its main colour. */
class ColourNamesTest {

    private static BufferedImage on(Color back, Color garment) {
        BufferedImage image = new BufferedImage(600, 800, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        g.setColor(back);
        g.fillRect(0, 0, 600, 800);
        g.setColor(garment);
        g.fillRect(120, 130, 360, 540);
        g.dispose();
        return image;
    }

    @Test
    void everydayColoursGetEverydayNames() {
        assertThat(ColourNames.name(22, 40, 92)).isEqualTo("navy blue");
        assertThat(ColourNames.name(30, 80, 45)).isEqualTo("dark green");
        assertThat(ColourNames.name(178, 34, 34)).isEqualTo("red");
        assertThat(ColourNames.name(92, 20, 30)).isEqualTo("burgundy");
        assertThat(ColourNames.name(128, 82, 40)).isEqualTo("brown");
        assertThat(ColourNames.name(214, 190, 160)).isEqualTo("beige");
        assertThat(ColourNames.name(15, 15, 17)).isEqualTo("black");
        assertThat(ColourNames.name(250, 250, 248)).isEqualTo("white");
        assertThat(ColourNames.name(128, 128, 130)).isEqualTo("grey");
        assertThat(ColourNames.name(60, 62, 66)).isEqualTo("charcoal grey");
        assertThat(ColourNames.name(110, 110, 50)).isEqualTo("olive");
        assertThat(ColourNames.name(200, 160, 30)).isEqualTo("mustard yellow");
        assertThat(ColourNames.name(150, 190, 235)).isEqualTo("light blue");
        assertThat(ColourNames.name(70, 110, 190)).isEqualTo("blue");
    }

    @Test
    void theGarmentIsNamedNotWhatIsBehindIt() {
        assertThat(ColourNames.of(on(Color.WHITE, new Color(22, 40, 92)))).isEqualTo("navy blue");
        // A grey studio wall, a white shirt.
        assertThat(ColourNames.of(on(new Color(150, 150, 150), new Color(250, 250, 250)))).isEqualTo("white");
        // A dark floor, tan shoes.
        assertThat(ColourNames.of(on(new Color(30, 30, 30), new Color(190, 150, 110)))).isEqualTo("tan");
    }

    @Test
    void aCloseUpOfTheFabricIsNamedAsAWhole() {
        assertThat(ColourNames.of(on(new Color(30, 80, 45), new Color(30, 80, 45)))).isEqualTo("dark green");
    }
}
