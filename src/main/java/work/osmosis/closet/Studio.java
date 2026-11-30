package work.osmosis.closet;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import javax.imageio.IIOImage;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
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
import work.osmosis.closet.ai.ColourNames;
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
    private static final long BASE_SEED = 7, LOOK_SEED = 5, CARD_SEED = 3;
    /** A garment's card is square; its own photo is kept no larger than this on its longest side. */
    static final int CARD = 768, PHOTO = 1024;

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

    /**
     * A new piece from a photo of it (a shop's picture, or one taken at home). The photo is what looks copy the
     * garment from; its card is the same garment redrawn as a tidy product picture. With no free pictures left
     * today, or the picture service down, the photo itself becomes the card, so a piece can always be added.
     */
    public Garment addGarment(String slot, String name, String state, String price, String url, byte[] photo) {
        BufferedImage image;
        try {
            image = ImageIO.read(new ByteArrayInputStream(photo));
        } catch (Exception e) {
            image = null;
        }
        if (image == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "That file is not a picture.");
        }
        byte[] ref = jpeg(fit(image, PHOTO, PHOTO, false));
        String colour = ColourNames.of(image), plain = name.strip().toLowerCase();
        // "Navy wool coat" already says its colour; "Wool coat" becomes "navy blue wool coat".
        String words = plain.contains(colour.substring(colour.lastIndexOf(' ') + 1)) ? plain : colour + " " + plain;
        Garment g = new Garment(slot, name.strip(), state, words);
        g.setShop(null);
        g.setPrice(price);
        g.setUrl(url);
        making.lock();
        try {
            byte[] card;
            try {
                card = make(Prompts.card(words, slot), CARD_SEED, List.of(ref), CARD, CARD);
            } catch (ResponseStatusException e) {
                card = jpeg(fit(image, CARD, CARD, true));
            }
            g.setRef(pictures.save(ref, "jpg"));
            g.setCard(pictures.save(card, "jpg"));
            g.setPosition(garments.findAll().stream().mapToInt(Garment::getPosition).max().orElse(-1) + 1);
            return garments.save(g);
        } finally {
            making.unlock();
        }
    }

    /** Takes a piece out of the wardrobe, with every look it was part of: a look of something gone says nothing. */
    public void removeGarment(long id) {
        Garment g = garments.findById(id).orElse(null);
        if (g == null) {
            return;
        }
        making.lock();
        try {
            for (Look look : looks.findAllByTopOrBottomOrShoesOrCoat(id, id, id, id)) {
                looks.delete(look);
                pictures.delete(look.getFile());
                pictures.delete(look.getSpin());
            }
            garments.delete(g);
            pictures.delete(g.getCard());
            pictures.delete(g.getRef());
        } finally {
            making.unlock();
        }
    }

    /** The picture scaled to fit the box; {@code pad} centres it on white to fill the box exactly. */
    static BufferedImage fit(BufferedImage src, int boxW, int boxH, boolean pad) {
        double k = Math.min(boxW / (double) src.getWidth(), boxH / (double) src.getHeight());
        if (!pad) {
            k = Math.min(1, k);
        }
        int w = Math.max(1, (int) Math.round(src.getWidth() * k)), h = Math.max(1, (int) Math.round(src.getHeight() * k));
        BufferedImage out = new BufferedImage(pad ? boxW : w, pad ? boxH : h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, out.getWidth(), out.getHeight());
        g.drawImage(src, (out.getWidth() - w) / 2, (out.getHeight() - h) / 2, w, h, null);
        g.dispose();
        return out;
    }

    static byte[] jpeg(BufferedImage image) {
        try {
            ImageWriter writer = ImageIO.getImageWritersByFormatName("jpg").next();
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(0.9f);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (MemoryCacheImageOutputStream stream = new MemoryCacheImageOutputStream(out)) {
                writer.setOutput(stream);
                writer.write(null, new IIOImage(image, null, null), param);
            } finally {
                writer.dispose();
            }
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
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
        return make(prompt, seed, sent, PictureMaker.WIDTH, PictureMaker.HEIGHT);
    }

    private byte[] make(String prompt, long seed, List<byte[]> sent, int width, int height) {
        List<int[]> sizes = sent.stream().map(Studio::size).toList();
        int cost = Allowance.cost(width, height, sizes);
        if (allowance.left() < cost) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Today's free pictures are used up.");
        }
        try {
            byte[] made = maker.make(prompt, seed, sent, width, height);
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
