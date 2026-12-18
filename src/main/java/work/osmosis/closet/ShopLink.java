package work.osmosis.closet;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads a shop's product page for what adding the piece needs: its name, its price, the shop and its photo.
 * Shops say these for search engines and link previews (a "Product" block, or the og: tags), so no shop needs
 * code of its own. Only public web addresses are fetched: never this server, its network or anything private.
 */
@Component
public class ShopLink {

    /** What the page said; any part may be missing. The photo is the shop's, made a JPEG no larger than Closet keeps. */
    public record Found(String name, String price, String shop, byte[] photo) {
    }

    static final int PAGE_MAX = 3 * 1024 * 1024, PHOTO_MAX = 8 * 1024 * 1024, HOPS = 5;
    private static final Duration WAIT = Duration.ofSeconds(12);
    /** Shops send phones their full page; some refuse anything that does not look like a browser. */
    static final String PHONE = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) AppleWebKit/605.1.15 "
            + "(KHTML, like Gecko) Version/18.7 Mobile/15E148 Safari/604.1";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Map<String, String> SIGNS = Map.of("EUR", "\u20ac", "USD", "$", "GBP", "\u00a3");

    public Found read(String link) {
        Fetched page = fetch(link, "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8", PAGE_MAX);
        if (!page.type().contains("html")) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "That link is not a shop page.");
        }
        Charset charset = charsetOf(page.type());
        Document doc = Jsoup.parse(new String(page.body(), charset), page.uri().toString());
        Found said = said(doc, page.uri());
        byte[] photo = null;
        String photoUrl = photoOf(doc);
        if (photoUrl != null) {
            try {
                // JPEG first: shops' picture servers send the newer kinds only to those that ask, and Java reads JPEG and PNG.
                Fetched p = fetch(page.uri().resolve(photoUrl.strip()).toString(), "image/jpeg,image/png;q=0.9,image/*;q=0.5", PHOTO_MAX);
                if (p.type().startsWith("image/")) {
                    photo = asJpeg(p.body());
                }
            } catch (ResponseStatusException e) {
                // The name and price still help: the photo can be added by hand.
            }
        }
        if (said.name() == null && said.price() == null && photo == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "That page does not say what it sells. Add a photo instead.");
        }
        return new Found(said.name(), said.price(), said.shop(), photo);
    }

    /** A shop's photo as Closet keeps photos, or null when it is not one Java can read (or absurdly large). */
    static byte[] asJpeg(byte[] photo) {
        try {
            java.awt.image.BufferedImage image = Studio.read(photo);
            return image == null ? null : Studio.jpeg(Studio.fit(image, Studio.PHOTO, Studio.PHOTO, false));
        } catch (Exception e) {
            return null;
        }
    }

    /** The name, price and shop a page states: its Product block first, then its link-preview tags, then its title. */
    static Found said(Document doc, URI where) {
        String name = null, price = null;
        for (JsonNode product : products(doc)) {
            if (name == null) {
                name = text(product.get("name"));
            }
            if (price == null) {
                price = offerPrice(product.get("offers"));
            }
        }
        if (name == null) {
            name = meta(doc, "og:title");
        }
        if (name == null && !doc.title().isBlank()) {
            name = doc.title();
        }
        if (price == null) {
            String amount = meta(doc, "product:price:amount");
            if (amount == null) {
                amount = meta(doc, "og:price:amount");
            }
            String currency = meta(doc, "product:price:currency");
            if (currency == null) {
                currency = meta(doc, "og:price:currency");
            }
            price = price(amount, currency);
        }
        String shop = meta(doc, "og:site_name");
        if (shop == null && where.getHost() != null) {
            shop = where.getHost().replaceFirst("^(www\\d?|m|shop)\\.", "");
        }
        return new Found(tidyName(name, shop), price, shop == null ? null : cut(shop.strip(), 80), null);
    }

    /** The product's photo: the link preview's (made large for sharing), else the Product block's (often a thumbnail). */
    static String photoOf(Document doc) {
        String og = meta(doc, "og:image:secure_url");
        if (og == null) {
            og = meta(doc, "og:image");
        }
        if (og != null) {
            return og;
        }
        for (JsonNode product : products(doc)) {
            String image = imageOf(product.get("image"));
            if (image != null) {
                return image;
            }
        }
        return null;
    }

    private static List<JsonNode> products(Document doc) {
        List<JsonNode> found = new ArrayList<>();
        for (Element script : doc.select("script[type=application/ld+json]")) {
            try {
                collect(JSON.readTree(script.data()), found, 0);
            } catch (RuntimeException e) {
                // A broken block on one page is no reason to give up on the others.
            }
        }
        return found;
    }

    private static void collect(JsonNode node, List<JsonNode> found, int depth) {
        if (node == null || depth > 6) {
            return;
        }
        if (node.isArray()) {
            node.forEach(n -> collect(n, found, depth + 1));
            return;
        }
        if (!node.isObject()) {
            return;
        }
        JsonNode type = node.get("@type");
        boolean product = type != null && (type.isArray()
                ? java.util.stream.StreamSupport.stream(type.spliterator(), false).anyMatch(t -> isProduct(t.asString()))
                : isProduct(type.asString()));
        if (product) {
            found.add(node);
        }
        collect(node.get("@graph"), found, depth + 1);
        // A product group lists its variants; the first one carries the price.
        collect(node.get("hasVariant"), found, depth + 1);
    }

    private static boolean isProduct(String type) {
        return "Product".equals(type) || "ProductGroup".equals(type) || "IndividualProduct".equals(type);
    }

    private static String offerPrice(JsonNode offers) {
        if (offers == null) {
            return null;
        }
        if (offers.isArray()) {
            for (JsonNode o : offers) {
                String p = offerPrice(o);
                if (p != null) {
                    return p;
                }
            }
            return null;
        }
        String amount = text(offers.get("price"));
        if (amount == null) {
            amount = text(offers.get("lowPrice"));
        }
        String currency = text(offers.get("priceCurrency"));
        JsonNode spec = offers.get("priceSpecification");
        if (amount == null && spec != null) {
            JsonNode first = spec.isArray() && !spec.isEmpty() ? spec.get(0) : spec;
            amount = text(first.get("price"));
            if (currency == null) {
                currency = text(first.get("priceCurrency"));
            }
        }
        return price(amount, currency);
    }

    /** "12.5" and "EUR" read as "€12.50"; a price that is not a number is left out rather than guessed. */
    static String price(String amount, String currency) {
        if (amount == null) {
            return null;
        }
        String a = amount.strip().replace("\u00a0", "").replace(" ", "");
        if (a.matches("\\d{1,3}(\\.\\d{3})+,\\d{1,2}")) {
            a = a.replace(".", "").replace(',', '.');
        } else if (a.matches("\\d+,\\d{1,2}")) {
            a = a.replace(',', '.');
        } else {
            a = a.replace(",", "");
        }
        BigDecimal value;
        try {
            value = new BigDecimal(a).setScale(2, RoundingMode.HALF_UP);
        } catch (NumberFormatException e) {
            return null;
        }
        if (value.signum() <= 0) {
            return null;
        }
        String code = currency == null ? "" : currency.strip().toUpperCase(Locale.ROOT);
        String sign = SIGNS.get(code);
        String number = value.toPlainString();
        String p = sign != null ? sign + number : code.matches("[A-Z]{3}") ? code + " " + number : number;
        return cut(p, 30);
    }

    /** Shops add their own name and the colour to the title ("Relaxed sweater - Dark grey - Men | H&M GB"). */
    static String tidyName(String name, String shop) {
        if (name == null) {
            return null;
        }
        String n = Jsoup.parse(name).text().replaceAll("\\s+", " ").strip();
        String first = n.split("\\s+\\|\\s+")[0].split("\\s+[-\u2013\u2014]\\s+")[0].strip();
        if (first.length() >= 3) {
            n = first;
        }
        if (shop != null && n.toLowerCase(Locale.ROOT).endsWith(" " + shop.strip().toLowerCase(Locale.ROOT))) {
            n = n.substring(0, n.length() - shop.strip().length()).strip();
        }
        if (n.length() > 60) {
            int space = n.lastIndexOf(' ', 60);
            n = n.substring(0, space > 30 ? space : 60).strip();
        }
        return n.isEmpty() ? null : n;
    }

    private static String imageOf(JsonNode image) {
        if (image == null) {
            return null;
        }
        if (image.isArray()) {
            return image.isEmpty() ? null : imageOf(image.get(0));
        }
        if (image.isObject()) {
            String url = text(image.get("url"));
            return url != null ? url : text(image.get("contentUrl"));
        }
        return text(image);
    }

    private static String text(JsonNode n) {
        if (n == null || n.isNull()) {
            return null;
        }
        String s = n.isNumber() ? n.numberValue().toString() : n.isString() ? n.asString() : null;
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static String meta(Document doc, String key) {
        Element e = doc.selectFirst("meta[property=" + key + "], meta[name=" + key + "]");
        if (e == null) {
            return null;
        }
        String v = e.attr("content").strip();
        return v.isEmpty() ? null : v;
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max).strip();
    }

    private static Charset charsetOf(String type) {
        int i = type.toLowerCase(Locale.ROOT).indexOf("charset=");
        if (i >= 0) {
            try {
                return Charset.forName(type.substring(i + 8).replace("\"", "").split("[;\\s]")[0]);
            } catch (RuntimeException e) {
                // An unknown name: most of the web is UTF-8.
            }
        }
        return StandardCharsets.UTF_8;
    }

    record Fetched(URI uri, String type, byte[] body) {
    }

    /**
     * One public web address, following up to five redirects, each of them checked again. curl does the asking:
     * shops' bot guards turn Java's own requests away (403) but let curl's through, and curl is told to connect to
     * the very address that was checked, so a name that changes its answer between the check and the visit cannot
     * lead it inside.
     */
    Fetched fetch(String link, String accept, int max) {
        Target to = check(link);
        for (int hop = 0; hop <= HOPS; hop++) {
            URI uri = to.uri();
            int port = uri.getPort() != -1 ? uri.getPort() : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
            String ip = to.address().getHostAddress();
            if (to.address() instanceof Inet6Address) {
                ip = "[" + ip.replaceFirst("%.*$", "") + "]";
            }
            List<String> cmd = List.of(CURL, "-sS", "--proto", "=http,https", "--compressed",
                    "--max-time", String.valueOf(WAIT.toSeconds()), "--connect-timeout", "8", "--max-filesize", String.valueOf(max),
                    "--resolve", uri.getHost() + ":" + port + ":" + ip,
                    "-A", PHONE, "-H", "Accept: " + accept, "-H", "Accept-Language: en-GB,en;q=0.9",
                    "-w", "%{stderr}\n@@%{http_code}\n%{content_type}\n%{redirect_url}\n", "-o", "-", "--", uri.toASCIIString());
            Process p;
            try {
                p = new ProcessBuilder(cmd).start();
                p.getOutputStream().close();
            } catch (IOException e) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "That shop did not answer.");
            }
            byte[] body;
            String said;
            try (InputStream out = p.getInputStream(); InputStream err = p.getErrorStream()) {
                CompletableFuture<String> tail = CompletableFuture.supplyAsync(() -> {
                    try {
                        return new String(err.readNBytes(16_384), StandardCharsets.UTF_8);
                    } catch (IOException e) {
                        return "";
                    }
                });
                body = out.readNBytes(max + 1);
                if (body.length > max) {
                    p.destroyForcibly();
                    throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "That page is too large to read.");
                }
                if (!p.waitFor(WAIT.toSeconds() + 3, TimeUnit.SECONDS)) {
                    p.destroyForcibly();
                    throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "That shop did not answer.");
                }
                said = tail.get(3, TimeUnit.SECONDS);
            } catch (IOException | ExecutionException | TimeoutException e) {
                p.destroyForcibly();
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "That shop did not answer.");
            } catch (InterruptedException e) {
                p.destroyForcibly();
                Thread.currentThread().interrupt();
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "That shop did not answer.");
            }
            int at = said.lastIndexOf("@@");
            String[] lines = at < 0 ? new String[0] : said.substring(at + 2).split("\n", -1);
            int code = lines.length > 0 && lines[0].strip().matches("\\d{3}") ? Integer.parseInt(lines[0].strip()) : 0;
            String type = lines.length > 1 ? lines[1].strip().toLowerCase(Locale.ROOT) : "";
            String next = lines.length > 2 ? lines[2].strip() : "";
            if (code >= 300 && code < 400) {
                if (next.isEmpty()) {
                    break;
                }
                to = check(next);
                continue;
            }
            if (code == 200) {
                return new Fetched(uri, type, body);
            }
            throw new ResponseStatusException(code == 0 ? HttpStatus.BAD_GATEWAY : HttpStatus.UNPROCESSABLE_CONTENT,
                    code == 0 ? "That shop did not answer."
                            : code == 403 || code == 429 ? "That shop does not let apps read its pages. Add a photo instead."
                            : "That page could not be opened.");
        }
        throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "That link goes round in circles.");
    }

    record Target(URI uri, InetAddress address) {
    }

    static final String CURL = "/usr/bin/curl";

    private static final java.util.regex.Pattern NUMERIC_HOST =
            java.util.regex.Pattern.compile("(?i)(0x[0-9a-f]*|[0-9]+)(\\.(0x[0-9a-f]*|[0-9]+))*\\.?");
    private static final java.util.regex.Pattern PLAIN_IPV4 =
            java.util.regex.Pattern.compile("((25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])\\.){3}(25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])");

    /** Only http(s) to a public address on the usual ports: never this server, the home network or anything private. */
    static Target check(String link) {
        URI uri;
        try {
            uri = new URI(link.strip());
        } catch (Exception e) {
            throw bad();
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!(scheme.equals("https") || scheme.equals("http")) || uri.getHost() == null || uri.getRawUserInfo() != null) {
            throw bad();
        }
        if (uri.getPort() != -1 && uri.getPort() != 80 && uri.getPort() != 443) {
            throw bad();
        }
        // A number-only host must be written the one plain way: Java reads 0177.0.0.1 as 177.0.0.1, but curl reads
        // it as octal, 127.0.0.1, so the address checked here would not be the one visited.
        String host = uri.getHost();
        if (NUMERIC_HOST.matcher(host).matches() && !PLAIN_IPV4.matcher(host).matches()) {
            throw bad();
        }
        InetAddress[] all;
        try {
            all = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "That shop's address does not exist.");
        }
        for (InetAddress a : all) {
            if (!isPublic(a)) {
                throw bad();
            }
        }
        return new Target(uri, all[0]);
    }

    static boolean isPublic(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress() || a.isMulticastAddress()) {
            return false;
        }
        byte[] b = a.getAddress();
        if (a instanceof Inet4Address) {
            int x = b[0] & 0xff, y = b[1] & 0xff;
            // Shared address space (carrier NAT, also Tailscale-style networks), "this network", and the reserved rest.
            return !(x == 0 || (x == 100 && y >= 64 && y <= 127) || (x == 192 && y == 0 && (b[2] & 0xff) == 0) || x >= 240
                    || (x == 198 && (y == 18 || y == 19)));
        }
        if (a instanceof Inet6Address) {
            // Unique local addresses (fc00::/7), and IPv4 addresses written the IPv6 way are judged as IPv4.
            if ((b[0] & 0xfe) == 0xfc) {
                return false;
            }
            boolean mapped = true;
            for (int i = 0; i < 10; i++) {
                mapped &= b[i] == 0;
            }
            // Both the ::ffff:a.b.c.d form and the older ::a.b.c.d form are an IPv4 address underneath.
            boolean compatible = mapped && b[10] == 0 && b[11] == 0;
            if (compatible || (mapped && (b[10] & 0xff) == 0xff && (b[11] & 0xff) == 0xff)) {
                return isPublicIpv4(b[12], b[13], b[14], b[15]);
            }
            // Other ways an IPv6 address carries an IPv4 one, each judged by the address inside: the translation
            // prefix 64:ff9b::/96 (its sibling 64:ff9b:1::/48 is for private networks only) and 6to4 (2002::/16).
            if (b[0] == 0 && b[1] == 0x64 && (b[2] & 0xff) == 0xff && (b[3] & 0xff) == 0x9b) {
                boolean wellKnown = true;
                for (int i = 4; i < 12; i++) {
                    wellKnown &= b[i] == 0;
                }
                return wellKnown && isPublicIpv4(b[12], b[13], b[14], b[15]);
            }
            if (b[0] == 0x20 && b[1] == 0x02) {
                return isPublicIpv4(b[2], b[3], b[4], b[5]);
            }
            // Teredo (2001:0::/32) hides an address behind a tunnel nobody runs any more, and 2001:db8::/32
            // exists only for examples in documentation: no shop lives at either.
            if (b[0] == 0x20 && b[1] == 0x01 && ((b[2] == 0 && b[3] == 0) || (b[2] == 0x0d && (b[3] & 0xff) == 0xb8))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isPublicIpv4(byte a, byte b, byte c, byte d) {
        try {
            return isPublic(InetAddress.getByAddress(new byte[] {a, b, c, d}));
        } catch (UnknownHostException e) {
            return false;
        }
    }

    private static ResponseStatusException bad() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "That link does not look like a shop's web address.");
    }
}
