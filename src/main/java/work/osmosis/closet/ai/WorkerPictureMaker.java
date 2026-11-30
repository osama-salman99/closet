package work.osmosis.closet.ai;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Pictures from Cloudflare's own image model (FLUX.2 klein), on your Cloudflare account, through the
 * small "closet-ai" Worker in cloudflare/worker.js: the account's API token may not call the models itself.
 * Cloudflare keeps neither the words nor the pictures. A picture usually takes 3 to 10 seconds.
 */
@Component
public class WorkerPictureMaker implements PictureMaker {

    private static final Logger log = LoggerFactory.getLogger(WorkerPictureMaker.class);
    static final String MODEL = "flux-2-klein-4b";

    private final String url;
    private final String token;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public WorkerPictureMaker(@Value("${closet.ai.url:}") String url, @Value("${closet.ai.token:}") String token) {
        this.url = url;
        this.token = token;
    }

    @Override
    public byte[] make(String prompt, long seed, List<byte[]> images, int width, int height) {
        if (url.isBlank() || token.isBlank()) {
            throw new Down("the picture service is not set up (CLOSET_AI_URL, CLOSET_AI_TOKEN)");
        }
        String boundary = "closet" + UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        field(body, boundary, "prompt", prompt);
        field(body, boundary, "width", String.valueOf(width));
        field(body, boundary, "height", String.valueOf(height));
        field(body, boundary, "seed", String.valueOf(seed));
        for (int i = 0; i < images.size(); i++) {
            text(body, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"input_image_" + i + "\"; filename=\"i" + i
                    + ".jpg\"\r\nContent-Type: image/jpeg\r\n\r\n");
            body.writeBytes(images.get(i));
            text(body, "\r\n");
        }
        text(body, "--" + boundary + "--\r\n");
        HttpRequest request = HttpRequest.newBuilder(URI.create(url + "/?model=" + MODEL))
                .timeout(Duration.ofSeconds(120))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .header("x-closet-token", token)
                .header("User-Agent", "closet")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                .build();
        HttpResponse<byte[]> answer;
        try {
            answer = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException e) {
            throw new Down("no answer from the picture service: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Down("interrupted");
        }
        if (answer.statusCode() == 429) {
            throw new Spent();
        }
        byte[] bytes = answer.body();
        if (answer.statusCode() != 200 || bytes.length < 4 || (bytes[0] & 0xFF) != 0xFF || (bytes[1] & 0xFF) != 0xD8) {
            String said = new String(bytes, 0, Math.min(bytes.length, 300), StandardCharsets.UTF_8);
            log.warn("The picture service answered {}: {}", answer.statusCode(), said);
            throw new Down("the picture service answered " + answer.statusCode());
        }
        return bytes;
    }

    private static void field(ByteArrayOutputStream out, String boundary, String name, String value) {
        text(out, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n");
    }

    private static void text(ByteArrayOutputStream out, String s) {
        out.writeBytes(s.getBytes(StandardCharsets.UTF_8));
    }
}
