package ru.memory.backend.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import ru.memory.backend.domain.AuditEntry;

import java.util.List;

public interface AuditRepository extends JpaRepository<AuditEntry, Integer>, JpaSpecificationExecutor<AuditEntry> {
    @Query("SELECT DISTINCT a.action FROM AuditEntry a ORDER BY a.action")
    List<String> distinctActions();
}
