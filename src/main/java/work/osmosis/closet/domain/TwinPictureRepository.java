package work.osmosis.closet.domain;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TwinPictureRepository extends JpaRepository<TwinPicture, Long> {
    List<TwinPicture> findAllByOrderByIdAsc();
    Optional<TwinPicture> findFirstByChosenTrue();
}
