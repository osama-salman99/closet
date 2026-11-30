package work.osmosis.closet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import eu.osmosis.auth.core.SsoCookie;
import jakarta.servlet.http.Cookie;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import work.osmosis.closet.ai.Allowance;
import work.osmosis.closet.ai.PictureMaker;

/** The fitting room, end to end, with a stand-in for Cloudflare: a twin is chosen, looks are made, kept and forgotten. */
@SpringBootTest(properties = {
        "SSO_SIGNING_KEY=test-signing-key",
        "spring.datasource.url=jdbc:h2:mem:${random.uuid};DB_CLOSE_DELAY=-1",
        "management.server.port=0",
        "closet.data-dir=build/test-data-api"
})
@AutoConfigureMockMvc
@Import(FakePictureMaker.Config.class)
class ApiTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired Starter starter;
    @Autowired FakePictureMaker cloudflare;

    private static final Cookie OWNER = new Cookie(SsoCookie.NAME,
            SsoCookie.mint("test-signing-key", "owner", System.currentTimeMillis() / 1000 + 3600));

    /** Every test starts as the app's first start does: empty tables, then the starter wardrobe and places. */
    @BeforeEach
    void fresh() {
        for (String table : new String[] {"look", "twin_picture", "garment", "place", "day_use", "setting"}) {
            jdbc.update("DELETE FROM " + table);
        }
        starter.run(new DefaultApplicationArguments());
        cloudflare.reset();
    }

    private MockHttpServletRequestBuilder change(MockHttpServletRequestBuilder b, String body) {
        return b.cookie(OWNER).with(csrf()).accept(MediaType.APPLICATION_JSON).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private String state() throws Exception {
        return mvc.perform(get("/api/closet").cookie(OWNER)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private static long id(String state, String path) {
        Object found = JsonPath.read(state, path);
        if (found instanceof List<?> list) {
            found = list.get(0);
        }
        return ((Number) found).longValue();
    }

    /** One twin picture made and chosen; answers the state after. */
    private String aTwin() throws Exception {
        String s = mvc.perform(change(post("/api/twin/pictures"), "")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        long twin = id(s, "$.twin.pictures[0].id");
        return mvc.perform(change(post("/api/twin/choose/" + twin), "")).andExpect(status().isOk())
                .andExpect(jsonPath("$.twin.chosen").value((int) twin))
                .andReturn().getResponse().getContentAsString();
    }

    private String wear(String state, String top, String bottom, String place) {
        return "{\"place\":" + id(state, "$.places[?(@.name == '" + place + "')].id")
                + ",\"top\":" + id(state, "$.garments[?(@.name == '" + top + "')].id")
                + ",\"bottom\":" + id(state, "$.garments[?(@.name == '" + bottom + "')].id")
                + ",\"shoes\":" + id(state, "$.garments[?(@.slot == 'shoes')].id") + "}";
    }

    @Test
    void anEmptyClosetStartsWithPlacesAndTheFirstFivePieces() throws Exception {
        mvc.perform(get("/api/closet").cookie(OWNER)).andExpect(status().isOk())
                .andExpect(jsonPath("$.twin.chosen").value(nullValue()))
                .andExpect(jsonPath("$.twin.pictures", hasSize(0)))
                .andExpect(jsonPath("$.places", hasSize(3)))
                .andExpect(jsonPath("$.places[0].name").value("Street"))
                .andExpect(jsonPath("$.places[1].name").value("Office"))
                .andExpect(jsonPath("$.places[2].name").value("Evening"))
                .andExpect(jsonPath("$.places[0].file").value(nullValue()))
                .andExpect(jsonPath("$.garments", hasSize(5)))
                .andExpect(jsonPath("$.garments[0].name").value("Striped sweater"))
                .andExpect(jsonPath("$.garments[0].state").value("owned"))
                .andExpect(jsonPath("$.garments[1].price").value("\u20ac35.00"))
                .andExpect(jsonPath("$.garments[4].slot").value("shoes"))
                .andExpect(jsonPath("$.looks", hasSize(0)))
                .andExpect(jsonPath("$.free.looks").value(Allowance.PER_DAY / Allowance.PER_LOOK));
        // Every piece has its card picture, served as a JPEG the phone may keep.
        String card = JsonPath.read(state(), "$.garments[2].card");
        byte[] jpeg = mvc.perform(get("/pictures/" + card).cookie(OWNER)).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/jpeg"))
                .andExpect(header().string("Cache-Control", "max-age=31536000, private, immutable"))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(jpeg.length).isGreaterThan(5000);
        mvc.perform(get("/pictures/00000000-0000-0000-0000-000000000000.jpg").cookie(OWNER)).andExpect(status().isNotFound());
    }

    /** A Closet whose places were drawn with older words gets them drawn again, so the twin stops looking pasted in. */
    @Test
    void placesDrawnTheOldWayAreDrawnAgain() throws Exception {
        String s = aTwin();
        mvc.perform(change(post("/api/looks"), wear(s, "Striped sweater", "Black jeans", "Street"))).andExpect(status().isOk());
        jdbc.update("UPDATE setting SET setting_value = '1' WHERE name = 'base-style'");
        starter.run(new DefaultApplicationArguments());
        cloudflare.reset();
        String after = state();
        assertThat((Object) JsonPath.read(after, "$.places[0].file")).isNull();
        mvc.perform(change(post("/api/looks"), wear(after, "Grey hoodie", "Chinos", "Street"))).andExpect(status().isOk());
        assertThat(cloudflare.asked).hasSize(2);
        assertThat(cloudflare.asked.get(0).prompt()).contains("Relight the person to match the scene");
        // Started again with nothing new: the places just drawn stay.
        starter.run(new DefaultApplicationArguments());
        assertThat((String) JsonPath.read(state(), "$.places[0].file")).isNotBlank();
    }

    @Test
    void nothingCanBeWornBeforeATwinIsChosen() throws Exception {
        String s = state();
        mvc.perform(change(post("/api/looks"), wear(s, "Striped sweater", "Black jeans", "Street")))
                .andExpect(status().isConflict());
        assertThat(cloudflare.asked).isEmpty();
    }

    @Test
    void theFirstLookInAPlacePutsTheTwinThereAndLaterLooksOnlyChangeTheClothes() throws Exception {
        String s = aTwin();
        assertThat(cloudflare.asked).hasSize(1);
        assertThat(cloudflare.asked.get(0).prompt()).startsWith("Full-body studio photograph of ");
        assertThat(cloudflare.asked.get(0).pictures()).isZero();

        // Street, striped sweater + jeans + sneakers: the twin is put on the street, then dressed.
        String first = mvc.perform(change(post("/api/looks"), wear(s, "Striped sweater", "Black jeans", "Street")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.looks", hasSize(1)))
                .andReturn().getResponse().getContentAsString();
        assertThat(cloudflare.asked).hasSize(3);
        var base = cloudflare.asked.get(1);
        assertThat(base.prompt()).contains("The person from image 1", "quiet city street",
                "Relight the person to match the scene");
        assertThat(base.pictures()).isEqualTo(1);
        var look = cloudflare.asked.get(2);
        // The sweater and the jeans have pictures of their own (images 2 and 3); the boots are words only.
        assertThat(look.prompt()).contains("Change only the clothes",
                "the navy and white striped cotton sweater from image 2",
                "the black slim denim jeans from image 3",
                "and the white leather low-top sneakers with white laces.");
        assertThat(look.pictures()).isEqualTo(3);
        long made = id(first, "$.made");
        assertThat(made).isEqualTo(id(first, "$.looks[0].id"));
        String file = JsonPath.read(first, "$.looks[0].file");
        mvc.perform(get("/pictures/" + file).cookie(OWNER)).andExpect(status().isOk());
        // The street now shows the twin standing there.
        assertThat((String) JsonPath.read(first, "$.places[0].file")).isNotBlank();
        assertThat((Object) JsonPath.read(first, "$.places[1].file")).isNull();

        // Same street, other clothes: one picture, not two.
        String second = mvc.perform(change(post("/api/looks"), wear(s, "Grey hoodie", "Chinos", "Street")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.looks", hasSize(2)))
                .andReturn().getResponse().getContentAsString();
        assertThat(cloudflare.asked).hasSize(4);
        // Newest first.
        assertThat(id(second, "$.looks[0].id")).isEqualTo(id(second, "$.made")).isNotEqualTo(made);

        // The very same outfit again opens the picture already made: nothing is asked of Cloudflare.
        mvc.perform(change(post("/api/looks"), wear(s, "Striped sweater", "Black jeans", "Street")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.looks", hasSize(2)))
                .andExpect(jsonPath("$.made").value((int) made));
        assertThat(cloudflare.asked).hasSize(4);

        // What is left today went down by what the five pictures cost.
        int left = JsonPath.read(state(), "$.free.looks");
        assertThat(left).isLessThan(Allowance.PER_DAY / Allowance.PER_LOOK).isGreaterThan(Allowance.PER_DAY / Allowance.PER_LOOK - 6);
    }

    @Test
    void aForgottenLookIsGoneWithItsPicture() throws Exception {
        String s = aTwin();
        String worn = mvc.perform(change(post("/api/looks"), wear(s, "Striped sweater", "Chinos", "Office")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String file = JsonPath.read(worn, "$.looks[0].file");
        mvc.perform(change(delete("/api/looks/" + id(worn, "$.made")), ""))
                .andExpect(status().isOk()).andExpect(jsonPath("$.looks", hasSize(0)));
        mvc.perform(get("/pictures/" + file).cookie(OWNER)).andExpect(status().isNotFound());
        // Forgetting it twice is no error: the look is gone either way.
        mvc.perform(change(delete("/api/looks/" + id(worn, "$.made")), "")).andExpect(status().isOk());
    }

    @Test
    void anotherTwinStartsWithNoLooksAndGetsItsOwnPictureOfEachPlace() throws Exception {
        String s = aTwin();
        mvc.perform(change(post("/api/looks"), wear(s, "Striped sweater", "Black jeans", "Street"))).andExpect(status().isOk());
        String two = mvc.perform(change(post("/api/twin/pictures"), "")).andExpect(status().isOk())
                .andExpect(jsonPath("$.twin.pictures", hasSize(2))).andReturn().getResponse().getContentAsString();
        long first = id(two, "$.twin.pictures[0].id"), other = id(two, "$.twin.pictures[1].id");
        mvc.perform(change(post("/api/twin/choose/" + other), "")).andExpect(status().isOk())
                .andExpect(jsonPath("$.twin.chosen").value((int) other))
                .andExpect(jsonPath("$.looks", hasSize(0)))
                .andExpect(jsonPath("$.places[0].file").value(nullValue()));
        cloudflare.reset();
        mvc.perform(change(post("/api/looks"), wear(s, "Striped sweater", "Black jeans", "Street")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.looks", hasSize(1)));
        assertThat(cloudflare.asked).hasSize(2);
        // Back to the first twin: its look is still there.
        mvc.perform(change(post("/api/twin/choose/" + first), "")).andExpect(status().isOk())
                .andExpect(jsonPath("$.looks", hasSize(1)));
        mvc.perform(change(post("/api/twin/choose/999999"), "")).andExpect(status().isNotFound());
    }

    @Test
    void whenTodaysFreePicturesAreGoneThePageIsToldSoAndNothingIsKept() throws Exception {
        String s = aTwin();
        cloudflare.refuse = new PictureMaker.Spent();
        mvc.perform(change(post("/api/looks"), wear(s, "Striped sweater", "Black jeans", "Street")))
                .andExpect(status().isTooManyRequests());
        mvc.perform(get("/api/closet").cookie(OWNER))
                .andExpect(jsonPath("$.looks", hasSize(0)))
                .andExpect(jsonPath("$.free.looks").value(0));
        // With nothing left the app no longer asks Cloudflare at all.
        cloudflare.reset();
        mvc.perform(change(post("/api/looks"), wear(s, "Striped sweater", "Black jeans", "Street")))
                .andExpect(status().isTooManyRequests());
        assertThat(cloudflare.asked).isEmpty();
    }

    @Test
    void aPictureServiceThatIsDownIsATryAgainNotALostDay() throws Exception {
        String s = aTwin();
        int before = JsonPath.read(state(), "$.free.looks");
        cloudflare.refuse = new PictureMaker.Down("no answer");
        mvc.perform(change(post("/api/looks"), wear(s, "Striped sweater", "Black jeans", "Street")))
                .andExpect(status().isBadGateway());
        assertThat((int) JsonPath.read(state(), "$.free.looks")).isEqualTo(before);
    }

    @Test
    void aLookNeedsSomethingToWearAndPiecesInTheirOwnPlace() throws Exception {
        String s = aTwin();
        long street = id(s, "$.places[0].id"), boots = id(s, "$.garments[?(@.slot == 'shoes')].id");
        mvc.perform(change(post("/api/looks"), "{\"place\":" + street + "}")).andExpect(status().isBadRequest());
        // Boots are not a top.
        mvc.perform(change(post("/api/looks"), "{\"place\":" + street + ",\"top\":" + boots + "}")).andExpect(status().isBadRequest());
        mvc.perform(change(post("/api/looks"), "{\"place\":999999,\"shoes\":" + boots + "}")).andExpect(status().isBadRequest());
        // Boots alone are fine: one garment, words only.
        cloudflare.reset();
        mvc.perform(change(post("/api/looks"), "{\"place\":" + street + ",\"shoes\":" + boots + "}")).andExpect(status().isOk());
        assertThat(cloudflare.asked.get(1).prompt())
                .contains("now wears the white leather low-top sneakers with white laces.");
        assertThat(cloudflare.asked.get(1).pictures()).isEqualTo(1);
    }
}
