package work.osmosis.closet;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.locks.ReentrantLock;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import work.osmosis.closet.ai.Allowance;
import work.osmosis.closet.ai.PictureMaker;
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
 * Where the pictures get made: twin candidates, the twin standing in a place, and looks.
 *
 * <p>A look is never drawn from nothing. The twin is first placed somewhere (once per place), and each look
 * is that picture with only the clothes changed, so the person, the pose, the street and the light are the
 * same in every look and two looks compare like two photos.
 *
 * <p>Nothing here holds a database transaction while a picture is being made: that takes seconds, and the
 * app has three database connections.
 */
@Component
public class Studio {

    /** The words for the twin until the owner's own are stored (setting "twin-words"). */
    static final String ANYONE = "an adult of average height and build with short dark hair.";
    static final String TWIN_WORDS = "twin-words";

    /** The seeds the tuning runs used; the same seed keeps a place's pictures alike from look to look. */
    private static final long BASE_SEED = 7, LOOK_SEED = 5;

    private final PictureMaker maker;
    private final Pictures pictures;
    private final Allowance allowance;
    private final TwinPictureRepository twins;
    private final PlaceRepository places;
    private final GarmentRepository garments;
    private final LookRepository looks;
    private final SettingRepository settings;
    /** One picture at a time: a second tap on "Wear it" waits for the first and then finds its look made. */
    private final ReentrantLock making = new ReentrantLock();

    public Studio(PictureMaker maker, Pictures pictures, Allowance allowance, TwinPictureRepository twins,
            PlaceRepository places, GarmentRepository garments, LookRepository looks, SettingRepository settings) {
        this.maker = maker;
        this.pictures = pictures;
        this.allowance = allowance;
        this.twins = twins;
        this.places = places;
        this.garments = garments;
        this.looks = looks;
        this.settings = settings;
    }

    public String twinWords() {
        return settings.findById(TWIN_WORDS).map(Setting::getValue).filter(v -> !v.isBlank()).orElse(ANYONE);
    }

    /** One more picture to choose the twin from. */
    public TwinPicture anotherTwin() {
        making.lock();
        try {
            byte[] made = make(Prompts.twin(twinWords()), ThreadLocalRandom.current().nextLong(1, 1_000_000), List.of());
            return twins.save(new TwinPicture(pictures.save(made, "jpg")));
        } finally {
            making.unlock();
        }
    }

    /** The look for this place and these garments on the chosen twin: the one already made, or a new one. */
    public Look wear(Long placeId, Long topId, Long bottomId, Long shoesId, Long coatId) {
        TwinPicture twin = twins.findFirstByChosenTrue()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Pick your twin first."));
        Place place = places.findById(placeId == null ? -1 : placeId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "That place is gone."));
        List<Garment> worn = new ArrayList<>();
        add(worn, "top", topId);
        add(worn, "bottom", bottomId);
        add(worn, "shoes", shoesId);
        add(worn, "coat", coatId);
        if (worn.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Pick something to wear first.");
        }
        String signature = Look.signature(twin.getId(), place.getId(), topId, bottomId, shoesId, coatId);
        making.lock();
        try {
            var before = looks.findBySignature(signature);
            if (before.isPresent()) {
                return before.get();
            }
            long started = System.nanoTime();
            if (place.getBase() == null || !twin.getId().equals(place.getBaseTwin())) {
                byte[] base = make(Prompts.base(place.getWords()), BASE_SEED, List.of(pictures.read(twin.getFile())));
                String old = place.getBase();
                place.setBase(pictures.save(base, "jpg"), twin.getId());
                places.save(place);
                pictures.delete(old);
            }
            List<byte[]> sent = new ArrayList<>();
            sent.add(pictures.read(place.getBase()));
            for (Garment g : Prompts.pictures(worn)) {
                sent.add(pictures.read(g.getRef()));
            }
            byte[] made = make(Prompts.look(worn), LOOK_SEED, sent);
            double seconds = (System.nanoTime() - started) / 1e9;
            Look look = new Look(signature, twin.getId(), place.getId(), topId, bottomId, shoesId, coatId,
                    pictures.save(made, "jpg"), Math.round(seconds * 10) / 10.0);
            try {
                return looks.save(look);
            } catch (DataIntegrityViolationException e) {
                // The app's other running copy made the same look in the same moment (only during a release).
                pictures.delete(look.getFile());
                return looks.findBySignature(signature).orElseThrow(() -> e);
            }
        } finally {
            making.unlock();
        }
    }

    private void add(List<Garment> worn, String slot, Long id) {
        if (id == null) {
            return;
        }
        Garment g = garments.findById(id).filter(x -> x.getSlot().equals(slot))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "That piece is no longer in the wardrobe."));
        worn.add(g);
    }

    /** One picture, counted against the day's free allowance; the refusals become what the page can say. */
    private byte[] make(String prompt, long seed, List<byte[]> sent) {
        List<int[]> sizes = sent.stream().map(Studio::size).toList();
        int cost = Allowance.cost(sizes);
        if (allowance.left() < cost) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Today's free pictures are used up.");
        }
        try {
            byte[] made = maker.make(prompt, seed, sent);
            allowance.used(cost);
            return made;
        } catch (PictureMaker.Spent e) {
            allowance.spent();
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Today's free pictures are used up.");
        } catch (PictureMaker.Down e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The picture could not be made. Try again in a moment.");
        }
    }

    /** A picture's width and height, read from its header without unpacking it. */
    static int[] size(byte[] image) {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(image))) {
            var readers = ImageIO.getImageReaders(in);
            if (readers.hasNext()) {
                ImageReader r = readers.next();
                try {
                    r.setInput(in);
                    return new int[] {r.getWidth(0), r.getHeight(0)};
                } finally {
                    r.dispose();
                }
            }
        } catch (Exception e) {
            // Counted as a full-size picture below.
        }
        return new int[] {1024, 1024};
    }
}
