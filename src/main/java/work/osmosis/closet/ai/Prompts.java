package work.osmosis.closet.ai;

import java.util.ArrayList;
import java.util.List;
import work.osmosis.closet.domain.Garment;

/**
 * The words sent to the picture maker. They were tuned on real garments (2026-11-30): the small model follows the
 * garment's words for colour more than its picture, so a garment's words name its colours plainly.
 */
public final class Prompts {

    private Prompts() {
    }

    /** The twin alone, in plain clothes against a studio wall: the picture every place starts from. */
    public static String twin(String person) {
        return "Full-body studio photograph of " + person.strip() + " "
                + "Dressed in a plain white crew-neck t-shirt, light grey sweatpants and plain white sneakers. "
                + "Standing relaxed, facing the camera, arms loose at the sides, with a calm neutral expression, "
                + "in front of a plain light grey studio backdrop. Whole body from head to toe in frame, centred, "
                + "with space above the head and below the feet. Photorealistic, soft even light, 50mm lens, eye level, "
                + "natural skin texture.";
    }

    /** The twin of image 1, moved to a place and otherwise unchanged. */
    public static String base(String place) {
        return "The person from image 1 with exactly the same face, hair, body and clothes, standing relaxed and "
                + "facing the camera, arms loose at the sides, " + place.strip() + ". Full body from head to toe in frame, "
                + "centred, with space above the head and below the feet. Photorealistic candid photograph, 50mm lens, "
                + "eye level, natural colours.";
    }

    /**
     * Image 1 (the twin in a place) with only the clothes changed. {@code worn} lists the garments in the order
     * top, bottom, shoes, coat; a garment with a picture of its own is "from image N", counted in that same order
     * from 2, which is the order {@link #pictures} returns them in.
     */
    public static String look(List<Garment> worn) {
        List<String> parts = new ArrayList<>();
        int image = 2;
        for (Garment g : worn) {
            String part = "the " + g.getWords().strip();
            if (g.getRef() != null) {
                part += " from image " + image++;
            }
            if ("coat".equals(g.getSlot())) {
                part += " worn open on top";
            }
            parts.add(part);
        }
        String wears = parts.size() == 1 ? parts.get(0)
                : String.join(", ", parts.subList(0, parts.size() - 1)) + " and " + parts.get(parts.size() - 1);
        return "Change only the clothes of the person in image 1. This person now wears " + wears + ". "
                + "Keep the face, hair, body, pose, the background and the lighting exactly the same as in image 1. "
                + "Photorealistic photograph, natural fabric texture and folds.";
    }

    /** A garment photographed any which way (image 1), redrawn as a tidy product picture for its card. */
    public static String card(String words, String slot) {
        if ("shoes".equals(slot)) {
            return "The same " + words.strip() + " as in image 1 but with nobody wearing them: the pair side by side, seen from the "
                    + "front at a slight angle, alone on a pure white background, soft even light, no person, no feet, no text. "
                    + "Product catalogue photograph.";
        }
        return "The same " + words.strip() + " as in image 1 but with nobody wearing it: laid flat and neatly arranged, seen "
                + "straight from above, the whole garment in frame, alone on a pure white background, soft even light, no person, "
                + "no mannequin, no hands, no text. Product catalogue photograph.";
    }

    /** The garments of {@code worn} that have a picture of their own, in the order {@link #look} numbers them. */
    public static List<Garment> pictures(List<Garment> worn) {
        return worn.stream().filter(g -> g.getRef() != null).toList();
    }
}
