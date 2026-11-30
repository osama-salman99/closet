package work.osmosis.closet.ai;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import work.osmosis.closet.domain.DayUse;
import work.osmosis.closet.domain.DayUseRepository;

/**
 * Cloudflare gives the account 10,000 "neurons" of free model use a day, counted from midnight UTC, and
 * refuses further pictures once they are gone (nothing is ever charged). This keeps the app's own count
 * of what it used today, so the page can say how many looks are left before anyone finds out the hard way.
 */
@Component
public class Allowance {

    public static final int PER_DAY = 10_000;
    /**
     * A look: 78 for the 768x1024 picture, 16 for the place picture sent along, at most 5.4 for each of up to four
     * pieces (sent at 512 at most), so at most 116; counted as that so "left" is never optimistic.
     */
    public static final int PER_LOOK = 116;

    private final DayUseRepository days;

    public Allowance(DayUseRepository days) {
        this.days = days;
    }

    /** What one picture costs: 26.05 neurons per 512x512 tile made, 5.37 per tile of each picture sent along. */
    public static int cost(int width, int height, List<int[]> sizesSent) {
        double tiles = width * (double) height / (512.0 * 512.0);
        double sent = sizesSent.stream().mapToDouble(s -> s[0] * (double) s[1] / (512.0 * 512.0)).sum();
        return (int) Math.ceil(tiles * 26.05 + sent * 5.37);
    }

    public static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    @Transactional(readOnly = true)
    public int left() {
        return Math.max(0, PER_DAY - days.findById(today()).map(DayUse::getNeurons).orElse(0));
    }

    public int looksLeft() {
        return left() / PER_LOOK;
    }

    /** When the next day's allowance arrives, in milliseconds since 1970. */
    public static long nextReset() {
        return today().plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
    }

    @Transactional
    public void used(int neurons) {
        DayUse day = days.findById(today()).orElseGet(() -> new DayUse(today()));
        day.setNeurons(Math.min(PER_DAY, day.getNeurons() + neurons));
        days.save(day);
    }

    /** Cloudflare said the day's allowance is gone: something else used it too, so believe Cloudflare. */
    @Transactional
    public void spent() {
        DayUse day = days.findById(today()).orElseGet(() -> new DayUse(today()));
        day.setNeurons(PER_DAY);
        days.save(day);
    }
}
