package work.osmosis.closet;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.imageio.ImageIO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import work.osmosis.closet.ai.Prompts;
import work.osmosis.closet.ai.SpinMaker;
import work.osmosis.closet.domain.Garment;
import work.osmosis.closet.domain.GarmentRepository;
import work.osmosis.closet.domain.Look;
import work.osmosis.closet.domain.LookRepository;
import work.osmosis.closet.domain.Setting;
import work.osmosis.closet.domain.SettingRepository;

/**
 * The spin: a short clip of a finished look turning round once, so it can be seen from every side. Unlike the
 * pictures this costs money (the owner's own Google key, about 35 cents a clip), so the page asks first, a look
 * gets one clip and keeps it, and no more than a handful are made in a day whatever is tapped.
 * A clip takes about half a minute: it is made in the background and the page asks until it is there.
 */
@Component
public class Spins {

    private static final Logger log = LoggerFactory.getLogger(Spins.class);
    /** Whatever happens, no more than this many paid clips in one day (counted from midnight UTC). */
    public static final int PER_DAY = 6;

    private final SpinMaker maker;
    private final Pictures pictures;
    private final LookRepository looks;
    private final GarmentRepository garments;
    private final SettingRepository settings;
    private final String price;
    private final Set<Long> turning = ConcurrentHashMap.newKeySet();
    private final Map<Long, String> failed = new ConcurrentHashMap<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "spin");
        t.setDaemon(true);
        return t;
    });

    public Spins(SpinMaker maker, Pictures pictures, LookRepository looks, GarmentRepository garments, SettingRepository settings,
            @Value("${closet.spin.price:$0.35}") String price) {
        this.maker = maker;
        this.pictures = pictures;
        this.looks = looks;
        this.garments = garments;
        this.settings = settings;
        this.price = price;
    }

    public boolean ready() {
        return maker.ready();
    }

    /** What one clip costs, as the page says it. */
    public String price() {
        return price;
    }

    /** Clips made this calendar month (UTC), counted from each day's count. */
    public int madeThisMonth() {
        String month = "spins-" + java.time.YearMonth.now(ZoneOffset.UTC) + "-";
        return settings.findByNameStartingWith(month).stream().map(Setting::getValue).mapToInt(v -> {
            try {
                return Integer.parseInt(v.strip());
            } catch (NumberFormatException e) {
                return 0;
            }
        }).sum();
    }

    /** What this many clips cost, written like the price ("$0.35" times 2 is "$0.70"); null when the price is not a number. */
    public String cost(int clips) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(\\D*?)(\\d+(?:\\.\\d+)?)(.*)$").matcher(price.strip());
        if (!m.matches()) {
            return null;
        }
        java.math.BigDecimal each = new java.math.BigDecimal(m.group(2));
        return m.group(1) + each.multiply(java.math.BigDecimal.valueOf(clips)).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString() + m.group(3);
    }

    public int leftToday() {
        return Math.max(0, PER_DAY - madeToday() - turning.size());
    }

    public boolean turning(long lookId) {
        return turning.contains(lookId);
    }

    /** Why this look's last clip was not made, until another is asked for. */
    public String problem(long lookId) {
        return failed.get(lookId);
    }

    /** Starts the clip of this look, unless it has one or one is on its way. */
    public void start(long lookId) {
        Look look = looks.findById(lookId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "That look is gone."));
        if (look.getSpin() != null || turning.contains(lookId)) {
            return;
        }
        if (!maker.ready()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Spins are not set up yet.");
        }
        if (leftToday() < 1) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "That is today's " + PER_DAY + " spins. More tomorrow.");
        }
        byte[] start = upright(pictures.read(look.getFile()));
        List<Garment> worn = new ArrayList<>();
        for (Long id : new Long[] {look.getTop(), look.getBottom(), look.getShoes(), look.getCoat()}) {
            if (id != null) {
                garments.findById(id).ifPresent(worn::add);
            }
        }
        String prompt = Prompts.spin(worn);
        if (!turning.add(lookId)) {
            return;
        }
        failed.remove(lookId);
        worker.submit(() -> make(lookId, start, prompt));
    }

    private void make(long lookId, byte[] start, String prompt) {
        try {
            long began = System.nanoTime();
            byte[] clip = maker.make(start, prompt);
            count();
            Look look = looks.findById(lookId).orElse(null);
            if (look == null) {
                // Forgotten while its clip was being made.
                return;
            }
            look.setSpin(pictures.save(clip, "mp4"));
            looks.save(look);
            log.info("Made the spin of look {} in {} s ({} bytes)", lookId, (System.nanoTime() - began) / 1_000_000_000, clip.length);
        } catch (SpinMaker.Refused e) {
            log.warn("The spin of look {} was refused: {}", lookId, e.getMessage());
            failed.put(lookId, "Google refused the spin: " + e.getMessage() + ".");
        } catch (RuntimeException e) {
            log.warn("The spin of look {} was not made: {}", lookId, e.toString());
            failed.put(lookId, "The spin could not be made. Try again in a moment.");
        } finally {
            turning.remove(lookId);
        }
    }

    /** The middle of the picture at 9:16, the only upright shape the video model makes: the sides go, head and feet stay. */
    static byte[] upright(byte[] jpeg) {
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(jpeg));
            int width = Math.min(image.getWidth(), Math.round(image.getHeight() * 9 / 16f));
            return Studio.jpeg(image.getSubimage((image.getWidth() - width) / 2, 0, width, image.getHeight()));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static String today() {
        return "spins-" + LocalDate.now(ZoneOffset.UTC);
    }

    private int madeToday() {
        return settings.findById(today()).map(Setting::getValue).map(Integer::parseInt).orElse(0);
    }

    private synchronized void count() {
        settings.save(new Setting(today(), String.valueOf(madeToday() + 1)));
    }

    /** For the page: when the day's count starts again. */
    public static long nextReset() {
        return LocalDate.now(ZoneOffset.UTC).plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli();
    }
}
