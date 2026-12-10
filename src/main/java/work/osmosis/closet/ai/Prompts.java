package work.osmosis.closet.ai;

import java.util.ArrayList;
import java.util.List;
import work.osmosis.closet.domain.Garment;

/**
 * The words sent to the picture maker. They were tuned on real garments: the small model follows the
 * garment's words for colour more than its picture, so a garment's words name its colours plainly.
 */
public final class Prompts {

    private Prompts() {
    }

    /**
     * The twin of image 1, moved to a place and otherwise unchanged. The twin comes from a studio photo, and told
     * only "standing in this place" the model kept the studio's flat light, so the person looked cut out and pasted
     * on the street. Asking for the place's own light, a shadow at the feet and the
     * background a little out of focus makes person and place one photograph.
     */
    /** {@code keep}: what of the twin must stay as it is, e.g. "face, hair, body" (setting closet.twin.keep). */
    public static String base(String place, String keep) {
        return "The person from image 1 with exactly the same " + keep + " and clothes, standing relaxed and "
                + "facing the camera, arms loose at the sides, " + place.strip() + ". Relight the person to match the scene: "
                + "the light of this place falls on their skin, hair and clothes, with the same colour, direction and softness "
                + "as on everything around them, natural shadows, and a soft shadow on the ground at their feet. "
                + "The background is slightly out of focus, like a real photo taken at f/2.8, so the person and the place "
                + "were clearly photographed together. Full body from head to toe in frame, centred, with space above the "
                + "head and below the feet. Photorealistic candid photograph, 50mm lens, eye level.";
    }

    /** Which version of {@link #base} the places were drawn with: raise it when the words change, to redraw them. */
    public static final String BASE_STYLE = "2";

    /**
     * Image 1 (the twin in a place) with only the clothes changed. {@code worn} lists the garments in the order
     * top, bottom, shoes, coat; a garment with a picture of its own is "from image N", counted in that same order
     * from 2, which is the order {@link #pictures} returns them in.
     */
    public static String look(List<Garment> worn, String keep) {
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
                + "Keep the " + keep + ", pose, the background and the lighting exactly the same as in image 1. "
                + "Photorealistic photograph, natural fabric texture and folds.";
    }

    /** What the video model is told: one full, even turn on the spot, everything else still. */
    public static String spin(List<Garment> worn) {
        String clothes = worn.isEmpty() ? "The clothes" : "The clothes (" + String.join(", ", worn.stream().map(g -> g.getWords().strip()).toList()) + ")";
        // Told to turn "at an even speed, upright, arms at the sides, feet in the same spot", the twin rotated stiffly
        // like a figure on a turntable. Small steps, weight shifting and loose arms read as a person.
        return "The person turns around once on the spot in a natural, relaxed way, like someone trying on a new outfit and "
                + "looking at it from every side: a few small, easy steps to turn, weight shifting softly from one foot to the other, "
                + "arms hanging loosely and swinging a little with the movement, shoulders and head moving naturally, a calm, "
                + "friendly expression. First one side, then the back, then the other side, and they end facing the camera, "
                + "standing as in the first picture. The camera does not move, and everything around them stays still. "
                + clothes + " stay exactly the same all the way round, with fabric that moves and creases naturally as the body moves. "
                + "Sound: quiet background only, no music and no speech.";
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
