package work.osmosis.closet.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The talk with Google's video service, against a stand-in that answers as the real one did on 2026-11-30. */
class GeminiSpinMakerTest {

    private HttpServer google;
    private final List<String> seen = new ArrayList<>();
    private String sentBody;
    private String sentKey;
    private int interactionStatus = 200;
    private String interactionAnswer;
    private int statesBeforeActive = 1;
    private byte[] clip;

    @BeforeEach
    void start() throws Exception {
        clip = new byte[2000];
        System.arraycopy(new byte[] {0, 0, 0, 24, 'f', 't', 'y', 'p'}, 0, clip, 0, 8);
        google = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        interactionAnswer = "{\"id\":\"i1\",\"status\":\"completed\",\"outputs\":[{\"type\":\"video\",\"mime_type\":\"video/mp4\",\"uri\":\""
                + "http://127.0.0.1:" + google.getAddress().getPort() + "/v1beta/files/abc123:download?alt=media\"}],\"usage\":{}}";
        google.createContext("/", this::answer);
        google.start();
    }

    @AfterEach
    void stop() {
        google.stop(0);
    }

    private void answer(HttpExchange x) throws java.io.IOException {
        String path = x.getRequestURI().toString();
        seen.add(x.getRequestMethod() + " " + path);
        byte[] out;
        int status = 200;
        if (path.equals("/v1beta/interactions")) {
            sentBody = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            sentKey = x.getRequestHeaders().getFirst("x-goog-api-key");
            status = interactionStatus;
            out = interactionAnswer.getBytes(StandardCharsets.UTF_8);
        } else if (path.equals("/v1beta/files/abc123")) {
            out = ("{\"name\":\"files/abc123\",\"state\":\"" + (statesBeforeActive-- > 0 ? "PROCESSING" : "ACTIVE") + "\"}").getBytes(StandardCharsets.UTF_8);
        } else if (path.equals("/v1beta/files/abc123:download?alt=media")) {
            out = clip;
        } else {
            status = 404;
            out = new byte[0];
        }
        x.sendResponseHeaders(status, out.length == 0 ? -1 : out.length);
        if (out.length > 0) {
            x.getResponseBody().write(out);
        }
        x.close();
    }

    private GeminiSpinMaker maker(String key) {
        GeminiSpinMaker m = new GeminiSpinMaker(key, "http://127.0.0.1:" + google.getAddress().getPort() + "/v1beta");
        m.pause = Duration.ofMillis(10);
        return m;
    }

    @Test
    void theLookGoesOutTwiceAndTheClipComesBackOnceItIsWritten() {
        byte[] start = {(byte) 0xFF, (byte) 0xD8, 1, 2, 3};
        byte[] made = maker("secret-key").make(start, "Turn \"once\" on the spot.");
        assertThat(made).isEqualTo(clip);
        assertThat(sentKey).isEqualTo("secret-key");
        String picture = Base64.getEncoder().encodeToString(start);
        assertThat(sentBody)
                .contains("\"model\":\"gemini-omni-1.2-flash\"")
                .contains("{\"type\":\"image\",\"data\":\"" + picture + "\",\"mime_type\":\"image/jpeg\"},{\"type\":\"image\",\"data\":\"" + picture + "\"")
                .contains("{\"type\":\"text\",\"text\":\"Turn \\\"once\\\" on the spot.\"}")
                .contains("\"response_format\":{\"type\":\"video\",\"duration\":\"5s\",\"resolution\":\"720p\",\"aspect_ratio\":\"9:16\",\"delivery\":\"uri\"}")
                .doesNotContain("secret-key");
        // Asked whether the file is ready until it is, then fetched by the name before the colon.
        assertThat(seen).containsExactly("POST /v1beta/interactions", "GET /v1beta/files/abc123", "GET /v1beta/files/abc123",
                "GET /v1beta/files/abc123:download?alt=media");
    }

    @Test
    void aClipSentInTheAnswerItselfIsTakenAsIs() {
        interactionAnswer = "{\"outputs\":[{\"type\":\"text\",\"text\":\"here\"},{\"type\":\"video\",\"data\":\"" + Base64.getEncoder().encodeToString(clip) + "\"}]}";
        assertThat(maker("k").make(new byte[] {1}, "turn")).isEqualTo(clip);
        assertThat(seen).containsExactly("POST /v1beta/interactions");
    }

    @Test
    void noCreditIsARefusalThatSaysSo() {
        interactionStatus = 429;
        interactionAnswer = "{\"error\":{\"code\":429,\"message\":\"You exceeded your current quota for key secret-key.\",\"status\":\"RESOURCE_EXHAUSTED\"}}";
        assertThatThrownBy(() -> maker("secret-key").make(new byte[] {1}, "turn"))
                .isInstanceOf(SpinMaker.Refused.class).hasMessage("no credit left, or too many at once");
    }

    @Test
    void aRefusedPictureGivesGooglesOwnReasonWithoutTheKey() {
        interactionStatus = 400;
        interactionAnswer = "{\"error\":{\"code\":400,\"message\":\"The image was blocked (key secret-key).\\nMore detail.\"}}";
        assertThatThrownBy(() -> maker("secret-key").make(new byte[] {1}, "turn"))
                .isInstanceOf(SpinMaker.Refused.class).hasMessage("The image was blocked (key ***).");
    }

    @Test
    void aServerFaultOrSomethingThatIsNoClipIsWorthAnotherTry() {
        interactionStatus = 503;
        assertThatThrownBy(() -> maker("k").make(new byte[] {1}, "turn")).isInstanceOf(SpinMaker.Down.class);
        interactionStatus = 200;
        interactionAnswer = "{\"status\":\"failed\",\"outputs\":[]}";
        assertThatThrownBy(() -> maker("k").make(new byte[] {1}, "turn")).isInstanceOf(SpinMaker.Down.class).hasMessageContaining("without a clip");
        clip = "<html>not a clip</html>".getBytes(StandardCharsets.UTF_8);
        interactionAnswer = "{\"outputs\":[{\"type\":\"video\",\"data\":\"" + Base64.getEncoder().encodeToString(clip) + "\"}]}";
        assertThatThrownBy(() -> maker("k").make(new byte[] {1}, "turn")).isInstanceOf(SpinMaker.Down.class).hasMessage("what came back is not a clip");
    }

    @Test
    void withoutAKeyNothingIsSent() {
        GeminiSpinMaker m = maker(" ");
        assertThat(m.ready()).isFalse();
        assertThatThrownBy(() -> m.make(new byte[] {1}, "turn")).isInstanceOf(SpinMaker.Down.class);
        assertThat(seen).isEmpty();
    }
}
