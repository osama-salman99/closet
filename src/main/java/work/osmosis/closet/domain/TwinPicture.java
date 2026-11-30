package work.osmosis.closet.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import java.time.Instant;

/** A picture of the twin in plain clothes against a studio wall; the owner picks one of them to be the twin. */
@Entity
public class TwinPicture {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 60)
    private String file;

    @Column(nullable = false, columnDefinition = "boolean default false")
    private boolean chosen;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    protected TwinPicture() {
    }

    public TwinPicture(String file) {
        this.file = file;
    }

    public Long getId() { return id; }
    public String getFile() { return file; }
    public boolean isChosen() { return chosen; }
    public void setChosen(boolean chosen) { this.chosen = chosen; }
    public Instant getCreatedAt() { return createdAt; }
}
