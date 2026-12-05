package com.generalform.repository;

import com.generalform.entity.FormTemplate;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface FormTemplateRepository extends JpaRepository<FormTemplate, UUID> {
    List<FormTemplate> findByIsActiveTrueOrderByCreatedAtDesc();

    List<FormTemplate> findAllByOrderByCreatedAtDesc();
}
