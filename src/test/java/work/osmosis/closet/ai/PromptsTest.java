package work.osmosis.closet.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import work.osmosis.closet.domain.Garment;

/** With what the twin keeps given as "face, hair, scarf, body", each lands where the fixed words used to have it. */
class PromptsTest {

    @Test
    void theKeptPartsGoWhereTheyAlwaysWere() {
        assertThat(Prompts.base("on a test street", "face, hair, scarf, body")).isEqualTo(
                "The person from image 1 with exactly the same face, hair, scarf, body and clothes, standing relaxed and facing the camera, arms loose at the sides, on a test street. Relight the person to match the scene: the light of this place falls on their skin, hair and clothes, with the same colour, direction and softness as on everything around them, natural shadows, and a soft shadow on the ground at their feet. The background is slightly out of focus, like a real photo taken at f/2.8, so the person and the place were clearly photographed together. Full body from head to toe in frame, centred, with space above the head and below the feet. Photorealistic candid photograph, 50mm lens, eye level.");
        assertThat(Prompts.look(List.of(new Garment("top", "Shirt", "owned", "red shirt")), "face, hair, scarf, body"))
                .isEqualTo("Change only the clothes of the person in image 1. This person now wears the red shirt. "
                        + "Keep the face, hair, scarf, body, pose, the background and the lighting exactly the same as in image 1. "
                        + "Photorealistic photograph, natural fabric texture and folds.");
    }

    @Test
    void theDefaultKeepsFaceHairAndBody() {
        assertThat(Prompts.base("here", "face, hair, body"))
                .startsWith("The person from image 1 with exactly the same face, hair, body and clothes,");
    }
}
