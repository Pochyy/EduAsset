package edu.cit.eduasset.common.repository;

import edu.cit.eduasset.common.entity.AuditLogEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditLogRepository extends JpaRepository<AuditLogEntity, String> {}
