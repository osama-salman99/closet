package work.osmosis.closet.domain;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LookRepository extends JpaRepository<Look, Long> {
    List<Look> findAllByTwinOrderByIdDesc(Long twin);
    Optional<Look> findBySignature(String signature);
    List<Look> findAllByTopOrBottomOrShoesOrCoat(Long top, Long bottom, Long shoes, Long coat);
}
