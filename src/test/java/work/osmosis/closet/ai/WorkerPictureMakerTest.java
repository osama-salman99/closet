package work.osmosis.closet.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What is sent to the Cloudflare Worker, and what each of its answers becomes, against a stand-in on this machine. */
class WorkerPictureMakerTest {

    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2, 3};

    HttpServer server;
    final AtomicReference<String> path = new AtomicReference<>(), token = new AtomicReference<>(),
            type = new AtomicReference<>(), body = new AtomicReference<>();
    volatile int status = 200;
    volatile byte[] answer = JPEG;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            path.set(exchange.getRequestMethod() + " " + exchange.getRequestURI());
            token.set(exchange.getRequestHeaders().getFirst("x-closet-token"));
            type.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1));
            exchange.sendResponseHeaders(status, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private WorkerPictureMaker maker() {
        return new WorkerPictureMaker("http://127.0.0.1:" + server.getAddress().getPort(), "the-token");
    }

    @Test
    void theWordsTheSizeTheSeedAndThePicturesGoOutAsOneForm() {
        byte[] made = maker().make("Change only the clothes", 5, List.of(new byte[] {65, 66, 67}, new byte[] {68, 69}));

        assertThat(made).isEqualTo(JPEG);
        assertThat(path.get()).isEqualTo("POST /?model=flux-2-klein-4b");
        assertThat(token.get()).isEqualTo("the-token");
        assertThat(type.get()).startsWith("multipart/form-data; boundary=");
        String boundary = "--" + type.get().substring(type.get().indexOf('=') + 1);
        String[] parts = body.get().split(Pattern.quote(boundary));
        // Nothing before the first boundary, "--" after the last.
        assertThat(parts).hasSize(8);
        assertThat(parts[0]).isEmpty();
        assertThat(parts[1]).isEqualTo("\r\nContent-Disposition: form-data; name=\"prompt\"\r\n\r\nChange only the clothes\r\n");
        assertThat(parts[2]).isEqualTo("\r\nContent-Disposition: form-data; name=\"width\"\r\n\r\n768\r\n");
        assertThat(parts[3]).isEqualTo("\r\nContent-Disposition: form-data; name=\"height\"\r\n\r\n1024\r\n");
        assertThat(parts[4]).isEqualTo("\r\nContent-Disposition: form-data; name=\"seed\"\r\n\r\n5\r\n");
        assertThat(parts[5]).isEqualTo("\r\nContent-Disposition: form-data; name=\"input_image_0\"; filename=\"i0.jpg\"\r\n"
                + "Content-Type: image/jpeg\r\n\r\nABC\r\n");
        assertThat(parts[6]).isEqualTo("\r\nContent-Disposition: form-data; name=\"input_image_1\"; filename=\"i1.jpg\"\r\n"
                + "Content-Type: image/jpeg\r\n\r\nDE\r\n");
        assertThat(parts[7]).isEqualTo("--\r\n");
    }

    @Test
    void aUsedUpDayIsSaidApartFromABrokenService() {
        status = 429;
        answer = "4006: you have used up your daily free allocation of 10,000 neurons".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> maker().make("x", 1, List.of())).isInstanceOf(PictureMaker.Spent.class);

        status = 502;
        answer = "boom".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> maker().make("x", 1, List.of())).isInstanceOf(PictureMaker.Down.class);

        // A 200 that is not a JPEG (an error page, say) is no picture either.
        status = 200;
        answer = "<html>".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> maker().make("x", 1, List.of())).isInstanceOf(PictureMaker.Down.class);
    }

    @Test
    void withoutItsAddressOrTokenItSaysSoInsteadOfCalling() {
        assertThatThrownBy(() -> new WorkerPictureMaker("", "").make("x", 1, List.of()))
                .isInstanceOf(PictureMaker.Down.class).hasMessageContaining("not set up");
        assertThat(path.get()).isNull();
    }
}
