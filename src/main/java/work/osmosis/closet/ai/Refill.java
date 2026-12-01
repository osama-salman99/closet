package work.osmosis.closet.ai;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * While Cloudflare refuses pictures, asks it again from time to time, so the owner never has to find out by
 * tapping when the free allowance is back. The question is a real picture, the smallest there is: a refusal costs
 * nothing, and the one that is made costs 7 of the day's 10,000.
 */
@Component
public class Refill {

    private static final Logger log = LoggerFactory.getLogger(Refill.class);
    static final int SIZE = 256;

    private final Allowance allowance;
    private final PictureMaker maker;

    public Refill(Allowance allowance, PictureMaker maker) {
        this.allowance = allowance;
        this.maker = maker;
    }

    @Scheduled(fixedDelayString = "${closet.refill-check-ms:20000}", initialDelayString = "${closet.refill-check-ms:20000}")
    public void check() {
        if (!allowance.due()) {
            return;
        }
        try {
            maker.make("a plain grey wall", 1, List.of(), SIZE, SIZE);
            allowance.used(Allowance.cost(SIZE, SIZE, List.of()));
            log.info("Cloudflare makes pictures again: the free allowance is back");
        } catch (PictureMaker.Spent e) {
            allowance.spent();
        } catch (PictureMaker.Down e) {
            allowance.checkLater();
        }
    }
}
