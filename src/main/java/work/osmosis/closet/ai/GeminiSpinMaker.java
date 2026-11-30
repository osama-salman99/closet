package work.osmosis.closet.ai;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Clips from Google's video model (Gemini Omni Flash) on your own Google AI Studio key. This one is paid:
 * about 7 cents a second at 720p, so a five-second turn is about 35 cents. The look's picture is sent twice, as
 * the first and the last frame, so the turn ends where it began and the clip loops without a jump.
 * The key travels in a header only and is never logged.
 */
@Component
public class GeminiSpinMaker implements SpinMaker {

    private static final Logger log = LoggerFactory.getLogger(GeminiSpinMaker.class);
    static final String MODEL = "gemini-omni-1.2-flash";
    private static final Pattern FILE_ID = Pattern.compile("files/([^:/?]+)");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final String key;
    private final String base;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    /** How long to wait between looks at a clip that is still being written (shortened by the tests). */
    Duration pause = Duration.ofSeconds(3);

    public GeminiSpinMaker(@Value("${closet.spin.key:}") String key,
            @Value("${closet.spin.url:https://generativelanguage.googleapis.com/v1beta}") String base) {
        this.key = key.strip();
        this.base = base;
    }

    @Override
    public boolean ready() {
        return !key.isBlank();
    }

    @Override
    public byte[] make(byte[] startJpeg, String prompt) {
        if (!ready()) {
            throw new Down("the clip service is not set up (GEMINI_API_KEY)");
        }
        String picture = Base64.getEncoder().encodeToString(startJpeg);
        ObjectNode body = JSON.createObjectNode();
        body.put("model", MODEL);
        ArrayNode input = body.putArray("input");
        for (int i = 0; i < 2; i++) {
            input.addObject().put("type", "image").put("data", picture).put("mime_type", "image/jpeg");
        }
        input.addObject().put("type", "text").put("text", prompt);
        body.putObject("response_format").put("type", "video").put("duration", "5s").put("resolution", "720p")
                .put("aspect_ratio", "9:16").put("delivery", "uri");

        JsonNode answer = JSON.readTree(text(send(HttpRequest.newBuilder(URI.create(base + "/interactions"))
                .timeout(Duration.ofMinutes(6))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))))));
        JsonNode video = video(answer);
        if (video == null) {
            log.warn("The clip service answered without a clip (status {})", answer.path("status").asString(""));
            throw new Down("the clip service answered without a clip");
        }
        byte[] clip;
        if (video.hasNonNull("data")) {
            clip = Base64.getDecoder().decode(video.get("data").asString());
        } else {
            // The address given already ends in ":download?alt=media"; the file's name is the part before the colon.
            Matcher id = FILE_ID.matcher(video.path("uri").asString(""));
            if (!id.find()) {
                throw new Down("the clip service gave no address for the clip");
            }
            String file = base + "/files/" + id.group(1);
            for (int tries = 0; ; tries++) {
                String state = JSON.readTree(text(send(HttpRequest.newBuilder(URI.create(file)).timeout(Duration.ofSeconds(60)).GET())))
                        .path("state").asString("");
                if (state.equals("ACTIVE")) {
                    break;
                }
                if (state.equals("FAILED") || tries >= 60) {
                    throw new Down("the clip was not finished (" + state + ")");
                }
                try {
                    Thread.sleep(pause);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new Down("interrupted");
                }
            }
            clip = send(HttpRequest.newBuilder(URI.create(file + ":download?alt=media")).timeout(Duration.ofMinutes(3)).GET());
        }
        // An MP4 says so in its first bytes ("....ftyp").
        if (clip.length < 12 || clip[4] != 'f' || clip[5] != 't' || clip[6] != 'y' || clip[7] != 'p') {
            throw new Down("what came back is not a clip");
        }
        return clip;
    }

    private byte[] send(HttpRequest.Builder request) {
        HttpResponse<byte[]> answer;
        try {
            answer = http.send(request.header("x-goog-api-key", key).header("User-Agent", "closet").build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException e) {
            throw new Down("no answer from the clip service: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Down("interrupted");
        }
        int status = answer.statusCode();
        if (status == 200) {
            return answer.body();
        }
        String said = text(answer.body());
        String why = "";
        try {
            why = JSON.readTree(said).path("error").path("message").asString("");
        } catch (RuntimeException e) {
            // Not JSON: the number alone has to do.
        }
        why = why.replace(key, "***");
        log.warn("The clip service answered {}: {}", status, why.isBlank() ? said.substring(0, Math.min(said.length(), 200)).replace(key, "***") : why);
        if (status >= 400 && status < 500) {
            // 400 the picture or words refused, 403 the key, 429 no credit or too many at once.
            throw new Refused(status == 429 ? "no credit left, or too many at once" : status == 403 || status == 401 ? "the key was not accepted"
                    : why.isBlank() ? "it said " + status : shorten(why));
        }
        throw new Down("the clip service answered " + status);
    }

    private static String shorten(String why) {
        String line = why.strip().split("\\R", 2)[0];
        return line.length() > 140 ? line.substring(0, 140) + "…" : line;
    }

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    /** The part of the answer that is the clip, wherever the service put it. */
    private static JsonNode video(JsonNode node) {
        if (node == null) {
            return null;
        }
        if (node.isObject() && ("video".equals(node.path("type").asString("")) || "video/mp4".equals(node.path("mime_type").asString("")))
                && (node.hasNonNull("uri") || node.hasNonNull("data"))) {
            return node;
        }
        if (node.isContainer()) {
            for (JsonNode child : node) {
                JsonNode found = video(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
