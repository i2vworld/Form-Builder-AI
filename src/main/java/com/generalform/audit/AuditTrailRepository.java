package com.generalform.audit;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface AuditTrailRepository extends JpaRepository<AuditEntry, UUID> {

    List<AuditEntry> findAllByOrderByEntryIndexAsc();

    @Query("""
            select a from AuditEntry a
            where (:actor is null or a.actor = :actor)
              and (:action is null or a.action = :action)
            order by a.entryIndex desc
            """)
    Page<AuditEntry> search(@Param("actor") String actor, @Param("action") String action, Pageable pageable);
}
