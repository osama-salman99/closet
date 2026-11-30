package work.osmosis.closet.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.LocalDate;

/**
 * How much of Cloudflare's free daily allowance this app has used on one day (the day as Cloudflare counts
 * it, in UTC). Cloudflare counts in "neurons", 10,000 free a day; a look costs about 110 of them.
 */
@Entity
public class DayUse {

    @Id
    @Column(name = "use_day")   // "day" is a reserved word in H2
    private LocalDate day;

    @Column(nullable = false, columnDefinition = "integer default 0")
    private int neurons;

    protected DayUse() {
    }

    public DayUse(LocalDate day) {
        this.day = day;
    }

    public LocalDate getDay() { return day; }
    public int getNeurons() { return neurons; }
    public void setNeurons(int neurons) { this.neurons = neurons; }
}
