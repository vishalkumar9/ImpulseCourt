package com.impulsecourt.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "court_cases")
public class CourtCase {

    @Id
    @Column(length = 64)
    private String caseId;

    @Column(nullable = false, length = 64)
    private String presetId;

    @Column(nullable = false, length = 32)
    private String appName;

    @Column(nullable = false, length = 120)
    private String merchantName;

    @Column(nullable = false)
    private int cartTotalInr;

    @Column(nullable = false, length = 48)
    private String status;

    @Column(length = 64)
    private String prismCategory;

    private double prismUrgeScore;

    private double prismEmotionalProbability;

    @Column(length = 1200)
    private String prosecutorOpeningLine;

    @Column(nullable = false)
    private Instant createdAt;

    protected CourtCase() {
    }

    public CourtCase(
            String caseId,
            String presetId,
            String appName,
            String merchantName,
            int cartTotalInr,
            String status,
            String prismCategory,
            double prismUrgeScore,
            double prismEmotionalProbability,
            String prosecutorOpeningLine,
            Instant createdAt
    ) {
        this.caseId = caseId;
        this.presetId = presetId;
        this.appName = appName;
        this.merchantName = merchantName;
        this.cartTotalInr = cartTotalInr;
        this.status = status;
        this.prismCategory = prismCategory;
        this.prismUrgeScore = prismUrgeScore;
        this.prismEmotionalProbability = prismEmotionalProbability;
        this.prosecutorOpeningLine = prosecutorOpeningLine;
        this.createdAt = createdAt;
    }

    public String getCaseId() { return caseId; }
    public String getPresetId() { return presetId; }
    public String getAppName() { return appName; }
    public String getMerchantName() { return merchantName; }
    public int getCartTotalInr() { return cartTotalInr; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getPrismCategory() { return prismCategory; }
    public double getPrismUrgeScore() { return prismUrgeScore; }
    public double getPrismEmotionalProbability() { return prismEmotionalProbability; }
    public String getProsecutorOpeningLine() { return prosecutorOpeningLine; }
    public Instant getCreatedAt() { return createdAt; }
}
