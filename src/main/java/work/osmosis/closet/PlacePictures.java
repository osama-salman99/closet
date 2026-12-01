package work.osmosis.closet;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Draws the twin into every place ahead of time, one place a minute. A place with no picture is a plain dark card
 * on the phone and reads as switched off; with its picture it shows where the outfit would be worn, and the first
 * outfit there takes one picture, not two.
 */
@Component
public class PlacePictures {

    private static final Logger log = LoggerFactory.getLogger(PlacePictures.class);
    /** After a picture that could not be made, how long before the next try. */
    static final long PAUSE_MS = 15 * 60_000L;

    private final Studio studio;
    private volatile long notBefore;

    public PlacePictures(Studio studio) {
        this.studio = studio;
    }

    @Scheduled(fixedDelayString = "${closet.place-check-ms:60000}", initialDelayString = "${closet.place-check-ms:60000}")
    public void check() {
        if (System.currentTimeMillis() < notBefore) {
            return;
        }
        try {
            if (studio.prepareAPlace()) {
                log.info("Drew the twin into a place that had no picture yet");
            }
        } catch (RuntimeException e) {
            notBefore = System.currentTimeMillis() + PAUSE_MS;
            log.warn("A place's picture could not be drawn; next try in 15 minutes: {}", e.getMessage());
        }
    }
}
