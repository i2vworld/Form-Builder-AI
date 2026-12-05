package com.generalform.repository;

import com.generalform.entity.FormExportConfig;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface FormExportConfigRepository extends JpaRepository<FormExportConfig, UUID> {
    Optional<FormExportConfig> findByFormTemplateId(UUID formTemplateId);

    void deleteByFormTemplateId(UUID formTemplateId);
}
