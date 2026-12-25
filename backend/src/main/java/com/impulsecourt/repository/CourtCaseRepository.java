package com.impulsecourt.repository;

import com.impulsecourt.entity.CourtCase;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CourtCaseRepository extends JpaRepository<CourtCase, String> {
    List<CourtCase> findTop20ByOrderByCreatedAtDesc();
}
