package work.osmosis.closet.ai;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import work.osmosis.closet.domain.DayUse;
import work.osmosis.closet.domain.DayUseRepository;
import work.osmosis.closet.domain.Setting;
import work.osmosis.closet.domain.SettingRepository;

/**
 * Cloudflare gives the account 10,000 "neurons" of free model use a day, counted from midnight UTC, and
 * refuses further pictures once they are gone (nothing is ever charged). This keeps the app's own count
 * of what it used today, so the page can say how many looks are left before anyone finds out the hard way.
 *
 * <p>The new day's allowance does not always arrive at midnight: on 2026-12-01 Cloudflare still said "used up"
 * well after it. So a refusal on a day that has had no picture yet means "not refilled yet", and the app waits a
 * little and lets the owner try again (a refusal costs nothing); only a refusal after pictures were made that day
 * means the day's allowance is gone.
 */
@Component
public class Allowance {

    public static final int PER_DAY = 10_000;
    /**
     * A look: 78 for the 768x1024 picture, 16 for the place picture sent along, at most 5.4 for each of up to four
     * pieces (sent at 512 at most), so at most 116; counted as that so "left" is never optimistic.
     */
    public static final int PER_LOOK = 116;

    /** After a "not refilled yet": how long before the next try, doubling with each further refusal that day. */
    static final Duration FIRST_WAIT = Duration.ofMinutes(15), LONGEST_WAIT = Duration.ofHours(2);
    /** Where the wait is remembered: "until,length,day", so a restart or a new release does not forget it. */
    private static final String WAIT = "free-wait";

    private final DayUseRepository days;
    private final SettingRepository settings;
    private Clock clock = Clock.systemUTC();

    public Allowance(DayUseRepository days, SettingRepository settings) {
        this.days = days;
        this.settings = settings;
    }

    /** For tests: what time it is. */
    public void clock(Clock clock) {
        this.clock = clock;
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
        return late() ? 0 : Math.max(0, PER_DAY - usedToday());
    }

    private int usedToday() {
        return days.findById(today()).map(DayUse::getNeurons).orElse(0);
    }

    /** Cloudflare has not given the new day's allowance yet, and the wait before the next try is still running. */
    @Transactional(readOnly = true)
    public boolean late() {
        return clock.millis() < waitUntil();
    }

    private long[] pause() {
        return settings.findById(WAIT).map(Setting::getValue).map(v -> v.split(","))
                .filter(v -> v.length == 3 && v[2].equals(today().toString()))
                .map(v -> new long[] {Long.parseLong(v[0]), Long.parseLong(v[1])}).orElse(new long[] {0, 0});
    }

    private long waitUntil() {
        return pause()[0];
    }

    public int looksLeft() {
        return left() / PER_LOOK;
    }

    /** When the next day's allowance arrives, in milliseconds since 1970. */
    public static long nextReset() {
        return today().plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
    }

    /** When more looks can be made: the end of the wait while Cloudflare is late, else the next day's start. */
    @Transactional(readOnly = true)
    public long backAt() {
        return late() ? waitUntil() : nextReset();
    }

    @Transactional
    public void used(int neurons) {
        DayUse day = days.findById(today()).orElseGet(() -> new DayUse(today()));
        day.setNeurons(Math.min(PER_DAY, day.getNeurons() + neurons));
        days.save(day);
        settings.findById(WAIT).ifPresent(settings::delete);
    }

    /**
     * Cloudflare said the allowance is used up. After pictures made today that is today's allowance gone (something
     * else used it too), so believe Cloudflare. Before any picture today it is yesterday's, not refilled yet: wait
     * a while, longer after each further refusal, and leave today's count alone.
     */
    @Transactional
    public void spent() {
        if (usedToday() > 0) {
            DayUse day = days.findById(today()).orElseThrow();
            day.setNeurons(PER_DAY);
            days.save(day);
            return;
        }
        long before = pause()[1];
        long length = before == 0 ? FIRST_WAIT.toMillis() : Math.min(LONGEST_WAIT.toMillis(), before * 2);
        settings.save(new Setting(WAIT, (clock.millis() + length) + "," + length + "," + today()));
    }
}
