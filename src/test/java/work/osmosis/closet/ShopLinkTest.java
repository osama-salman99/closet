package work.osmosis.closet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.URI;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

/** A shop's page read for its name, price, shop and photo; and only public addresses are ever fetched. */
class ShopLinkTest {

    private static final URI PAGE = URI.create("https://www.shop.example/en/productpage.1234.html");

    @Test
    void theProductBlockSaysNamePriceAndPhoto() {
        var doc = Jsoup.parse("""
                <html><head><title>Ignored | Shop</title>
                <meta property="og:site_name" content="Shop &amp; Co">
                <script type="application/ld+json">{"@context":"https://schema.org","@graph":[{"@type":"BreadcrumbList"},
                  {"@type":"Product","name":"Relaxed Fit Sweatshirt - Dark grey","image":["/img/a.jpg","/img/b.jpg"],
                   "offers":[{"@type":"Offer","price":"24.99","priceCurrency":"EUR"}]}]}</script>
                </head></html>""", PAGE.toString());
        ShopLink.Found f = ShopLink.said(doc, PAGE);
        assertThat(f.name()).isEqualTo("Relaxed Fit Sweatshirt");
        assertThat(f.price()).isEqualTo("€24.99");
        assertThat(f.shop()).isEqualTo("Shop & Co");
        assertThat(ShopLink.photoOf(doc)).isEqualTo("/img/a.jpg");
    }

    @Test
    void withoutAProductBlockTheLinkPreviewTagsAreRead() {
        var doc = Jsoup.parse("""
                <html><head><title>x</title>
                <meta property="og:title" content="Wool overcoat | Example Store">
                <meta property="og:image" content="https://img.example/coat.jpg">
                <meta property="product:price:amount" content="1.299,00">
                <meta property="product:price:currency" content="GBP">
                </head></html>""");
        ShopLink.Found f = ShopLink.said(doc, URI.create("https://www.store.example/coat.html"));
        assertThat(f.name()).isEqualTo("Wool overcoat");
        assertThat(f.price()).isEqualTo("£1299.00");
        assertThat(f.shop()).isEqualTo("store.example");
        assertThat(ShopLink.photoOf(doc)).isEqualTo("https://img.example/coat.jpg");
    }

    @Test
    void aPageWithLittleOnItStillGivesItsTitle() {
        var doc = Jsoup.parse("<html><head><title>Linen shirt</title></head></html>");
        ShopLink.Found f = ShopLink.said(doc, URI.create("https://shop.example.com/p/1"));
        assertThat(f.name()).isEqualTo("Linen shirt");
        assertThat(f.price()).isNull();
        assertThat(ShopLink.photoOf(doc)).isNull();
    }

    @Test
    void pricesReadTheWayShopsWriteThem() {
        assertThat(ShopLink.price("12.5", "EUR")).isEqualTo("€12.50");
        assertThat(ShopLink.price("49,95", "eur")).isEqualTo("€49.95");
        assertThat(ShopLink.price("1,299.00", "USD")).isEqualTo("$1299.00");
        assertThat(ShopLink.price("120", "SEK")).isEqualTo("SEK 120.00");
        assertThat(ShopLink.price("free", "EUR")).isNull();
        assertThat(ShopLink.price("0", "EUR")).isNull();
        assertThat(ShopLink.price(null, "EUR")).isNull();
    }

    @Test
    void longShopTitlesAreCutToAName() {
        assertThat(ShopLink.tidyName("Slim Fit Oxford shirt - White - Men | H&amp;M GB", "H&M")).isEqualTo("Slim Fit Oxford shirt");
        assertThat(ShopLink.tidyName("A-line skirt", null)).isEqualTo("A-line skirt");
        assertThat(ShopLink.tidyName("x".repeat(90), null)).hasSize(60);
    }

    @Test
    void onlyPublicAddressesAreFetched() throws Exception {
        for (String link : new String[] {"http://localhost/", "http://127.0.0.1:8320/api/closet", "http://10.0.0.5/",
                "http://192.168.1.10/", "http://169.254.169.254/latest/meta-data/", "http://[::1]/", "http://100.64.0.1/",
                "file:///etc/passwd", "ftp://example.com/", "https://user:pw@example.com/", "https://example.com:8320/",
                "http://0.0.0.0/"}) {
            assertThatThrownBy(() -> ShopLink.check(link)).as(link).isInstanceOf(ResponseStatusException.class);
        }
        assertThat(ShopLink.isPublic(InetAddress.getByName("::ffff:10.0.0.1"))).isFalse();
        assertThat(ShopLink.isPublic(InetAddress.getByName("fd12::1"))).isFalse();
        assertThat(ShopLink.isPublic(InetAddress.getByName("8.8.8.8"))).isTrue();
    }

    @Test
    void anIpv4AddressWrappedInAnIpv6OneIsJudgedByWhatItWraps() throws Exception {
        // This server, the home tunnel, a home network and the cloud's metadata, each written inside an IPv6 address
        // (translation 64:ff9b::, 6to4 2002::), then the dead Teredo tunnel and the documentation range.
        for (String a : new String[] {"64:ff9b::7f00:1", "64:ff9b::a4d:1", "64:ff9b::a9fe:a9fe", "64:ff9b:1::808:808",
                "2002:7f00:1::1", "2002:c0a8:1::1", "2002:a9fe:a9fe::", "2001:0:4136:e378:8000:63bf:3fff:fdd2",
                "2001:db8::1"}) {
            assertThat(ShopLink.isPublic(InetAddress.getByName(a))).as(a).isFalse();
        }
        assertThatThrownBy(() -> ShopLink.check("http://[64:ff9b::7f00:1]/")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> ShopLink.check("http://[2002:7f00:1::1]/")).isInstanceOf(ResponseStatusException.class);
        // The same wrappers around a public address stay usable, and so does ordinary IPv6.
        assertThat(ShopLink.isPublic(InetAddress.getByName("64:ff9b::808:808"))).isTrue();
        assertThat(ShopLink.isPublic(InetAddress.getByName("2002:808:808::1"))).isTrue();
        assertThat(ShopLink.isPublic(InetAddress.getByName("2a00:1450::2004"))).isTrue();
    }

    @Test
    void numbersWrittenWithLeadingZerosAreNotTakenForPublicAddresses() {
        // Java reads 0177.0.0.1 as 177.0.0.1, curl as the octal 127.0.0.1: this server itself.
        for (String link : new String[] {"http://0177.0.0.1/", "http://012.77.0.1/", "http://0x7f.0.0.1/",
                "http://127.000.000.001/", "http://[::7f00:1]/", "http://[::a4d:1]/"}) {
            assertThatThrownBy(() -> ShopLink.check(link)).as(link).isInstanceOf(ResponseStatusException.class);
        }
        assertThat(ShopLink.check("http://8.8.8.8/").address().getHostAddress()).isEqualTo("8.8.8.8");
    }

    @Test
    void aShopPhotoBecomesAJpegNoLargerThanClosetKeeps() {
        byte[] small = TestTwin.jpeg(java.awt.Color.RED);
        assertThat(ShopLink.asJpeg(small)).isNotNull();
        assertThat(ShopLink.asJpeg(new byte[] {1, 2, 3})).isNull();
    }
}
