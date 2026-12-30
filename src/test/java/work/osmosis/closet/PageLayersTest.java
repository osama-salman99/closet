package work.osmosis.closet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Nothing flashes as it moves. For as long as a transform or a fade runs, the browser gives the part a drawing of its own, and
 * whatever lies over it another; on a tablet a drawing made anew is missing for a frame or more. So parts move by the numbers
 * registered at the top of the style sheet, which only paint.
 */
class PageLayersTest {

    private static final String MOVING = "(?:transform|opacity|filter|scale|translate|rotate)";

    /** Endless ones, which would have the page paint for hours: the light behind it, the shine over the faint shapes, a picture or a shop on its way. */
    private static final Set<String> ENDLESS = Set.of("drift", "ghost", "closet-sweep", "closet-ring");

    /** Large ones, which have a drawing of their own from the moment they are there. */
    private static final List<String> OWN = List.of(".scrim", ".sheet");

    private final String css = read("app.css").replaceAll("(?s)/\\*.*?\\*/", "");
    private final String page = read("index.html");

    @Test
    void nothingEasesByTransformOrOpacity() {
        Set<String> wrong = new TreeSet<>();
        for (Matcher m = Pattern.compile("([^{};]+)\\{([^{}]*)\\}").matcher(css); m.find();) {
            if (Pattern.compile("(?:^|[\\s;])transition\\s*:(?:[^;]*[\\s,])?(?:all|" + MOVING + ")\\s").matcher(m.group(2)).find()) {
                for (String selector : m.group(1).trim().split(",\\s*(?![^(]*\\))")) {
                    if (OWN.stream().noneMatch(own -> selector.matches("(?s).*" + Pattern.quote(own) + "(?![-\\w])[^\\s]*"))) {
                        wrong.add(selector.trim());
                    }
                }
            }
        }
        assertEquals(Set.of(), wrong, "move these by --show, --size, --turn, --slide-x or --slide-y");
    }

    @Test
    void anAnimationMovesByANumberUnlessItIsEndless() {
        Set<String> wrong = new TreeSet<>();
        for (Matcher m = Pattern.compile("@keyframes\\s+([-\\w]+)\\s*\\{((?:[^{}]*\\{[^{}]*\\})*)").matcher(css); m.find();) {
            if (!ENDLESS.contains(m.group(1)) && m.group(2).matches("(?s).*[\\s{;]" + MOVING + "\\s*:.*")) {
                wrong.add(m.group(1));
            }
        }
        assertEquals(Set.of(), wrong);
    }

    @Test
    void theScriptMovesThingsOnlyThroughPlay() {
        assertEquals(1, count("\\.animate\\("), "use play(), which moves by the numbers");
        assertEquals(0, count("style\\.(?:transform|scale|rotate) = "), "use play()");
        assertEquals(0, count("(?:play|animate)\\([^;]*\\{[^}]*\\b(?:transform|opacity|scale|translate|rotate):"), "play() has its own words for these");
        assertEquals(0, count("style\\.transition = '[^']*(?<![-\\w])" + MOVING + " "), "ease --slide-x or --show");
    }

    @Test
    void theLargeOnesKeepTheirDrawingForGood() {
        for (String own : OWN) {
            assertTrue(Pattern.compile("(?:^|[\\s,}])" + Pattern.quote(own) + "(?![-\\w])[^{}]*\\{[^{}]*will-change:").matcher(css).find(), own);
        }
    }

    @Test
    void theNumbersAreRegisteredElseTheyWouldJump() {
        for (String number : List.of("--size", "--show", "--bright", "--slide-x", "--slide-y", "--cut-x")) {
            assertTrue(Pattern.compile("@property " + number + " \\{ syntax: '[^']+'; inherits: false; initial-value: [^;]+; \\}").matcher(css).find(), number);
        }
    }

    private int count(String pattern) {
        return (int) Pattern.compile(pattern).matcher(page).results().count();
    }

    private static String read(String name) {
        try (var in = PageLayersTest.class.getResourceAsStream("/static/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
