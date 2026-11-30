package work.osmosis.closet;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import work.osmosis.closet.domain.TwinPictureRepository;

/**
 * The owner's description and ready-made twin pictures are handed over in a folder on the server, never in the
 * code: at start they are taken in once and the folder is left empty.
 */
@SpringBootTest(properties = {
        "SSO_SIGNING_KEY=inbox-test-key",
        "spring.datasource.url=jdbc:h2:mem:${random.uuid};DB_CLOSE_DELAY=-1",
        "management.server.port=0",
        "closet.data-dir=build/test-data-inbox"
})
@Import(FakePictureMaker.Config.class)
class TwinInboxTest {

    @Autowired Starter starter;
    @Autowired Studio studio;
    @Autowired TwinPictureRepository twins;
    @Autowired FakePictureMaker cloudflare;
    @Autowired Pictures pictures;

    @Test
    void whatIsLeftInTheInboxIsTakenInOnce() throws Exception {
        assertThat(studio.twinWords()).isEqualTo(Studio.ANYONE);
        Path inbox = Path.of("build/test-data-inbox/twin-inbox");
        Files.createDirectories(inbox);
        Files.writeString(inbox.resolve("words.txt"), "a tall woman in her forties\nwith short grey hair.\n");
        byte[] jpeg = cloudflare.make("x", 1, java.util.List.of());
        Files.write(inbox.resolve("b.jpg"), jpeg);
        Files.write(inbox.resolve("a.jpg"), jpeg);
        Files.writeString(inbox.resolve("notes.md"), "not a picture");
        long before = twins.count();

        starter.run(new DefaultApplicationArguments());

        assertThat(studio.twinWords()).isEqualTo("a tall woman in her forties with short grey hair.");
        assertThat(twins.count()).isEqualTo(before + 2);
        assertThat(pictures.read(twins.findAllByOrderByIdAsc().get((int) before).getFile())).isEqualTo(jpeg);
        assertThat(inbox.resolve("words.txt")).doesNotExist();
        assertThat(inbox.resolve("a.jpg")).doesNotExist();
        assertThat(inbox.resolve("notes.md")).exists();

        // A second start finds nothing new.
        starter.run(new DefaultApplicationArguments());
        assertThat(twins.count()).isEqualTo(before + 2);

        // The next twin is drawn from those words.
        cloudflare.reset();
        studio.anotherTwin();
        assertThat(cloudflare.asked.get(0).prompt())
                .startsWith("Full-body studio photograph of a tall woman in her forties with short grey hair. Dressed in a plain white");
    }
}
