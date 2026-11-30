package work.osmosis.closet.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * One outfit on one twin in one place, as a finished picture. {@code signature} names that combination,
 * so asking for it again opens the picture already made instead of making (and paying for) another.
 */
@Entity
public class Look {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 120)
    private String signature;

    // The column names end in _id: "top" on its own is a reserved word in H2 (and "value" taught Cart the same lesson).
    @Column(name = "twin_id", nullable = false)
    private Long twin;

    @Column(name = "place_id", nullable = false)
    private Long place;

    @Column(name = "top_id")
    private Long top;

    @Column(name = "bottom_id")
    private Long bottom;

    @Column(name = "shoes_id")
    private Long shoes;

    @Column(name = "coat_id")
    private Long coat;

    @Column(nullable = false, length = 60)
    private String file;

    /** How long the picture took to make, in seconds. */
    @Column(nullable = false, columnDefinition = "double precision default 0")
    private double seconds;

    /** The clip of this look turning round once, when one was made (a paid extra, so only on request). */
    @Column(name = "spin_file", length = 60)
    private String spin;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    protected Look() {
    }

    public Look(String signature, Long twin, Long place, Long top, Long bottom, Long shoes, Long coat, String file, double seconds) {
        this.signature = signature;
        this.twin = twin;
        this.place = place;
        this.top = top;
        this.bottom = bottom;
        this.shoes = shoes;
        this.coat = coat;
        this.file = file;
        this.seconds = seconds;
    }

    public static String signature(Long twin, Long place, Long top, Long bottom, Long shoes, Long coat) {
        return twin + "|" + place + "|" + n(top) + "|" + n(bottom) + "|" + n(shoes) + "|" + n(coat);
    }

    private static String n(Long id) {
        return id == null ? "-" : id.toString();
    }

    public Long getId() { return id; }
    public String getSignature() { return signature; }
    public Long getTwin() { return twin; }
    public Long getPlace() { return place; }
    public Long getTop() { return top; }
    public Long getBottom() { return bottom; }
    public Long getShoes() { return shoes; }
    public Long getCoat() { return coat; }
    public String getFile() { return file; }
    public double getSeconds() { return seconds; }
    public String getSpin() { return spin; }
    public void setSpin(String spin) { this.spin = spin; }
    public Instant getCreatedAt() { return createdAt; }
}
