package com.contesthelper.repository;

import com.contesthelper.model.RegistrationForm;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface RegistrationFormRepository extends JpaRepository<RegistrationForm, Long> {
    List<RegistrationForm> findAllByOrderByIdDesc();
}
