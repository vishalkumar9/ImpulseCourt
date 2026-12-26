package com.impulsecourt.repository;

import com.impulsecourt.entity.ExcuseReplayRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;

public interface ExcuseReplayRecordRepository extends JpaRepository<ExcuseReplayRecord, Long> {

    long countByUserIdAndExcuseTypeAndCreatedAtAfter(String userId, String excuseType, Instant since);

    List<ExcuseReplayRecord> findByUserIdAndCreatedAtAfterOrderByCreatedAtDesc(String userId, Instant since);

    void deleteByUserId(String userId);
}
