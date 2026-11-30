package work.osmosis.closet;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Color;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import work.osmosis.closet.domain.Look;
import work.osmosis.closet.domain.LookRepository;
import work.osmosis.closet.domain.PlaceRepository;
import work.osmosis.closet.domain.Setting;
import work.osmosis.closet.domain.SettingRepository;
import work.osmosis.closet.domain.TwinPicture;
import work.osmosis.closet.domain.TwinPictureRepository;

/**
 * Closet has one twin, the owner's, handed over as a picture in a folder on the server: at start the newest one
 * there becomes the twin, the folder is emptied, and every other twin goes with the looks made on it.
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
    @Autowired TwinPictureRepository twins;
    @Autowired LookRepository looks;
    @Autowired SettingRepository settings;
    @Autowired Pictures pictures;
    @Autowired PlaceRepository places;

    @Test
    void theNewestPictureInTheInboxBecomesTheOnlyTwin() throws Exception {
        // Before: two twins (from when there could be several), a look on each, and the old words twins were drawn from.
        starter.run(new DefaultApplicationArguments());
        long street = places.findAllByOrderByPositionAscIdAsc().get(0).getId();
        TwinPicture old = TestTwin.give(twins, pictures);
        TwinPicture other = twins.save(new TwinPicture(pictures.save(TestTwin.jpeg(Color.BLUE), "jpg")));
        String oldLook = pictures.save(TestTwin.jpeg(Color.RED), "jpg");
        String otherLook = pictures.save(TestTwin.jpeg(Color.GREEN), "jpg");
        looks.save(new Look("old", old.getId(), street, null, null, null, null, oldLook, 1));
        looks.save(new Look("other", other.getId(), street, null, null, null, null, otherLook, 1));
        settings.save(new Setting("twin-words", "someone"));

        Path inbox = Path.of("build/test-data-inbox/twin-inbox");
        Files.createDirectories(inbox);
        byte[] older = TestTwin.jpeg(Color.YELLOW), newest = TestTwin.jpeg(Color.ORANGE);
        Files.write(inbox.resolve("a.jpg"), older);
        Files.write(inbox.resolve("b.jpg"), newest);
        Files.writeString(inbox.resolve("notes.md"), "not a picture");

        starter.run(new DefaultApplicationArguments());

        assertThat(twins.findAll()).hasSize(1);
        TwinPicture twin = twins.findFirstByChosenTrue().orElseThrow();
        assertThat(pictures.read(twin.getFile())).isEqualTo(newest);
        assertThat(looks.findAll()).isEmpty();
        for (String gone : new String[] {old.getFile(), other.getFile(), oldLook, otherLook}) {
            assertThat(Path.of("build/test-data-inbox/pictures", gone)).doesNotExist();
        }
        assertThat(settings.findById("twin-words")).isEmpty();
        assertThat(inbox.resolve("a.jpg")).doesNotExist();
        assertThat(inbox.resolve("b.jpg")).doesNotExist();
        assertThat(inbox.resolve("notes.md")).exists();

        // A second start finds nothing new and keeps the twin and its looks.
        looks.save(new Look("kept", twin.getId(), street, null, null, null, null, pictures.save(newest, "jpg"), 1));
        starter.run(new DefaultApplicationArguments());
        assertThat(twins.findAll()).hasSize(1);
        assertThat(twins.findFirstByChosenTrue().orElseThrow().getId()).isEqualTo(twin.getId());
        assertThat(looks.findAll()).hasSize(1);
    }
}
