package work.osmosis.closet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import eu.osmosis.auth.core.SsoCookie;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Who gets in: the owner (whoever the sign-in service, faked here, says is the owner) everywhere, a guest of another
 * app nowhere (the "no access" page, never the login), a closet:view user sees the closet and its pictures but makes
 * and changes nothing, a cookie the sign-in service refuses goes to the login, and the icons stay public. Each test
 * uses its own guest name, because the wall remembers the sign-in service's answer for 15 seconds.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:${random.uuid};DB_CLOSE_DELAY=-1",
        "management.server.port=0",
        "closet.data-dir=build/test-data-access"
})
@AutoConfigureMockMvc
@Import(FakePictureMaker.Config.class)
class AccessTest {

    static final String KEY = "access-test-key";
    static final FakeAuthServer AUTH = FakeAuthServer.start(KEY);

    @DynamicPropertySource
    static void lookup(DynamicPropertyRegistry registry) {
        registry.add("osmosis.auth.lookup-url", AUTH::url);
    }

    @AfterAll
    static void stop() {
        AUTH.close();
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    FakePictureMaker cloudflare;

    static final String[] PUBLIC_FILES = {"/favicon.svg", "/favicon.png", "/apple-touch-icon.png", "/manifest.json",
            "/icon-192.png", "/icon-512.png", "/icon-maskable-512.png", "/startup-dark.png",
            "/app.css", "/brand.css", "/version"};

    private static Cookie owner() {
        return new Cookie(SsoCookie.NAME, TestCookies.v1(KEY, "owner", TestCookies.inAnHour()));
    }

    private static Cookie guest(String user) {
        return new Cookie(SsoCookie.NAME, TestCookies.v2(KEY, user, TestCookies.inAnHour()));
    }

    private static MockHttpServletRequestBuilder page(String path, Cookie c) {
        return get(path).cookie(c).accept(MediaType.TEXT_HTML, MediaType.ALL);
    }

    private static MockHttpServletRequestBuilder api(MockHttpServletRequestBuilder b, Cookie c) {
        return b.cookie(c).accept(MediaType.APPLICATION_JSON);
    }

    private static MockHttpServletRequestBuilder change(MockHttpServletRequestBuilder b, Cookie c, String body) {
        return b.cookie(c).with(csrf()).accept(MediaType.APPLICATION_JSON)
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private String state() throws Exception {
        return mvc.perform(api(get("/api/closet"), owner())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    /** A garment's card picture: something only people let in may see. */
    private String aPicture() throws Exception {
        return "/pictures/" + JsonPath.read(state(), "$.garments[0].card");
    }

    @Test
    void theOwnerGetsEverything() throws Exception {
        mvc.perform(page("/", owner())).andExpect(status().isOk());
        mvc.perform(page("/index.html", owner())).andExpect(status().isOk())
                .andExpect(content().string(containsString("<title>Closet</title>")));
        for (String path : new String[] {"/api/closet", "/api/csrf", aPicture()}) {
            mvc.perform(get(path).cookie(owner())).andExpect(status().isOk());
        }
        mvc.perform(change(delete("/api/looks/999999"), owner(), "")).andExpect(status().isOk());
        assertThat(state()).contains("\"places\":[{");
        // The sign-in service said who the owner is; the app holds no key to tell by itself.
        assertThat(AUTH.hits("owner")).isPositive();
    }

    @Test
    void aCookieTheSignInServiceRefusesGoesToTheLogin() throws Exception {
        // An owner's cookie signed with some other key: the sign-in service answers 401, as for a forged cookie.
        Cookie forged = new Cookie(SsoCookie.NAME, TestCookies.v1("not-the-sign-in-key", "owner", TestCookies.inAnHour()));
        // A guest signed out everywhere: a fresh sign-in, never the "no access" page.
        AUTH.unauthorized("signed-out-guest");
        for (Cookie c : new Cookie[] {forged, guest("signed-out-guest")}) {
            mvc.perform(page("/", c))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(header().string("Location", startsWith("https://auth.example.test/?next=")));
        }
    }

    @Test
    void aGuestOfAnotherAppSeesTheNoAccessPageNeverTheLogin() throws Exception {
        AUTH.grant("notes-guest", "notes:edit");
        String picture = aPicture();
        String before = state();
        String html = mvc.perform(page("/", guest("notes-guest")))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Location"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andReturn().getResponse().getContentAsString();
        assertThat(html).contains("<h1>Closet</h1>", "Ask the owner for access.",
                "https://auth.example.test/logout?next=", "Sign out");

        for (org.springframework.test.web.servlet.RequestBuilder r : new org.springframework.test.web.servlet.RequestBuilder[] {
                api(get("/api/closet"), guest("notes-guest")),
                api(get("/api/csrf"), guest("notes-guest")),
                api(get(picture), guest("notes-guest")),
                api(get("/osmosis/me"), guest("notes-guest")),
                change(delete("/api/looks/1"), guest("notes-guest"), "")}) {
            mvc.perform(r)
                    .andExpect(status().isForbidden())
                    .andExpect(header().doesNotExist("Location"))
                    .andExpect(content().json("{\"error\":\"no access\"}", JsonCompareMode.STRICT));
        }
        // Their phone still gets the icons the home-screen app shows.
        mvc.perform(get("/manifest.json").cookie(guest("notes-guest"))).andExpect(status().isOk());
        assertThat(state()).isEqualTo(before);
    }

    @Test
    void aViewerSeesTheClosetButMakesAndChangesNothing() throws Exception {
        AUTH.grant("viewer", "closet:view", "notes:edit");
        String picture = aPicture();
        String before = state();
        long place = ((Number) JsonPath.read(before, "$.places[0].id")).longValue();
        long boots = ((Number) JsonPath.read(before, "$.garments[4].id")).longValue();
        int asked = cloudflare.asked.size();

        mvc.perform(page("/", guest("viewer"))).andExpect(status().isOk());
        for (String path : new String[] {"/api/closet", "/api/csrf", picture}) {
            mvc.perform(get(path).cookie(guest("viewer"))).andExpect(status().isOk());
        }
        mvc.perform(api(get("/osmosis/me"), guest("viewer")))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"user\":\"viewer\",\"owner\":false,\"privileges\":[\"closet:view\"]}",
                        JsonCompareMode.STRICT));

        for (org.springframework.test.web.servlet.RequestBuilder r : new org.springframework.test.web.servlet.RequestBuilder[] {
                change(post("/api/looks"), guest("viewer"), "{\"place\":" + place + ",\"shoes\":" + boots + "}"),
                change(delete("/api/looks/1"), guest("viewer"), ""),
                change(patch("/api/garments/" + boots), guest("viewer"), "{\"name\":\"Mine now\"}"),
                change(delete("/api/garments/" + boots), guest("viewer"), ""),
                multipart("/api/garments").file(new MockMultipartFile("photo", "p.jpg", "image/jpeg", new byte[] {1}))
                        .param("slot", "top").param("name", "Shirt").param("state", "owned")
                        .cookie(guest("viewer")).with(csrf()).accept(MediaType.APPLICATION_JSON)}) {
            mvc.perform(r)
                    .andExpect(status().isForbidden())
                    .andExpect(header().doesNotExist("Location"))
                    .andExpect(content().json("{\"error\":\"forbidden\"}", JsonCompareMode.STRICT));
        }
        assertThat(state()).isEqualTo(before);
        // Nothing was asked of Cloudflare, so a viewer cannot spend the day's free pictures either.
        assertThat(cloudflare.asked).hasSize(asked);
    }

    @Test
    void anEditorCanChangeTheCloset() throws Exception {
        AUTH.grant("editor", "closet:view", "closet:edit");
        long boots = ((Number) JsonPath.read(state(), "$.garments[4].id")).longValue();
        mvc.perform(change(patch("/api/garments/" + boots), guest("editor"), "{\"name\":\"Old boots\"}")).andExpect(status().isOk());
        assertThat((String) JsonPath.read(state(), "$.garments[4].name")).isEqualTo("Old boots");
    }

    @Test
    void theIconsAnswerAnyoneAndTheRestStillAsksForTheLogin() throws Exception {
        for (String path : PUBLIC_FILES) {
            mvc.perform(get(path)).andExpect(status().isOk());
        }
        for (String path : new String[] {"/", "/index.html", "/api/closet", "/api/csrf",
                "/pictures/00000000-0000-0000-0000-000000000000.jpg", "/osmosis/me", "/nothing-here"}) {
            mvc.perform(get(path))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(header().string("Location", startsWith("https://auth.example.test/?next=")));
        }
    }
}
