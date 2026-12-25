package com.impulsecourt.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "telemetry_events")
public class TelemetryEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 64)
    private String caseId;

    @Column(nullable = false, length = 48)
    private String sarvamProduct;

    @Column(nullable = false, length = 64)
    private String model;

    @Column(nullable = false, length = 160)
    private String endpoint;

    @Column(nullable = false)
    private long latencyMs;

    @Column(nullable = false, length = 24)
    private String executionMode;

    @Column(nullable = false)
    private boolean success;

    @Column(length = 400)
    private String detail;

    @Column(nullable = false)
    private Instant createdAt;

    protected TelemetryEvent() {
    }

    public TelemetryEvent(
            String caseId,
            String sarvamProduct,
            String model,
            String endpoint,
            long latencyMs,
            String executionMode,
            boolean success,
            String detail,
            Instant createdAt
    ) {
        this.caseId = caseId;
        this.sarvamProduct = sarvamProduct;
        this.model = model;
        this.endpoint = endpoint;
        this.latencyMs = latencyMs;
        this.executionMode = executionMode;
        this.success = success;
        this.detail = detail;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public String getCaseId() { return caseId; }
    public String getSarvamProduct() { return sarvamProduct; }
    public String getModel() { return model; }
    public String getEndpoint() { return endpoint; }
    public long getLatencyMs() { return latencyMs; }
    public String getExecutionMode() { return executionMode; }
    public boolean isSuccess() { return success; }
    public String getDetail() { return detail; }
    public Instant getCreatedAt() { return createdAt; }
}
