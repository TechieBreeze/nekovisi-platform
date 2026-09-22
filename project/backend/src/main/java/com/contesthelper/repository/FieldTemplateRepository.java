package com.contesthelper.repository;

import com.contesthelper.model.FieldTemplate;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface FieldTemplateRepository extends JpaRepository<FieldTemplate, Long> {
    long countByIsBuiltinTrue();
    List<FieldTemplate> findAllByOrderByIsBuiltinDescIdAsc();
}
