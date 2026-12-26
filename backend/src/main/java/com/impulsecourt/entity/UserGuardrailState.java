package com.impulsecourt.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "user_guardrail_state")
public class UserGuardrailState {

    @Id
    @Column(length = 64)
    private String userId;

    @Column(nullable = false)
    private int weeklyCheatPassesRemaining;

    @Column(nullable = false)
    private int weeklyCheatPassLimit;

    @Column(nullable = false)
    private int totalSavedInr;

    @Column(nullable = false)
    private int walkoutStreakCount;

    private Integer impulsesBeatenCount;

    @Column(length = 16)
    private String cheatPassWeekKey;

    @Column(nullable = false)
    private Instant updatedAt;

    protected UserGuardrailState() {
    }

    public UserGuardrailState(
            String userId,
            int weeklyCheatPassesRemaining,
            int weeklyCheatPassLimit,
            int totalSavedInr,
            int walkoutStreakCount,
            Instant updatedAt
    ) {
        this.userId = userId;
        this.weeklyCheatPassesRemaining = weeklyCheatPassesRemaining;
        this.weeklyCheatPassLimit = weeklyCheatPassLimit;
        this.totalSavedInr = totalSavedInr;
        this.walkoutStreakCount = walkoutStreakCount;
        this.impulsesBeatenCount = 0;
        this.updatedAt = updatedAt;
    }

    public String getUserId() { return userId; }
    public int getWeeklyCheatPassesRemaining() { return weeklyCheatPassesRemaining; }
    public void setWeeklyCheatPassesRemaining(int weeklyCheatPassesRemaining) { this.weeklyCheatPassesRemaining = weeklyCheatPassesRemaining; }
    public int getWeeklyCheatPassLimit() { return weeklyCheatPassLimit; }
    public void setWeeklyCheatPassLimit(int weeklyCheatPassLimit) { this.weeklyCheatPassLimit = weeklyCheatPassLimit; }
    public int getTotalSavedInr() { return totalSavedInr; }
    public void setTotalSavedInr(int totalSavedInr) { this.totalSavedInr = totalSavedInr; }
    public int getWalkoutStreakCount() { return walkoutStreakCount; }
    public void setWalkoutStreakCount(int walkoutStreakCount) { this.walkoutStreakCount = walkoutStreakCount; }
    public int getImpulsesBeatenCount() { return impulsesBeatenCount == null ? 0 : impulsesBeatenCount; }
    public void setImpulsesBeatenCount(Integer impulsesBeatenCount) { this.impulsesBeatenCount = impulsesBeatenCount; }
    public String getCheatPassWeekKey() { return cheatPassWeekKey; }
    public void setCheatPassWeekKey(String cheatPassWeekKey) { this.cheatPassWeekKey = cheatPassWeekKey; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
