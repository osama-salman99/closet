package work.osmosis.closet.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * One piece of clothing in the wardrobe: something owned, on its way, or only wished for.
 * {@code words} is how the picture maker is told what it is; {@code card} is the tidy product picture
 * shown in the app and {@code ref} the picture the maker copies the garment from (none: words only).
 */
@Entity
public class Garment {

    /** Where on the body it goes; one garment per slot makes a look. */
    public static final java.util.List<String> SLOTS = java.util.List.of("top", "bottom", "shoes", "coat");
    public static final java.util.List<String> STATES = java.util.List.of("owned", "ordered", "wish");

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 20)
    private String slot;

    @Column(nullable = false, length = 80)
    private String name;

    @Column(length = 80)
    private String shop;

    @Column(length = 30)
    private String price;

    @Column(length = 1000)
    private String url;

    @Column(nullable = false, length = 20)
    private String state;

    @Column(nullable = false, length = 400)
    private String words;

    @Column(name = "card_file", length = 60)
    private String card;

    @Column(name = "ref_file", length = 60)
    private String ref;

    @Column(nullable = false, columnDefinition = "integer default 0")
    private int position;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    protected Garment() {
    }

    public Garment(String slot, String name, String state, String words) {
        this.slot = slot;
        this.name = name;
        this.state = state;
        this.words = words;
    }

    public Long getId() { return id; }
    public String getSlot() { return slot; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getShop() { return shop; }
    public void setShop(String shop) { this.shop = shop; }
    public String getPrice() { return price; }
    public void setPrice(String price) { this.price = price; }
    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }
    public String getState() { return state; }
    public void setState(String state) { this.state = state; }
    public String getWords() { return words; }
    public void setWords(String words) { this.words = words; }
    public String getCard() { return card; }
    public void setCard(String card) { this.card = card; }
    public String getRef() { return ref; }
    public void setRef(String ref) { this.ref = ref; }
    public int getPosition() { return position; }
    public void setPosition(int position) { this.position = position; }
    public Instant getCreatedAt() { return createdAt; }
}
