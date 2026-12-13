package work.osmosis.closet;

import work.osmosis.closet.domain.TwinPictureRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import eu.osmosis.auth.core.SsoCookie;
import jakarta.servlet.http.Cookie;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import javax.imageio.ImageIO;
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
import org.junit.jupiter.api.AfterAll;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import work.osmosis.closet.ai.SpinMaker;

/** The spin: asked for once per look, made in the background, kept with the look, and never more than a few a day. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:${random.uuid};DB_CLOSE_DELAY=-1",
        "management.server.port=0",
        "closet.data-dir=build/test-data-spins"
})
@AutoConfigureMockMvc
@Import({FakePictureMaker.Config.class, FakeSpinMaker.Config.class})
class SpinsTest {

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
    @Autowired FakeSpinMaker google;

    private static final Cookie OWNER = new Cookie(SsoCookie.NAME,
            SsoCookie.mint("test-signing-key", "owner", System.currentTimeMillis() / 1000 + 3600));
    private static final Path PICTURES = Path.of("build/test-data-spins/pictures");

    @BeforeEach
    void fresh() {
        for (String table : new String[] {"look", "twin_picture", "garment", "place", "day_use", "setting"}) {
            jdbc.update("DELETE FROM " + table);
        }
        starter.run(new DefaultApplicationArguments());
        wardrobe.run(null);
        cloudflare.reset();
        google.reset();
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

    /** A twin and this many different looks; answers the looks' ids, oldest first. */
    private long[] looks(int count) throws Exception {
        TestTwin.give(twins, pictures);
        String s = mvc.perform(get("/api/closet").cookie(OWNER)).andReturn().getResponse().getContentAsString();
        long jeans = id(s, "$.garments[?(@.name == 'Black jeans')].id"), cords = id(s, "$.garments[?(@.name == 'Chinos')].id");
        long boots = id(s, "$.garments[?(@.slot == 'shoes')].id");
        long[] ids = new long[count];
        for (int i = 0; i < count; i++) {
            // Three places, each with jeans, with cords, and with jeans and boots.
            String body = "{\"place\":" + id(s, "$.places[" + (i % 3) + "].id") + ",\"bottom\":" + (i / 3 == 1 ? cords : jeans)
                    + (i / 3 == 2 ? ",\"shoes\":" + boots : "") + "}";
            ids[i] = id(mvc.perform(post("/api/looks").cookie(OWNER).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.made");
        }
        return ids;
    }

    private String spinOf(long look) throws Exception {
        List<String> found = JsonPath.read(state(), "$.looks[?(@.id == " + look + ")].spin");
        return found.isEmpty() ? null : found.get(0);
    }

    @Test
    void aSpinIsMadeInTheBackgroundAndKeptWithItsLook() throws Exception {
        long look = looks(1)[0];
        mvc.perform(get("/api/closet").cookie(OWNER))
                .andExpect(jsonPath("$.spins.ready").value(true))
                .andExpect(jsonPath("$.spins.left").value(Spins.PER_DAY))
                .andExpect(jsonPath("$.spins.price").value("$0.35"))
                .andExpect(jsonPath("$.looks[0].spin").doesNotExist());

        google.hold = new CountDownLatch(1);
        // The answer comes at once, saying the clip is on its way.
        mvc.perform(post("/api/looks/" + look + "/spin").cookie(OWNER).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.looks[0].turning").value(true))
                .andExpect(jsonPath("$.spins.left").value(Spins.PER_DAY - 1));
        // Asked again meanwhile: still one clip.
        mvc.perform(post("/api/looks/" + look + "/spin").cookie(OWNER).with(csrf())).andExpect(status().isOk());
        google.hold.countDown();
        await().atMost(Duration.ofSeconds(10)).until(() -> spinOf(look) != null);
        assertThat(google.asked).hasSize(1);

        // What went to the video model: the middle of the look, upright at 9:16, and the words for one even turn.
        BufferedImage start = ImageIO.read(new ByteArrayInputStream(google.asked.get(0).start()));
        assertThat(start.getWidth()).isEqualTo(576);
        assertThat(start.getHeight()).isEqualTo(1024);
        assertThat(google.asked.get(0).prompt())
                .contains("turns around once on the spot in a natural, relaxed way", "small, easy steps")
                .contains("The clothes (black slim denim jeans) stay exactly the same");

        String s = state();
        assertThat(JsonPath.<List<Boolean>>read(s, "$.looks[*].turning")).isEmpty();
        assertThat((int) JsonPath.read(s, "$.spins.left")).isEqualTo(Spins.PER_DAY - 1);
        // A look has one clip: asking again makes (and costs) nothing.
        mvc.perform(post("/api/looks/" + look + "/spin").cookie(OWNER).with(csrf())).andExpect(status().isOk());
        Thread.sleep(200);
        assertThat(google.asked).hasSize(1);
    }

    @Test
    void theClipIsServedInPartsAsPhonesAskForIt() throws Exception {
        long look = looks(1)[0];
        mvc.perform(post("/api/looks/" + look + "/spin").cookie(OWNER).with(csrf())).andExpect(status().isOk());
        await().atMost(Duration.ofSeconds(10)).until(() -> spinOf(look) != null);
        String clip = "/pictures/" + spinOf(look);
        assertThat(clip).endsWith(".mp4");
        mvc.perform(get(clip).cookie(OWNER))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "video/mp4"))
                .andExpect(header().string("Accept-Ranges", "bytes"))
                .andExpect(header().string("Cache-Control", "max-age=31536000, private, immutable"))
                .andExpect(content().bytes(FakeSpinMaker.CLIP));
        mvc.perform(get(clip).cookie(OWNER).header("Range", "bytes=0-1"))
                .andExpect(status().isPartialContent())
                .andExpect(header().string("Content-Range", "bytes 0-1/4000"))
                .andExpect(content().bytes(new byte[] {0, 0}));
        mvc.perform(get(clip).cookie(OWNER).header("Range", "bytes=3990-"))
                .andExpect(status().isPartialContent())
                .andExpect(header().string("Content-Range", "bytes 3990-3999/4000"));
        mvc.perform(get("/pictures/00000000-0000-0000-0000-000000000000.mp4").cookie(OWNER)).andExpect(status().isNotFound());
    }

    @Test
    void aForgottenLookTakesItsClipWithIt() throws Exception {
        long look = looks(1)[0];
        mvc.perform(post("/api/looks/" + look + "/spin").cookie(OWNER).with(csrf())).andExpect(status().isOk());
        await().atMost(Duration.ofSeconds(10)).until(() -> spinOf(look) != null);
        String clip = spinOf(look);
        assertThat(PICTURES.resolve(clip)).exists();
        mvc.perform(delete("/api/looks/" + look).cookie(OWNER).with(csrf())).andExpect(jsonPath("$.looks", hasSize(0)));
        assertThat(PICTURES.resolve(clip)).doesNotExist();
    }

    @Test
    void aRefusedSpinSaysWhyAndCountsForNothing() throws Exception {
        long look = looks(1)[0];
        google.refuse = new SpinMaker.Refused("no credit left, or too many at once");
        mvc.perform(post("/api/looks/" + look + "/spin").cookie(OWNER).with(csrf())).andExpect(status().isOk());
        await().atMost(Duration.ofSeconds(10)).until(() -> JsonPath.<List<String>>read(state(), "$.looks[*].spinProblem").size() == 1);
        String s = state();
        assertThat((String) JsonPath.read(s, "$.looks[0].spinProblem")).isEqualTo("Google refused the spin: no credit left, or too many at once.");
        assertThat((int) JsonPath.read(s, "$.spins.left")).isEqualTo(Spins.PER_DAY);
        // Tried again once it works: the complaint goes and the clip comes.
        google.refuse = null;
        mvc.perform(post("/api/looks/" + look + "/spin").cookie(OWNER).with(csrf())).andExpect(status().isOk());
        await().atMost(Duration.ofSeconds(10)).until(() -> spinOf(look) != null);
        assertThat(JsonPath.<List<String>>read(state(), "$.looks[*].spinProblem")).isEmpty();
    }

    @Test
    void noMoreThanAFewPaidClipsInADay() throws Exception {
        long[] ids = looks(Spins.PER_DAY + 1);
        assertThat(ids).hasSize(Spins.PER_DAY + 1).doesNotHaveDuplicates();
        for (int i = 0; i < Spins.PER_DAY; i++) {
            long look = ids[i];
            mvc.perform(post("/api/looks/" + look + "/spin").cookie(OWNER).with(csrf())).andExpect(status().isOk());
            await().atMost(Duration.ofSeconds(10)).until(() -> spinOf(look) != null);
        }
        mvc.perform(get("/api/closet").cookie(OWNER)).andExpect(jsonPath("$.spins.left").value(0));
        mvc.perform(post("/api/looks/" + ids[Spins.PER_DAY] + "/spin").cookie(OWNER).with(csrf()))
                .andExpect(status().isTooManyRequests());
        assertThat(google.asked).hasSize(Spins.PER_DAY);
        // Forgetting a look does not give its spin back for today.
        mvc.perform(delete("/api/looks/" + ids[0]).cookie(OWNER).with(csrf())).andExpect(status().isOk());
        mvc.perform(get("/api/closet").cookie(OWNER)).andExpect(jsonPath("$.spins.left").value(0));
    }

    @Test
    void withoutTheKeyThereAreNoSpins() throws Exception {
        long look = looks(1)[0];
        google.ready = false;
        mvc.perform(get("/api/closet").cookie(OWNER)).andExpect(jsonPath("$.spins.ready").value(false));
        mvc.perform(post("/api/looks/" + look + "/spin").cookie(OWNER).with(csrf())).andExpect(status().isServiceUnavailable());
        mvc.perform(post("/api/looks/999999/spin").cookie(OWNER).with(csrf())).andExpect(status().isNotFound());
        assertThat(google.asked).isEmpty();
    }
}
