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
 * Cloudflare gives the account 10,000 "neurons" of free model use a day and refuses further pictures once they
 * are gone (nothing is ever charged). This keeps the app's own count of what it used today, so the page can say
 * how many looks are left before anyone finds out the hard way.
 *
 * <p>Cloudflare says the new day starts at midnight UTC, but the allowance does not come back on the dot: on
 * 2026-12-01 it was still refusing at 01:02 UTC and made pictures again at 01:04. So the app does not promise a
 * time it cannot know. From the first refusal on, no look is tried; {@link Refill} asks Cloudflare again by itself
 * every few minutes (a refusal costs nothing) until a picture is made, and the time of day the allowance came back
 * is remembered and is what the page promises the next time.
 */
@Component
public class Allowance {

    public static final int PER_DAY = 10_000;
    /**
     * A look: 78 for the 768x1024 picture, 16 for the place picture sent along, at most 5.4 for each of up to four
     * pieces (sent at 512 at most), so at most 116; counted as that so "left" is never optimistic.
     */
    public static final int PER_LOOK = 116;

    /** How often Cloudflare is asked again while it refuses: often when more is due or overdue, else now and then. */
    static final Duration CHECK_SOON = Duration.ofMinutes(5), CHECK_LATER = Duration.ofMinutes(30);
    /** A refill within this long after midnight UTC is the day's refill, and teaches the app when it comes. */
    static final Duration REFILL_WINDOW = Duration.ofHours(3);
    /** Past this long after the usual time the app stops saying "late" and points to the next day instead. */
    static final Duration LATE_WINDOW = Duration.ofHours(6);
    private static final long DAY = Duration.ofDays(1).toMillis();
    /** Set while Cloudflare refuses: when to ask it again, in milliseconds since 1970. Survives a restart. */
    private static final String WAIT = "free-wait";
    /** How long after midnight UTC the allowance last came back, in milliseconds. */
    private static final String REFILL = "free-refill";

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

    /** The next midnight UTC, in milliseconds since 1970. */
    public static long nextReset() {
        return today().plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
    }

    private LocalDate day() {
        return LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private long midnight() {
        return day().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
    }

    private int usedToday() {
        return days.findById(day()).map(DayUse::getNeurons).orElse(0);
    }

    private long number(String name) {
        return settings.findById(name).map(Setting::getValue).map(v -> v.split(",")[0])
                .filter(v -> v.matches("\\d{1,18}")).map(Long::parseLong).orElse(0L);
    }

    /** Cloudflare's last answer was "used up", and it has not made a picture since. */
    @Transactional(readOnly = true)
    public boolean refused() {
        return settings.existsById(WAIT);
    }

    @Transactional(readOnly = true)
    public int left() {
        return refused() ? 0 : Math.max(0, PER_DAY - usedToday());
    }

    public int looksLeft() {
        return left() / PER_LOOK;
    }

    /** When Cloudflare is asked again, in milliseconds since 1970; 0 while it is not refusing. */
    @Transactional(readOnly = true)
    public long nextCheck() {
        return number(WAIT);
    }

    /** It is time to ask Cloudflare whether the allowance is back. */
    @Transactional(readOnly = true)
    public boolean due() {
        return refused() && clock.millis() >= nextCheck();
    }

    /**
     * When more looks are expected, in milliseconds since 1970: the time of day the allowance last came back.
     * 0 when that time has passed and Cloudflare still refuses, so nobody can say (see {@link #late()}).
     */
    @Transactional(readOnly = true)
    public long backAt() {
        long now = clock.millis(), usual = midnight() + number(REFILL);
        if (now < usual) {
            return usual;
        }
        if (!refused() || usedToday() >= PER_DAY / 2 || now - usual > LATE_WINDOW.toMillis()) {
            return usual + DAY;
        }
        return 0;
    }

    /** Cloudflare refuses although the new day's allowance should be there by now. */
    @Transactional(readOnly = true)
    public boolean late() {
        return refused() && backAt() == 0;
    }

    /**
     * A picture was made. If Cloudflare was refusing until now, its allowance has just come back: the count starts
     * again from this picture, and when that happens early in the day the time is remembered as the usual one.
     */
    @Transactional
    public void used(int neurons) {
        boolean back = refused();
        DayUse day = days.findById(day()).orElseGet(() -> new DayUse(day()));
        day.setNeurons(Math.min(PER_DAY, (back ? 0 : day.getNeurons()) + neurons));
        days.save(day);
        if (back) {
            settings.deleteById(WAIT);
            long sinceMidnight = clock.millis() - midnight();
            if (sinceMidnight < REFILL_WINDOW.toMillis()) {
                settings.save(new Setting(REFILL, String.valueOf(sinceMidnight)));
            }
        }
    }

    /**
     * Cloudflare said the allowance is used up. With most of today's count used that is simply today's gone. With
     * little or nothing used it is the day before's, not refilled yet. Either way no look is tried until
     * {@link Refill} has seen a picture made again.
     */
    @Transactional
    public void spent() {
        if (usedToday() >= PER_DAY / 2) {
            DayUse day = days.findById(day()).orElseThrow();
            day.setNeurons(PER_DAY);
            days.save(day);
        }
        settings.save(new Setting(WAIT, "0"));
        long now = clock.millis(), back = backAt();
        boolean soon = back == 0 || back - now < CHECK_LATER.toMillis();
        settings.save(new Setting(WAIT, String.valueOf(now + (soon ? CHECK_SOON : CHECK_LATER).toMillis())));
    }

    /** The question whether the allowance is back got no answer (the picture service was down): ask again soon. */
    @Transactional
    public void checkLater() {
        if (refused()) {
            settings.save(new Setting(WAIT, String.valueOf(clock.millis() + CHECK_SOON.toMillis())));
        }
    }
}
