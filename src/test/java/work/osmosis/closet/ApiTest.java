package work.osmosis.closet;

import work.osmosis.closet.domain.TwinPictureRepository;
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
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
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
import org.junit.jupiter.api.AfterAll;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import work.osmosis.closet.ai.Allowance;
import work.osmosis.closet.ai.PictureMaker;
import work.osmosis.closet.ai.Refill;

/** The fitting room, end to end, with a stand-in for Cloudflare: a twin is chosen, looks are made, kept and forgotten. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:${random.uuid};DB_CLOSE_DELAY=-1",
        "management.server.port=0",
        "closet.data-dir=build/test-data-api",
        // The app's own "is the allowance back?" check runs only when a test asks for it.
        "closet.refill-check-ms=86400000"
})
@AutoConfigureMockMvc
@Import(FakePictureMaker.Config.class)
class ApiTest {

    static final FakeAuthServer AUTH = FakeAuthServer.start("test-signing-key");

    @DynamicPropertySource
    static void lookup(DynamicPropertyRegistry registry) {
        registry.add("osmosis.auth.lookup-url", AUTH::url);
    }

    @AfterAll
    static void stopAuth() {
        AUTH.close();
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired Starter starter;
    @Autowired TestWardrobe wardrobe;
    @Autowired FakePictureMaker cloudflare;
    @Autowired TwinPictureRepository twins;
    @Autowired Pictures pictures;
    @Autowired Allowance allowance;
    @Autowired Refill refill;
    @Autowired Studio studio;

    private static final Cookie OWNER = new Cookie(SsoCookie.NAME,
            SsoCookie.mint("test-signing-key", "owner", System.currentTimeMillis() / 1000 + 3600));

    /** Every test starts as the app's first start does: empty tables, then the starter places and the tests' wardrobe. */
    @BeforeEach
    void fresh() {
        for (String table : new String[] {"look", "twin_picture", "garment", "place", "day_use", "setting"}) {
            jdbc.update("DELETE FROM " + table);
        }
        starter.run(new DefaultApplicationArguments());
        wardrobe.run(null);
        cloudflare.reset();
        allowance.clock(Clock.systemUTC());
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

    /** The owner's twin in place; answers the state after. */
    private String aTwin() throws Exception {
        TestTwin.give(twins, pictures);
        return state();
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
                .andExpect(jsonPath("$.twin").value(nullValue()))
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
        assertThat(jpeg).startsWith((byte) 0xFF, (byte) 0xD8).hasSizeGreaterThan(1000);
        mvc.perform(get("/pictures/00000000-0000-0000-0000-000000000000.jpg").cookie(OWNER)).andExpect(status().isNotFound());
    }

    /** The usage panel's numbers: free outfits a day, turning videos left today, and those made and paid for this month. */
    @Test
    void theStateSaysWhatIsLeftAndWhatTheVideosCostThisMonth() throws Exception {
        String month = java.time.YearMonth.now(java.time.ZoneOffset.UTC).toString();
        String before = java.time.YearMonth.now(java.time.ZoneOffset.UTC).minusMonths(1).toString();
        jdbc.update("INSERT INTO setting (name, setting_value) VALUES (?, '2'), (?, '1'), (?, '5')",
                "spins-" + month + "-01", "spins-" + month + "-02", "spins-" + before + "-28");
        String s = state();
        assertThat((Integer) JsonPath.read(s, "$.free.perDay")).isEqualTo(Allowance.PER_DAY / Allowance.PER_LOOK);
        assertThat((Integer) JsonPath.read(s, "$.spins.perDay")).isEqualTo(6);
        assertThat((Integer) JsonPath.read(s, "$.spins.month")).isEqualTo(3);
        assertThat((String) JsonPath.read(s, "$.spins.monthCost")).isEqualTo("$1.05");
    }

    /** A Closet whose places were drawn with older words gets them drawn again, so the twin stops looking pasted in. */
    @Test
    void placesDrawnTheOldWayAreDrawnAgain() throws Exception {
        String s = aTwin();
        mvc.perform(change(post("/api/looks"), wear(s, "Striped sweater", "Black jeans", "Street"))).andExpect(status().isOk());
        jdbc.update("UPDATE setting SET setting_value = '1' WHERE name = 'base-style'");
        starter.run(new DefaultApplicationArguments());
        wardrobe.run(null);
        cloudflare.reset();
        String after = state();
        assertThat((Object) JsonPath.read(after, "$.places[0].file")).isNull();
        mvc.perform(change(post("/api/looks"), wear(after, "Grey hoodie", "Chinos", "Street"))).andExpect(status().isOk());
        assertThat(cloudflare.asked).hasSize(2);
        assertThat(cloudflare.asked.get(0).prompt()).contains("Relight the person to match the scene");
        // Started again with nothing new: the places just drawn stay.
        starter.run(new DefaultApplicationArguments());
        wardrobe.run(null);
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
        assertThat(cloudflare.asked).isEmpty();
        assertThat((String) JsonPath.read(s, "$.twin.file")).isNotBlank();

        // Street, striped sweater + jeans + sneakers: the twin is put on the street, then dressed.
        String first = mvc.perform(change(post("/api/looks"), wear(s, "Striped sweater", "Black jeans", "Street")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.looks", hasSize(1)))
                .andReturn().getResponse().getContentAsString();
        assertThat(cloudflare.asked).hasSize(2);
        var base = cloudflare.asked.get(0);
        assertThat(base.prompt()).contains("The person from image 1", "quiet city street",
                "Relight the person to match the scene");
        assertThat(base.pictures()).isEqualTo(1);
        var look = cloudflare.asked.get(1);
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
        assertThat(cloudflare.asked).hasSize(3);
        // Newest first.
        assertThat(id(second, "$.looks[0].id")).isEqualTo(id(second, "$.made")).isNotEqualTo(made);

        // The very same outfit again opens the picture already made: nothing is asked of Cloudflare.
        mvc.perform(change(post("/api/looks"), wear(s, "Striped sweater", "Black jeans", "Street")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.looks", hasSize(2)))
                .andExpect(jsonPath("$.made").value((int) made));
        assertThat(cloudflare.asked).hasSize(3);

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
    void everyPlaceGetsItsPictureBeforeItIsFirstUsed() throws Exception {
        String s = aTwin();
        assertThat((Object) JsonPath.read(s, "$.places[0].file")).isNull();

        // One place per check, in the order the page shows them, until none is left.
        assertThat(studio.prepareAPlace()).isTrue();
        assertThat((String) JsonPath.read(state(), "$.places[0].file")).isNotBlank();
        assertThat((Object) JsonPath.read(state(), "$.places[1].file")).isNull();
        assertThat(studio.prepareAPlace()).isTrue();
        assertThat(studio.prepareAPlace()).isTrue();
        assertThat(studio.prepareAPlace()).isFalse();
        assertThat(cloudflare.asked).hasSize(3);
        assertThat(cloudflare.asked.get(1).prompt()).contains("The person from image 1");
        String all = state();
        for (int i = 0; i < 3; i++) {
            String file = JsonPath.read(all, "$.places[" + i + "].file");
            mvc.perform(get("/pictures/" + file).cookie(OWNER)).andExpect(status().isOk());
        }

        // The first outfit in the office then takes one picture, not two, and the office keeps its picture.
        String office = JsonPath.read(all, "$.places[1].file");
        String worn = mvc.perform(change(post("/api/looks"), wear(s, "Striped sweater", "Black jeans", "Office")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(cloudflare.asked).hasSize(4);
        assertThat((String) JsonPath.read(worn, "$.places[1].file")).isEqualTo(office);
    }

    @Test
    void theAppDrawsNoPlaceByItselfWithoutATwinWithFewPicturesLeftOrWhileCloudflareRefuses() throws Exception {
        assertThat(studio.prepareAPlace()).isFalse();
        aTwin();

        // Nine outfits left: those are the owner's.
        allowance.used(Allowance.PER_DAY - Studio.KEEP_LOOKS * Allowance.PER_LOOK + 1);
        assertThat((int) JsonPath.read(state(), "$.free.looks")).isEqualTo(Studio.KEEP_LOOKS - 1);
        assertThat(studio.prepareAPlace()).isFalse();

        jdbc.update("DELETE FROM day_use");
        allowance.spent();
        assertThat(studio.prepareAPlace()).isFalse();
        assertThat(cloudflare.asked).isEmpty();
        assertThat((Object) JsonPath.read(state(), "$.places[0].file")).isNull();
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
    void aLateRefillIsFoundByTheAppItselfAndCostsNothingOfTheDay() throws Exception {
        String s = aTwin();
        int whole = Allowance.PER_DAY / Allowance.PER_LOOK;
        // A new day: nothing made yet, and Cloudflare still answers that yesterday's allowance is used up.
        jdbc.update("DELETE FROM day_use");
        cloudflare.reset();
        cloudflare.refuse = new PictureMaker.Spent();
        // The story plays an hour after midnight UTC, whatever time the test runs: from six hours after the usual
        // time the app stops saying "late" and points to the next day, and the test then failed for most of the day.
        Clock early = Clock.offset(Clock.systemUTC(),
                Duration.between(Instant.now(), LocalDate.now(ZoneOffset.UTC).atTime(1, 0).toInstant(ZoneOffset.UTC)));
        allowance.clock(early);
        long asked = early.millis();
        mvc.perform(change(post("/api/looks"), wear(s, "Striped sweater", "Black jeans", "Street")))
                .andExpect(status().isTooManyRequests());
        String waiting = state();
        assertThat((int) JsonPath.read(waiting, "$.free.looks")).isZero();
        // No time is promised; the page is told when the app asks Cloudflare again: five minutes on.
        assertThat((boolean) JsonPath.read(waiting, "$.free.late")).isTrue();
        assertThat(((Number) JsonPath.read(waiting, "$.free.resets")).longValue()).isZero();
        assertThat(((Number) JsonPath.read(waiting, "$.free.check")).longValue())
                .isBetween(asked + Duration.ofMinutes(4).toMillis(), asked + Duration.ofMinutes(6).toMillis());
        // Until Cloudflare has made a picture again no look is tried, and the app does not ask before it is time.
        cloudflare.reset();
        cloudflare.refuse = new PictureMaker.Spent();
        mvc.perform(change(post("/api/looks"), wear(s, "Striped sweater", "Black jeans", "Street")))
                .andExpect(status().isTooManyRequests());
        refill.check();
        assertThat(cloudflare.asked).isEmpty();

        // Five minutes on the app asks by itself, with the smallest picture there is. Still refused: five more.
        allowance.clock(Clock.offset(early, Duration.ofMinutes(6)));
        refill.check();
        assertThat(cloudflare.asked).hasSize(1);
        assertThat(cloudflare.asked.get(0).width()).isEqualTo(256);
        assertThat(cloudflare.asked.get(0).pictures()).isZero();
        assertThat((boolean) JsonPath.read(state(), "$.free.late")).isTrue();
        assertThat(((Number) JsonPath.read(state(), "$.free.check")).longValue())
                .isBetween(asked + Duration.ofMinutes(10).toMillis(), asked + Duration.ofMinutes(12).toMillis());

        // Cloudflare has refilled: the next check finds out, and the whole day is there without anyone tapping.
        allowance.clock(Clock.offset(early, Duration.ofMinutes(12)));
        cloudflare.reset();
        refill.check();
        assertThat(cloudflare.asked).hasSize(1);
        String back = state();
        assertThat((int) JsonPath.read(back, "$.free.looks")).isEqualTo(whole);
        assertThat((boolean) JsonPath.read(back, "$.free.late")).isFalse();
        assertThat(((Number) JsonPath.read(back, "$.free.check")).longValue()).isZero();
        // And then Cloudflare is left alone again.
        refill.check();
        assertThat(cloudflare.asked).hasSize(1);
        mvc.perform(change(post("/api/looks"), wear(s, "Striped sweater", "Black jeans", "Street")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.looks", hasSize(1)));
    }

    @Test
    void afterAUsedUpDayTheAppWaitsForTheRefillAndRemembersWhenItCame() throws Exception {
        String s = aTwin();
        int whole = Allowance.PER_DAY / Allowance.PER_LOOK;
        long midnight = Allowance.nextReset();
        // Most of today is used when Cloudflare says "used up": today's are gone, more at the next midnight UTC.
        jdbc.update("DELETE FROM day_use");
        jdbc.update("INSERT INTO day_use (use_day, neurons) VALUES (?, 9000)", Allowance.today());
        cloudflare.refuse = new PictureMaker.Spent();
        mvc.perform(change(post("/api/looks"), wear(s, "Striped sweater", "Black jeans", "Street")))
                .andExpect(status().isTooManyRequests());
        String gone = state();
        assertThat((int) JsonPath.read(gone, "$.free.looks")).isZero();
        assertThat((boolean) JsonPath.read(gone, "$.free.late")).isFalse();
        assertThat(((Number) JsonPath.read(gone, "$.free.resets")).longValue()).isEqualTo(midnight);

        // Two minutes into the new day Cloudflare still refuses: the count does not jump back to a full day.
        Duration toMidnight = Duration.ofMillis(midnight - System.currentTimeMillis());
        allowance.clock(Clock.offset(Clock.systemUTC(), toMidnight.plusMinutes(2)));
        cloudflare.reset();
        cloudflare.refuse = new PictureMaker.Spent();
        refill.check();
        assertThat(cloudflare.asked).hasSize(1);
        assertThat((int) JsonPath.read(state(), "$.free.looks")).isZero();
        assertThat((boolean) JsonPath.read(state(), "$.free.late")).isTrue();

        // An hour and four minutes in it makes a picture again: the day is whole, and that time is what the app
        // promises from now on.
        allowance.clock(Clock.offset(Clock.systemUTC(), toMidnight.plusMinutes(64)));
        cloudflare.reset();
        refill.check();
        String back = state();
        assertThat((int) JsonPath.read(back, "$.free.looks")).isEqualTo(whole);
        long usual = midnight + Duration.ofDays(1).plusMinutes(64).toMillis();
        assertThat(((Number) JsonPath.read(back, "$.free.resets")).longValue()).isBetween(usual - 5000, usual + 5000);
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
