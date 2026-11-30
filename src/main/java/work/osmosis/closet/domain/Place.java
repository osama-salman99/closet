package work.osmosis.closet.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

/**
 * Somewhere the twin can stand. {@code base} is the picture of the twin standing there in plain clothes;
 * every look in this place is that picture with only the clothes changed. It is made the first time the
 * place is used and again when another twin is chosen ({@code baseTwin} says whose it is).
 */
@Entity
public class Place {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 40)
    private String name;

    @Column(nullable = false, length = 400)
    private String words;

    @Column(name = "base_file", length = 60)
    private String base;

    @Column(name = "base_twin_id")
    private Long baseTwin;

    @Column(nullable = false, columnDefinition = "integer default 0")
    private int position;

    protected Place() {
    }

    public Place(String name, String words, int position) {
        this.name = name;
        this.words = words;
        this.position = position;
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public String getWords() { return words; }
    public String getBase() { return base; }
    public Long getBaseTwin() { return baseTwin; }
    public void setBase(String base, Long twin) { this.base = base; this.baseTwin = twin; }
    public int getPosition() { return position; }
}
