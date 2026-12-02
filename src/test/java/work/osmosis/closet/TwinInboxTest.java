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
import work.osmosis.closet.domain.Place;
import work.osmosis.closet.domain.PlaceRepository;
import work.osmosis.closet.domain.Setting;
import work.osmosis.closet.domain.SettingRepository;
import work.osmosis.closet.domain.TwinPicture;
import work.osmosis.closet.domain.TwinPictureRepository;

/**
 * Closet has one twin, the owner's, handed over as a picture in a folder on the server: at start the newest one
 * there becomes the twin, the folder is emptied, and every other twin goes with the looks made on it.
 * A picture of the twin standing in a place is handed over the same way, in a folder beside it.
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
    @Autowired Studio studio;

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

    @Test
    void aPictureLeftForAPlaceBecomesThatPlacesPictureAndClosetNeverDrawsOverIt() throws Exception {
        starter.run(new DefaultApplicationArguments());
        TwinPicture twin = twins.findFirstByChosenTrue().orElseGet(() -> TestTwin.give(twins, pictures));
        Place office = places.findAllByOrderByPositionAscIdAsc().get(1);
        String drawn = pictures.save(TestTwin.jpeg(Color.CYAN), "jpg");
        office.setBase(drawn, twin.getId());
        places.save(office);

        Path inbox = Path.of("build/test-data-inbox/place-inbox");
        Files.createDirectories(inbox);
        byte[] ready = TestTwin.jpeg(Color.MAGENTA);
        Files.write(inbox.resolve("office.jpg"), ready);
        Files.write(inbox.resolve("nowhere.jpg"), ready);

        starter.run(new DefaultApplicationArguments());

        Place after = places.findById(office.getId()).orElseThrow();
        assertThat(pictures.read(after.getBase())).isEqualTo(ready);
        assertThat(after.getBaseTwin()).isEqualTo(twin.getId());
        assertThat(Path.of("build/test-data-inbox/pictures", drawn)).doesNotExist();
        assertThat(inbox.resolve("office.jpg")).doesNotExist();
        assertThat(inbox.resolve("nowhere.jpg")).exists();

        // Closet draws the places nobody handed a picture for, and leaves this one alone.
        while (studio.prepareAPlace()) {
            assertThat(places.findById(office.getId()).orElseThrow().getBase()).isEqualTo(after.getBase());
        }
        assertThat(places.findAllByOrderByPositionAscIdAsc()).allSatisfy(p -> assertThat(p.getBase()).isNotNull());
        assertThat(pictures.read(places.findById(office.getId()).orElseThrow().getBase())).isEqualTo(ready);

        // A second start takes nothing twice.
        starter.run(new DefaultApplicationArguments());
        assertThat(places.findById(office.getId()).orElseThrow().getBase()).isEqualTo(after.getBase());
    }
}
