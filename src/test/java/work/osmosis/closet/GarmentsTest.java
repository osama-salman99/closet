package work.osmosis.closet;

import work.osmosis.closet.domain.TwinPictureRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import eu.osmosis.auth.core.SsoCookie;
import jakarta.servlet.http.Cookie;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.junit.jupiter.api.AfterAll;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import work.osmosis.closet.ai.PictureMaker;

/** The wardrobe: a piece added from a photo of it, changed, worn and taken out again. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:${random.uuid};DB_CLOSE_DELAY=-1",
        "management.server.port=0",
        "closet.data-dir=build/test-data-garments"
})
@AutoConfigureMockMvc
@Import(FakePictureMaker.Config.class)
class GarmentsTest {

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

    private static final Cookie OWNER = new Cookie(SsoCookie.NAME,
            SsoCookie.mint("test-signing-key", "owner", System.currentTimeMillis() / 1000 + 3600));
    private static final Path PICTURES = Path.of("build/test-data-garments/pictures");

    @BeforeEach
    void fresh() {
        for (String table : new String[] {"look", "twin_picture", "garment", "place", "day_use", "setting"}) {
            jdbc.update("DELETE FROM " + table);
        }
        starter.run(new DefaultApplicationArguments());
        wardrobe.run(null);
        cloudflare.reset();
    }

    /** A photo of something of one colour on a white wall, as a shop shows it. */
    private static byte[] photo(Color garment, int width, int height) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, width, height);
        g.setColor(garment);
        g.fillRect(width / 5, height / 6, width * 3 / 5, height * 2 / 3);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "jpg", out);
        return out.toByteArray();
    }

    private MockMultipartHttpServletRequestBuilder add(byte[] photo, String slot, String name, String state) {
        MockMultipartHttpServletRequestBuilder b = multipart("/api/garments");
        b.file(new MockMultipartFile("photo", "photo.jpg", "image/jpeg", photo));
        b.param("slot", slot).param("name", name).param("state", state);
        b.cookie(OWNER).with(csrf()).accept(MediaType.APPLICATION_JSON);
        return b;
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

    private static String text(String state, String path) {
        Object found = JsonPath.read(state, path);
        return String.valueOf(found instanceof List<?> list ? list.get(0) : found);
    }

    @Test
    void aPhotoBecomesAPieceWithATidyCardAndItsColourInWords() throws Exception {
        String s = mvc.perform(add(photo(new Color(22, 40, 92), 1600, 2000), "coat", "  Wool   overcoat ", "wish")
                        .param("price", "€129").param("url", "https://shop.example/coat"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.garments", hasSize(6)))
                .andReturn().getResponse().getContentAsString();
        long added = id(s, "$.added");
        String mine = "$.garments[?(@.id == " + added + ")]";
        assertThat(text(s, mine + ".name")).isEqualTo("Wool overcoat");
        assertThat(text(s, mine + ".slot")).isEqualTo("coat");
        assertThat(text(s, mine + ".state")).isEqualTo("wish");
        assertThat(text(s, mine + ".price")).isEqualTo("€129");
        // The colour is read from the photo and leads the words the picture maker gets.
        assertThat(text(s, mine + ".words")).isEqualTo("navy blue wool overcoat");
        // It comes last in the wardrobe.
        assertThat(id(s, "$.garments[5].id")).isEqualTo(added);

        // One square card was asked for, from the photo, described by those words.
        assertThat(cloudflare.asked).hasSize(1);
        FakePictureMaker.Asked card = cloudflare.asked.get(0);
        assertThat(card.width()).isEqualTo(768);
        assertThat(card.height()).isEqualTo(768);
        assertThat(card.pictures()).isEqualTo(1);
        assertThat(card.prompt()).startsWith("The same navy blue wool overcoat as in image 1 but with nobody wearing it");
        // The card is served like every picture.
        mvc.perform(get("/pictures/" + text(s, mine + ".card")).cookie(OWNER)).andExpect(status().isOk());
        // The photo itself is kept for the looks, no larger than 1024 on its longest side.
        String ref = jdbc.queryForObject("SELECT ref_file FROM garment WHERE id = ?", String.class, added);
        BufferedImage kept = ImageIO.read(new ByteArrayInputStream(Files.readAllBytes(PICTURES.resolve(ref))));
        assertThat(kept.getHeight()).isEqualTo(1024);
        assertThat(kept.getWidth()).isEqualTo(819);
    }

    @Test
    void aNameThatSaysItsColourIsNotGivenItTwice() throws Exception {
        String s = mvc.perform(add(photo(new Color(30, 80, 45), 800, 800), "top", "Dark green cardigan", "owned"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(text(s, "$.garments[?(@.id == " + id(s, "$.added") + ")].words")).isEqualTo("dark green cardigan");
    }

    @Test
    void withNoFreePicturesLeftThePhotoItselfBecomesTheCard() throws Exception {
        cloudflare.refuse = new PictureMaker.Spent();
        String s = mvc.perform(add(photo(new Color(120, 70, 30), 1200, 600), "shoes", "Suede loafers", "owned"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String card = text(s, "$.garments[?(@.id == " + id(s, "$.added") + ")].card");
        BufferedImage shown = ImageIO.read(new ByteArrayInputStream(Files.readAllBytes(PICTURES.resolve(card))));
        // Square, the whole photo inside it on white.
        assertThat(shown.getWidth()).isEqualTo(768);
        assertThat(shown.getHeight()).isEqualTo(768);
        assertThat(new Color(shown.getRGB(384, 20)).getRed()).isGreaterThan(240);
        assertThat(new Color(shown.getRGB(384, 384)).getBlue()).isLessThan(90);
    }

    @Test
    void aPictureServiceThatIsDownStillAddsThePiece() throws Exception {
        cloudflare.refuse = new PictureMaker.Down("no answer");
        mvc.perform(add(photo(new Color(200, 30, 30), 600, 600), "top", "Polo", "owned"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.garments", hasSize(6)));
    }

    @Test
    void whatIsNotAPictureOrHasNoNameIsRefused() throws Exception {
        mvc.perform(add("not a picture".getBytes(), "top", "Shirt", "owned")).andExpect(status().isBadRequest());
        mvc.perform(add(photo(Color.RED, 300, 300), "top", "   ", "owned")).andExpect(status().isBadRequest());
        mvc.perform(add(photo(Color.RED, 300, 300), "hat", "Cap", "owned")).andExpect(status().isBadRequest());
        mvc.perform(add(photo(Color.RED, 300, 300), "top", "Shirt", "lost")).andExpect(status().isBadRequest());
        mvc.perform(add(photo(Color.RED, 300, 300), "top", "Shirt", "wish").param("url", "javascript:alert(1)"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/closet").cookie(OWNER)).andExpect(jsonPath("$.garments", hasSize(5)));
        assertThat(cloudflare.asked).isEmpty();
    }

    @Test
    void aPieceCanBeRenamedArrivedAndReworded() throws Exception {
        String s = state();
        long sweater = id(s, "$.garments[?(@.name == 'Striped sweater')].id");
        String mine = "$.garments[?(@.id == " + sweater + ")]";
        String after = mvc.perform(patch("/api/garments/" + sweater).cookie(OWNER).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Red sweater\",\"state\":\"owned\",\"price\":\"\",\"words\":\"brick red knitted sweater\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(text(after, mine + ".name")).isEqualTo("Red sweater");
        assertThat(text(after, mine + ".state")).isEqualTo("owned");
        assertThat(text(after, mine + ".words")).isEqualTo("brick red knitted sweater");
        assertThat((Object) JsonPath.read(after, mine + ".price")).asString().isEqualTo("[null]");
        // Left out: unchanged.
        after = mvc.perform(patch("/api/garments/" + sweater).cookie(OWNER).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"state\":\"wish\"}")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(text(after, mine + ".name")).isEqualTo("Red sweater");
        assertThat(text(after, mine + ".state")).isEqualTo("wish");
        // Words cannot be emptied: the picture maker would have nothing to go on.
        mvc.perform(patch("/api/garments/" + sweater).cookie(OWNER).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"words\":\"  \"}")).andExpect(status().isBadRequest());
        mvc.perform(patch("/api/garments/999999").cookie(OWNER).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"state\":\"wish\"}")).andExpect(status().isNotFound());
    }

    @Test
    void aRemovedPieceTakesItsPicturesAndItsLooksWithIt() throws Exception {
        TestTwin.give(twins, pictures);
        String s = mvc.perform(get("/api/closet").cookie(OWNER)).andReturn().getResponse().getContentAsString();
        s = mvc.perform(add(photo(new Color(22, 40, 92), 800, 1000), "coat", "Overcoat", "wish"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        long coat = id(s, "$.added"), street = id(s, "$.places[0].id");
        long jeans = id(s, "$.garments[?(@.name == 'Black jeans')].id"), cords = id(s, "$.garments[?(@.name == 'Chinos')].id");
        String card = text(s, "$.garments[?(@.id == " + coat + ")].card");
        String ref = jdbc.queryForObject("SELECT ref_file FROM garment WHERE id = ?", String.class, coat);
        // Two looks: one with the coat, one without.
        s = mvc.perform(post("/api/looks").cookie(OWNER).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"place\":" + street + ",\"bottom\":" + jeans + ",\"coat\":" + coat + "}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String withCoat = text(s, "$.looks[0].file");
        // The coat goes over the rest.
        assertThat(cloudflare.asked.get(cloudflare.asked.size() - 1).prompt()).contains("navy blue overcoat from image 3 worn open on top");
        mvc.perform(post("/api/looks").cookie(OWNER).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"place\":" + street + ",\"bottom\":" + cords + "}")).andExpect(status().isOk());

        mvc.perform(delete("/api/garments/" + coat).cookie(OWNER).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.garments", hasSize(5)))
                .andExpect(jsonPath("$.looks", hasSize(1)))
                .andExpect(jsonPath("$.looks[0].bottom").value((int) cords));
        assertThat(PICTURES.resolve(card)).doesNotExist();
        assertThat(PICTURES.resolve(ref)).doesNotExist();
        assertThat(PICTURES.resolve(withCoat)).doesNotExist();
        // Removing what is already gone is not an error.
        mvc.perform(delete("/api/garments/" + coat).cookie(OWNER).with(csrf())).andExpect(status().isOk());
    }
}
