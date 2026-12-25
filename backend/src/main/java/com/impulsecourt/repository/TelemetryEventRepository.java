package com.impulsecourt.repository;

import com.impulsecourt.entity.TelemetryEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TelemetryEventRepository extends JpaRepository<TelemetryEvent, Long> {
    List<TelemetryEvent> findTop50ByOrderByCreatedAtDesc();
    List<TelemetryEvent> findByCaseIdOrderByCreatedAtAsc(String caseId);
}
