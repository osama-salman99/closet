package work.osmosis.closet.ai;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Map;

/**
 * The plain name of a garment's main colour, read from its photo ("dark green", "navy blue", "brown").
 * The picture maker follows a garment's words for its colour more than its picture, so every garment's
 * words begin with this; it is only a starting point the owner can reword.
 */
public final class ColourNames {

    private ColourNames() {
    }

    public static String of(BufferedImage photo) {
        BufferedImage small = shrink(photo, 96);
        int w = small.getWidth(), h = small.getHeight();
        // What is behind the garment: the average of the outer ring of the photo.
        long br = 0, bg = 0, bb = 0, bn = 0;
        int ring = Math.max(1, Math.min(w, h) / 20);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (x < ring || y < ring || x >= w - ring || y >= h - ring) {
                    int p = small.getRGB(x, y);
                    br += (p >> 16) & 255; bg += (p >> 8) & 255; bb += p & 255; bn++;
                }
            }
        }
        int[] back = {(int) (br / bn), (int) (bg / bn), (int) (bb / bn)};
        // The garment: what differs from that in the middle of the photo, or simply the middle if nothing does
        // (a close-up of the fabric).
        int[] main = dominant(small, back, 46);
        if (main == null) {
            main = dominant(small, back, -1);
        }
        return name(main[0], main[1], main[2]);
    }

    /** The most common colour (in coarse steps) among the middle pixels further than {@code apart} from {@code back}. */
    private static int[] dominant(BufferedImage img, int[] back, int apart) {
        int w = img.getWidth(), h = img.getHeight();
        Map<Integer, long[]> buckets = new HashMap<>();
        int seen = 0, total = 0;
        for (int y = h * 15 / 100; y < h * 85 / 100; y++) {
            for (int x = w * 20 / 100; x < w * 80 / 100; x++) {
                total++;
                int p = img.getRGB(x, y), r = (p >> 16) & 255, g = (p >> 8) & 255, b = p & 255;
                double far = Math.sqrt(sq(r - back[0]) + sq(g - back[1]) + sq(b - back[2]));
                if (far <= apart) {
                    continue;
                }
                seen++;
                long[] sum = buckets.computeIfAbsent((r >> 5) << 10 | (g >> 5) << 5 | (b >> 5), k -> new long[4]);
                sum[0] += r; sum[1] += g; sum[2] += b; sum[3]++;
            }
        }
        if (seen < Math.max(1, total / 20)) {
            return null;
        }
        long[] best = buckets.values().stream().max((a, b) -> Long.compare(a[3], b[3])).orElseThrow();
        return new int[] {(int) (best[0] / best[3]), (int) (best[1] / best[3]), (int) (best[2] / best[3])};
    }

    private static double sq(double v) {
        return v * v;
    }

    /** The everyday name of one colour. */
    static String name(int r, int g, int b) {
        double rf = r / 255.0, gf = g / 255.0, bf = b / 255.0;
        double max = Math.max(rf, Math.max(gf, bf)), min = Math.min(rf, Math.min(gf, bf));
        double light = (max + min) / 2, spread = max - min;
        double sat = spread == 0 ? 0 : spread / (1 - Math.abs(2 * light - 1));
        double hue = 0;
        if (spread > 0) {
            if (max == rf) {
                hue = 60 * (((gf - bf) / spread) % 6);
            } else if (max == gf) {
                hue = 60 * ((bf - rf) / spread + 2);
            } else {
                hue = 60 * ((rf - gf) / spread + 4);
            }
            if (hue < 0) {
                hue += 360;
            }
        }
        boolean warm = hue >= 15 && hue < 70;
        if (light < 0.10 || (sat < 0.14 && light < 0.18)) {
            return "black";
        }
        if (light > 0.93 && sat < 0.5) {
            return "white";
        }
        if (sat < 0.14) {
            if (warm && light > 0.72 && sat > 0.05) {
                return "cream";
            }
            return light < 0.36 ? "charcoal grey" : light < 0.66 ? "grey" : "light grey";
        }
        if (hue < 15 || hue >= 345) {
            return light < 0.30 ? "burgundy" : light > 0.74 ? "pink" : "red";
        }
        if (hue < 40) {
            if (light < 0.24) {
                return "dark brown";
            }
            if (light < 0.46) {
                return "brown";
            }
            if (sat < 0.45) {
                return light > 0.68 ? "beige" : "tan";
            }
            return light > 0.78 ? "peach" : "orange";
        }
        if (hue < 70) {
            if (sat < 0.42) {
                return light < 0.42 ? "olive" : light > 0.72 ? "cream" : "khaki";
            }
            return light < 0.40 ? "olive" : light < 0.56 ? "mustard yellow" : "yellow";
        }
        if (hue < 165) {
            return light < 0.30 ? "dark green" : sat < 0.28 ? "sage green" : light > 0.72 ? "light green" : "green";
        }
        if (hue < 195) {
            return light < 0.30 ? "dark teal" : "teal";
        }
        if (hue < 255) {
            return light < 0.27 ? "navy blue" : light > 0.72 ? "light blue" : sat < 0.30 ? "slate blue" : "blue";
        }
        if (hue < 290) {
            return light > 0.72 ? "lilac" : light < 0.28 ? "dark purple" : "purple";
        }
        return light < 0.32 ? "plum" : light > 0.6 ? "pink" : "magenta";
    }

    static BufferedImage shrink(BufferedImage src, int longest) {
        double k = Math.min(1, longest / (double) Math.max(src.getWidth(), src.getHeight()));
        int w = Math.max(1, (int) Math.round(src.getWidth() * k)), h = Math.max(1, (int) Math.round(src.getHeight() * k));
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setColor(java.awt.Color.WHITE);
        g.fillRect(0, 0, w, h);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        return out;
    }
}
