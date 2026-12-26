package com.impulsecourt.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * Persists user defense excuses in H2 so Layer 3 of the Perjury Engine can track
 * 7-day replay fatigue (e.g., repeating "Empty Fridge" multiple times in the same week).
 */
@Entity
@Table(
        name = "excuse_replay_records",
        indexes = @Index(name = "idx_excuse_user_type_created", columnList = "userId, excuseType, createdAt")
)
public class ExcuseReplayRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 64)
    private String userId;

    @Column(nullable = false, length = 64)
    private String caseId;

    @Column(nullable = false, length = 48)
    private String excuseType;

    @Column(length = 1000)
    private String transcript;

    @Column(nullable = false)
    private boolean perjuryTriggered;

    @Column(nullable = false)
    private Instant createdAt;

    protected ExcuseReplayRecord() {
    }

    public ExcuseReplayRecord(
            String userId,
            String caseId,
            String excuseType,
            String transcript,
            boolean perjuryTriggered,
            Instant createdAt
    ) {
        this.userId = userId;
        this.caseId = caseId;
        this.excuseType = excuseType;
        this.transcript = transcript;
        this.perjuryTriggered = perjuryTriggered;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public String getUserId() { return userId; }
    public String getCaseId() { return caseId; }
    public String getExcuseType() { return excuseType; }
    public String getTranscript() { return transcript; }
    public boolean isPerjuryTriggered() { return perjuryTriggered; }
    public Instant getCreatedAt() { return createdAt; }
}
