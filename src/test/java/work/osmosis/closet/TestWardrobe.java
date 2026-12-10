package work.osmosis.closet;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import javax.imageio.ImageIO;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import work.osmosis.closet.domain.Garment;
import work.osmosis.closet.domain.GarmentRepository;

/**
 * The tests' wardrobe: five made-up pieces, added to an empty database after the app's own start-up, each with a
 * plain picture drawn here (four with a photo of their own, the shoes as words only).
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
class TestWardrobe implements ApplicationRunner {

    private final GarmentRepository garments;
    private final Pictures pictures;

    TestWardrobe(GarmentRepository garments, Pictures pictures) {
        this.garments = garments;
        this.pictures = pictures;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (garments.count() > 0) {
            return;
        }
        add("top", "Striped sweater", "owned", "Example Shop", null,
                "navy and white striped cotton sweater", new Color(40, 50, 110), true, 0);
        add("top", "Grey hoodie", "ordered", "Example Shop", "\u20ac35.00",
                "light grey cotton hoodie", new Color(170, 170, 170), true, 1);
        add("bottom", "Black jeans", "wish", "Example Shop", "\u20ac59.00",
                "black slim denim jeans", new Color(25, 25, 25), true, 2);
        add("bottom", "Chinos", "wish", "Example Shop", "\u20ac45.00",
                "beige cotton chinos with a straight leg", new Color(200, 180, 140), true, 3);
        add("shoes", "White sneakers", "wish", null, null,
                "white leather low-top sneakers with white laces", new Color(240, 240, 240), false, 4);
    }

    private void add(String slot, String name, String state, String shop, String price, String words, Color colour,
            boolean hasRef, int position) {
        Garment g = new Garment(slot, name, state, words);
        g.setShop(shop);
        g.setPrice(price);
        g.setPosition(position);
        g.setCard(pictures.save(jpeg(colour, 400, 400), "jpg"));
        if (hasRef) {
            g.setRef(pictures.save(jpeg(colour, 600, 800), "jpg"));
        }
        garments.save(g);
    }

    static byte[] jpeg(Color colour, int w, int h) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h);
        g.setColor(colour);
        g.fillRect(w / 5, h / 6, w * 3 / 5, h * 2 / 3);
        g.dispose();
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(img, "jpg", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
