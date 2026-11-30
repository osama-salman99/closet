package work.osmosis.closet.domain;

import java.time.LocalDate;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DayUseRepository extends JpaRepository<DayUse, LocalDate> {
}
