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
import java.util.concurrent.locks.ReentrantLock;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.beans.factory.annotation.Value;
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

    /** The seeds the tuning runs used; the same seed keeps a place's pictures alike from look to look. */
    private static final long BASE_SEED = 7, LOOK_SEED = 5, CARD_SEED = 3;
    /** A garment's card is square; its own photo is kept no larger than this on its longest side. */
    static final int CARD = 768, PHOTO = 1024;
    /**
     * A piece's photo goes to the picture maker at most this long on its longer side. In a 768x1024 look a piece
     * fills at most about 500 pixels, so more detail than this never shows, and every 512x512 sent costs 5.37 of
     * the day's 10,000: at 1024 a photo cost up to 21.5, now at most 5.4, about a quarter less per look.
     */
    static final int SENT = 512;

    /** The photo as small as the picture maker can use it; a photo already that small goes as it is. */
    static byte[] sendable(byte[] photo) {
        int[] s = size(photo);
        if (Math.max(s[0], s[1]) <= SENT) {
            return photo;
        }
        try {
            return jpeg(fit(ImageIO.read(new java.io.ByteArrayInputStream(photo)), SENT, SENT, false));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private final PictureMaker maker;
    private final Pictures pictures;
    private final Allowance allowance;
    private final TwinPictureRepository twins;
    private final PlaceRepository places;
    private final GarmentRepository garments;
    private final LookRepository looks;
    /** The day's free outfits that pictures drawn without being asked for never touch. */
    static final int KEEP_LOOKS = 10;

    /** One picture at a time: a second tap on "Wear it" waits for the first and then finds its look made. */
    private final ReentrantLock making = new ReentrantLock();
    /** What of the twin every picture keeps as it is (face, hair, body, and anything else they always wear). */
    private final String keep;

    public Studio(PictureMaker maker, Pictures pictures, Allowance allowance, TwinPictureRepository twins,
            PlaceRepository places, GarmentRepository garments, LookRepository looks,
            @Value("${closet.twin.keep:face, hair, body}") String keep) {
        this.maker = maker;
        this.pictures = pictures;
        this.allowance = allowance;
        this.twins = twins;
        this.places = places;
        this.garments = garments;
        this.looks = looks;
        this.keep = keep;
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
            // Read again: the app may have put the twin there by itself while this tap waited.
            place = places.findById(place.getId()).orElse(place);
            if (!stands(place, twin)) {
                stand(place, twin);
            }
            List<byte[]> sent = new ArrayList<>();
            sent.add(pictures.read(place.getBase()));
            for (Garment g : Prompts.pictures(worn)) {
                sent.add(sendable(pictures.read(g.getRef())));
            }
            byte[] made = make(Prompts.look(worn, keep), LOOK_SEED, sent);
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

    private static boolean stands(Place place, TwinPicture twin) {
        return place.getBase() != null && twin.getId().equals(place.getBaseTwin());
    }

    /** Draws the twin standing in this place, in plain clothes: the picture every look there starts from. */
    private void stand(Place place, TwinPicture twin) {
        byte[] base = make(Prompts.base(place.getWords(), keep), BASE_SEED, List.of(pictures.read(twin.getFile())));
        String old = place.getBase();
        place.setBase(pictures.save(base, "jpg"), twin.getId());
        places.save(place);
        pictures.delete(old);
    }

    /**
     * Puts the twin in one place that has no picture of them yet, so every place shows itself before it is first
     * used. Nobody asked for this picture, so it holds back: not while a look is being made, not with fewer than
     * {@link #KEEP_LOOKS} outfits left today, not while Cloudflare refuses. Answers whether a picture was drawn.
     */
    public boolean prepareAPlace() {
        TwinPicture twin = twins.findFirstByChosenTrue().orElse(null);
        if (twin == null || allowance.refused() || allowance.looksLeft() < KEEP_LOOKS || !making.tryLock()) {
            return false;
        }
        try {
            for (Place place : places.findAllByOrderByPositionAscIdAsc()) {
                if (!stands(place, twin)) {
                    stand(place, twin);
                    return true;
                }
            }
            return false;
        } finally {
            making.unlock();
        }
    }

    /**
     * A new piece from a photo of it (a shop's picture, or one taken at home). The photo is what looks copy the
     * garment from; its card is the same garment redrawn as a tidy product picture. With no free pictures left
     * today, or the picture service down, the photo itself becomes the card, so a piece can always be added.
     */
    public Garment addGarment(String slot, String name, String state, String price, String url, String shop, byte[] photo) {
        BufferedImage image = read(photo);
        if (image == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "That file is not a picture.");
        }
        byte[] ref = jpeg(fit(image, PHOTO, PHOTO, false));
        String colour = ColourNames.of(image), plain = name.strip().toLowerCase();
        // "Navy wool coat" already says its colour; "Wool coat" becomes "navy blue wool coat".
        String words = plain.contains(colour.substring(colour.lastIndexOf(' ') + 1)) ? plain : colour + " " + plain;
        Garment g = new Garment(slot, name.strip(), state, words);
        g.setShop(shop);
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
            throw noneLeft();
        }
        try {
            byte[] made = maker.make(prompt, seed, sent, width, height);
            allowance.used(cost);
            return made;
        } catch (PictureMaker.Spent e) {
            allowance.spent();
            throw noneLeft();
        } catch (PictureMaker.Down e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The picture could not be made. Try again in a moment.");
        }
    }

    /** Why no picture can be made right now, in words the page shows as they are. */
    private ResponseStatusException noneLeft() {
        return new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, allowance.late()
                ? "Today's free pictures have not arrived yet. Closet keeps checking and brings the button back."
                : "Today's free pictures are used up.");
    }

    /** The most picture the app unpacks: 12 megapixels is about 36 to 48 MB of the 128 MB the app runs in. */
    static final long MAX_PIXELS = 12_000_000L;

    /**
     * The picture unpacked, or null when the bytes are not a picture Java can read. One too large to unpack is
     * refused by its header, before it is unpacked: unpacking it takes more memory than the app has, and running
     * out of memory stops the app.
     */
    static BufferedImage read(byte[] photo) {
        int[] s = size(photo);
        if ((long) s[0] * s[1] > MAX_PIXELS) {
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, "That picture is too large. Use a smaller one.");
        }
        try {
            return ImageIO.read(new ByteArrayInputStream(photo));
        } catch (Exception e) {
            return null;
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
