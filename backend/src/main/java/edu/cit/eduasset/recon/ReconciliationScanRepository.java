package edu.cit.eduasset.recon;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReconciliationScanRepository extends JpaRepository<ReconciliationScanEntity, Long> {

    List<ReconciliationScanEntity> findBySessionIdOrderByAtAscIdAsc(String sessionId);

    boolean existsBySessionIdAndAssetId(String sessionId, String assetId);
}
