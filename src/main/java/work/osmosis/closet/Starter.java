package work.osmosis.closet;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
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
import work.osmosis.closet.domain.Look;
import work.osmosis.closet.domain.LookRepository;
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
 * <p>Closet has one twin, the owner's. It is made on the server beforehand and left as a {@code .jpg} in
 * {@code <data-dir>/twin-inbox}; a new one there replaces the twin, and every other twin is removed with its looks.
 * A picture of that twin standing in a place can be handed over the same way, as {@code <place name>.jpg} in
 * {@code <data-dir>/place-inbox}: it becomes that place's picture, so the body in it is the one that was checked.
 */
@Component
public class Starter implements ApplicationRunner {

    private final PlaceRepository places;
    private final GarmentRepository garments;
    private static final Logger log = LoggerFactory.getLogger(Starter.class);

    private final Pictures pictures;
    private final TwinPictureRepository twins;
    private final SettingRepository settings;
    private final LookRepository looks;
    private final Path inbox;
    private final Path placeInbox;

    public Starter(PlaceRepository places, GarmentRepository garments, Pictures pictures, TwinPictureRepository twins,
            SettingRepository settings, LookRepository looks, @Value("${closet.data-dir:./data}") String dataDir) {
        this.places = places;
        this.garments = garments;
        this.pictures = pictures;
        this.twins = twins;
        this.settings = settings;
        this.looks = looks;
        this.inbox = Path.of(dataDir, "twin-inbox");
        this.placeInbox = Path.of(dataDir, "place-inbox");
    }

    @Override
    public void run(ApplicationArguments args) {
        takeInbox();
        keepOneTwin();
        redrawOldPlaces();
        if (places.count() == 0) {
            places.save(new Place("Street", "on a quiet city street with brick houses and parked bicycles, overcast daylight", 0));
            places.save(new Place("Office", "in a bright modern open-plan office with wooden desks, green plants and large windows, soft daylight", 1));
            places.save(new Place("Evening", "on a city street at dusk outside a cosy restaurant with warm lit windows and string lights", 2));
        }
        takePlaceInbox();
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

    /** The newest picture left in the inbox becomes the twin; each file is removed once taken, so nothing is taken twice. */
    void takeInbox() {
        if (!Files.isDirectory(inbox)) {
            return;
        }
        try {
            List<Path> jpgs;
            try (Stream<Path> files = Files.list(inbox)) {
                jpgs = files.filter(f -> f.getFileName().toString().endsWith(".jpg")).sorted().toList();
            }
            if (jpgs.isEmpty()) {
                return;
            }
            byte[] bytes = Files.readAllBytes(jpgs.getLast());
            TwinPicture twin = new TwinPicture(pictures.save(bytes, "jpg"));
            twin.setChosen(true);
            for (TwinPicture t : twins.findAll()) {
                if (t.isChosen()) {
                    t.setChosen(false);
                    twins.save(t);
                }
            }
            twins.save(twin);
            for (Path jpg : jpgs) {
                Files.delete(jpg);
            }
            log.info("Took in a new twin picture");
        } catch (IOException e) {
            log.warn("Could not take in the twin inbox: {}", e.getMessage());
        }
    }

    /**
     * A picture left as {@code <place name>.jpg} (small letters) becomes that place's picture of the chosen twin, and
     * the file is removed once taken. Closet then never draws that place itself, so every outfit there starts from the
     * body in this picture. Outfits already made in the place stay as they are. Without a twin nothing is taken.
     */
    void takePlaceInbox() {
        TwinPicture twin = twins.findFirstByChosenTrue().orElse(null);
        if (twin == null || !Files.isDirectory(placeInbox)) {
            return;
        }
        for (Place p : places.findAll()) {
            Path jpg = placeInbox.resolve(p.getName().toLowerCase(Locale.ROOT) + ".jpg");
            if (!Files.isRegularFile(jpg)) {
                continue;
            }
            try {
                String old = p.getBase();
                p.setBase(pictures.save(Files.readAllBytes(jpg), "jpg"), twin.getId());
                places.save(p);
                pictures.delete(old);
                Files.delete(jpg);
                log.info("Took in a ready-made picture of the twin for {}", p.getName());
            } catch (IOException e) {
                log.warn("Could not take in the picture for {}: {}", p.getName(), e.getMessage());
            }
        }
    }

    /**
     * One twin only: the chosen one stays, or the newest if none is; every other twin goes,
     * with the looks made on it. The description twins were once drawn from goes too: nothing draws twins any more.
     */
    void keepOneTwin() {
        List<TwinPicture> all = twins.findAllByOrderByIdAsc();
        settings.findById(OLD_TWIN_WORDS).ifPresent(settings::delete);
        if (all.isEmpty()) {
            return;
        }
        TwinPicture keep = all.stream().filter(TwinPicture::isChosen).reduce((a, b) -> b).orElse(all.getLast());
        for (TwinPicture t : all) {
            if (t.getId().equals(keep.getId())) {
                continue;
            }
            for (Look l : looks.findAllByTwinOrderByIdDesc(t.getId())) {
                looks.delete(l);
                pictures.delete(l.getFile());
                pictures.delete(l.getSpin());
            }
            twins.delete(t);
            pictures.delete(t.getFile());
            log.info("Removed a twin other than the owner's");
        }
        if (!keep.isChosen()) {
            keep.setChosen(true);
            twins.save(keep);
        }
    }

    private static final String OLD_TWIN_WORDS = "twin-words";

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
