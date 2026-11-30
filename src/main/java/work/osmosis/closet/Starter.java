package work.osmosis.closet;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import work.osmosis.closet.ai.Prompts;
import work.osmosis.closet.domain.Garment;
import work.osmosis.closet.domain.GarmentRepository;
import work.osmosis.closet.domain.Place;
import work.osmosis.closet.domain.PlaceRepository;
import work.osmosis.closet.domain.Setting;
import work.osmosis.closet.domain.SettingRepository;
import work.osmosis.closet.domain.TwinPicture;
import work.osmosis.closet.domain.TwinPictureRepository;

/**
 * What an empty Closet starts with: three places to stand in, and the five pieces the idea began with
 * (a sweater on order, shoes already owned, and three pieces being considered).
 *
 * <p>It also takes in what was left for it in {@code <data-dir>/twin-inbox}: {@code words.txt}, the owner's
 * description of themselves that twins are drawn from, and any {@code .jpg} twin pictures made beforehand.
 * The description is about a real person, so it is handed over on the server and never written in this code.
 */
@Component
public class Starter implements ApplicationRunner {

    private final PlaceRepository places;
    private final GarmentRepository garments;
    private static final Logger log = LoggerFactory.getLogger(Starter.class);

    private final Pictures pictures;
    private final TwinPictureRepository twins;
    private final SettingRepository settings;
    private final Path inbox;

    public Starter(PlaceRepository places, GarmentRepository garments, Pictures pictures, TwinPictureRepository twins,
            SettingRepository settings, @Value("${closet.data-dir:./data}") String dataDir) {
        this.places = places;
        this.garments = garments;
        this.pictures = pictures;
        this.twins = twins;
        this.settings = settings;
        this.inbox = Path.of(dataDir, "twin-inbox");
    }

    @Override
    public void run(ApplicationArguments args) {
        takeInbox();
        redrawOldPlaces();
        if (places.count() == 0) {
            places.save(new Place("Street", "on a quiet city street with brick houses and parked bicycles, overcast daylight", 0));
            places.save(new Place("Office", "in a bright modern open-plan office with wooden desks, green plants and large windows, soft daylight", 1));
            places.save(new Place("Evening", "on a city street at dusk outside a cosy restaurant with warm lit windows and string lights", 2));
        }
        if (garments.count() == 0) {
            add("top", "Striped sweater", "owned", "Example Shop", null,
                    "navy and white striped cotton sweater", "striped-sweater", true, 0);
            add("top", "Grey hoodie", "ordered", "Example Shop", "\u20ac35.00",
                    "light grey cotton hoodie", "grey-hoodie", true, 1);
            add("bottom", "Black jeans", "wish", "Example Shop", "\u20ac59.00",
                    "black slim denim jeans", "black-jeans", true, 2);
            add("bottom", "Chinos", "wish", "Example Shop", "\u20ac45.00",
                    "beige cotton chinos with a straight leg", "chinos", true, 3);
            add("shoes", "White sneakers", "wish", null, null,
                    "white leather low-top sneakers with white laces", "white-sneakers", false, 4);
        }
    }

    /**
     * When the words that put the twin in a place have changed, the twin is put in each place again on the next
     * "Wear it": the old pictures were drawn the old way. Looks already made stay as they were.
     */
    void redrawOldPlaces() {
        String drawn = settings.findById(BASE_STYLE).map(Setting::getValue).orElse(null);
        if (Prompts.BASE_STYLE.equals(drawn)) {
            return;
        }
        for (Place p : places.findAll()) {
            if (p.getBase() != null) {
                String old = p.getBase();
                p.setBase(null, null);
                places.save(p);
                pictures.delete(old);
            }
        }
        settings.save(new Setting(BASE_STYLE, Prompts.BASE_STYLE));
        log.info("The places will be drawn again (style {})", Prompts.BASE_STYLE);
    }

    static final String BASE_STYLE = "base-style";

    /** Each file is taken in and then removed, so nothing is taken twice. */
    void takeInbox() {
        if (!Files.isDirectory(inbox)) {
            return;
        }
        try {
            Path words = inbox.resolve("words.txt");
            if (Files.isRegularFile(words)) {
                String text = Files.readString(words, StandardCharsets.UTF_8).strip().replaceAll("\\s+", " ");
                if (!text.isEmpty() && text.length() <= 1000) {
                    settings.save(new Setting(Studio.TWIN_WORDS, text));
                    log.info("Took in the twin's description ({} characters)", text.length());
                }
                Files.delete(words);
            }
            List<Path> jpgs;
            try (Stream<Path> files = Files.list(inbox)) {
                jpgs = files.filter(f -> f.getFileName().toString().endsWith(".jpg")).sorted().toList();
            }
            for (Path jpg : jpgs) {
                byte[] bytes = Files.readAllBytes(jpg);
                Files.delete(jpg);
                twins.save(new TwinPicture(pictures.save(bytes, "jpg")));
            }
            if (!jpgs.isEmpty()) {
                log.info("Took in {} twin picture(s)", jpgs.size());
            }
        } catch (IOException e) {
            log.warn("Could not take in the twin inbox: {}", e.getMessage());
        }
    }

    private void add(String slot, String name, String state, String shop, String price, String words, String seed,
            boolean hasRef, int position) {
        Garment g = new Garment(slot, name, state, words);
        g.setShop(shop);
        g.setPrice(price);
        g.setPosition(position);
        g.setCard(pictures.save(seed("seed/" + seed + "-card.jpg"), "jpg"));
        if (hasRef) {
            g.setRef(pictures.save(seed("seed/" + seed + "-ref.jpg"), "jpg"));
        }
        garments.save(g);
    }

    private static byte[] seed(String path) {
        try (InputStream in = Starter.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("missing " + path);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
