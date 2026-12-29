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

    @Column(length = 1200)
    private String defenseTranscript;

    @Column(length = 48)
    private String excuseCategory;

    private Boolean perjuryDetected;

    @Column(length = 48)
    private String verdictCode;

    @Column(length = 48)
    private String verdictSubType;

    @Column(length = 180)
    private String verdictTitle;

    @Column(length = 1200)
    private String judgeVerdictLine;

    private Integer savedAmountInr;

    private Boolean checkoutUnlocked;

    @Column(length = 4000)
    private String caseContextJson;

    private Instant resolvedAt;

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
        this.prosecutorOpeningLine = truncateSafe(prosecutorOpeningLine, 1180);
        this.createdAt = createdAt;
    }

    public String getCaseId() { return caseId; }
    public String getPresetId() { return presetId; }
    public String getAppName() { return appName; }
    public String getMerchantName() { return merchantName; }
    public int getCartTotalInr() { return cartTotalInr; }
    public void setCartTotalInr(int cartTotalInr) { this.cartTotalInr = cartTotalInr; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getPrismCategory() { return prismCategory; }
    public double getPrismUrgeScore() { return prismUrgeScore; }
    public double getPrismEmotionalProbability() { return prismEmotionalProbability; }
    public String getProsecutorOpeningLine() { return prosecutorOpeningLine; }
    public String getDefenseTranscript() { return defenseTranscript; }
    public void setDefenseTranscript(String defenseTranscript) { this.defenseTranscript = truncateSafe(defenseTranscript, 1180); }
    public String getExcuseCategory() { return excuseCategory; }
    public void setExcuseCategory(String excuseCategory) { this.excuseCategory = excuseCategory; }
    public Boolean getPerjuryDetected() { return perjuryDetected; }
    public void setPerjuryDetected(Boolean perjuryDetected) { this.perjuryDetected = perjuryDetected; }
    public String getVerdictCode() { return verdictCode; }
    public void setVerdictCode(String verdictCode) { this.verdictCode = verdictCode; }
    public String getVerdictSubType() { return verdictSubType; }
    public void setVerdictSubType(String verdictSubType) { this.verdictSubType = verdictSubType; }
    public String getVerdictTitle() { return verdictTitle; }
    public void setVerdictTitle(String verdictTitle) { this.verdictTitle = truncateSafe(verdictTitle, 175); }
    public String getJudgeVerdictLine() { return judgeVerdictLine; }
    public void setJudgeVerdictLine(String judgeVerdictLine) { this.judgeVerdictLine = truncateSafe(judgeVerdictLine, 1180); }
    public Integer getSavedAmountInr() { return savedAmountInr; }
    public void setSavedAmountInr(Integer savedAmountInr) { this.savedAmountInr = savedAmountInr; }
    public Boolean getCheckoutUnlocked() { return checkoutUnlocked; }
    public void setCheckoutUnlocked(Boolean checkoutUnlocked) { this.checkoutUnlocked = checkoutUnlocked; }
    public String getCaseContextJson() { return caseContextJson; }
    public void setCaseContextJson(String caseContextJson) { this.caseContextJson = caseContextJson; }
    public Instant getResolvedAt() { return resolvedAt; }
    public void setResolvedAt(Instant resolvedAt) { this.resolvedAt = resolvedAt; }
    public Instant getCreatedAt() { return createdAt; }

    private static String truncateSafe(String value, int maxLen) {
        if (value == null || value.length() <= maxLen) {
            return value;
        }
        return value.substring(0, maxLen);
    }
}
