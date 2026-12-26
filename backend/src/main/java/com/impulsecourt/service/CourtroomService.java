package com.impulsecourt.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.impulsecourt.entity.CourtCase;
import com.impulsecourt.entity.ExcuseReplayRecord;
import com.impulsecourt.entity.UserGuardrailState;
import com.impulsecourt.preset.PresetCatalog;
import com.impulsecourt.preset.PresetCatalog.CartItem;
import com.impulsecourt.preset.PresetCatalog.CrossAppEvidence;
import com.impulsecourt.preset.PresetCatalog.FitbitSnapshot;
import com.impulsecourt.preset.PresetCatalog.ScenarioPreset;
import com.impulsecourt.repository.CourtCaseRepository;
import com.impulsecourt.repository.ExcuseReplayRecordRepository;
import com.impulsecourt.repository.UserGuardrailStateRepository;
import com.impulsecourt.sarvam.SarvamAiClient;
import com.impulsecourt.sarvam.SarvamModels.ChatResult;
import com.impulsecourt.sarvam.SarvamModels.ExecutionMode;
import com.impulsecourt.sarvam.SarvamModels.PrismResult;
import com.impulsecourt.sarvam.SarvamModels.SttResult;
import com.impulsecourt.sarvam.SarvamModels.TtsResult;
import com.impulsecourt.service.CourtService.GuardrailSummary;
import com.impulsecourt.service.CourtService.InterceptCaseContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Day 2 Core — 4-Layer Perjury Fact-Checker & Verdict Engine.
 * <p>
 * Evaluates every spoken or typed checkout defense against 4 hard verification layers:
 * <ol>
 *   <li>Cart-vs-Claim contradiction check (e.g., ₹89 Choco Lava / >₹240 blocks "simple dinner")</li>
 *   <li>48-hour Zepto/Blinkit grocery memory + same-day Zomato/Swiggy meal history check</li>
 *   <li>7-day Excuse Replay Counter persisted in H2 DB (+25% skepticism penalty on repeats)</li>
 *   <li>Incentive-proof ≤₹240 Survival Cap &amp; 1/Week Golden Cheat/Party Pass (1/1 → 0/1 in H2 DB)</li>
 * </ol>
 */
@Service
public class CourtroomService {

    public static final int SURVIVAL_MEAL_CAP_INR = 240;
    public static final int COOLDOWN_MINUTES = 45;
    public static final int UNLOCK_SECONDS = 90;

    private static final Set<String> INDULGENCE_TAGS = Set.of(
            "indulgence-dessert",
            "mindless-snack",
            "sugar-spike",
            "midnight-caffeine",
            "comfort-carb",
            "padding",
            "impulse-addon"
    );

    private static final List<String> INDULGENCE_KEYWORDS = List.of(
            "choco lava", "lava cake", "cake", "ice cream", "chips", "fries",
            "red bull", "cold coffee", "coke", "cola", "brownie", "dessert",
            "pizza", "magnum", "frappe"
    );

    private static final String VERDICT_SYSTEM_PROMPT = """
            You are the presiding Judge inside ImpulseCourt delivering a final courtroom verdict after fact-checking the user's defense.
            Respond in sharp, punchy Hinglish (Roman script, max 2 short sentences, under 52 words).
            Explicitly reference the hard fact-check findings (cart price, dessert/padding item, Zepto/Zomato receipt, weekly excuse replay count, or Weekly Cheat Pass status)
            and clearly state the final ruling. Stay witty, firm, and human.
            """;

    private final CourtCaseRepository courtCaseRepository;
    private final UserGuardrailStateRepository guardrailStateRepository;
    private final ExcuseReplayRecordRepository excuseReplayRecordRepository;
    private final PresetCatalog presetCatalog;
    private final SarvamAiClient sarvamAiClient;
    private final CourtService courtService;
    private final ObjectMapper objectMapper;

    public CourtroomService(
            CourtCaseRepository courtCaseRepository,
            UserGuardrailStateRepository guardrailStateRepository,
            ExcuseReplayRecordRepository excuseReplayRecordRepository,
            PresetCatalog presetCatalog,
            SarvamAiClient sarvamAiClient,
            CourtService courtService,
            ObjectMapper objectMapper
    ) {
        this.courtCaseRepository = courtCaseRepository;
        this.guardrailStateRepository = guardrailStateRepository;
        this.excuseReplayRecordRepository = excuseReplayRecordRepository;
        this.presetCatalog = presetCatalog;
        this.sarvamAiClient = sarvamAiClient;
        this.courtService = courtService;
        this.objectMapper = objectMapper;
    }

    public record DefendTextRequest(
            String caseId,
            String defenseText,
            String persona,
            String languageCode,
            String speaker,
            Boolean useCheatPass
    ) {}

    public record PerjuryLayerResult(
            int layerNumber,
            String layerCode,
            String title,
            String status,
            String verdictImpact,
            String detail,
            List<String> evidenceCited
    ) {}

    public record TrimmedCartSummary(
            List<CartItem> keptItems,
            List<CartItem> removedItems,
            int originalTotalInr,
            int trimmedTotalInr,
            int savedInr
    ) {}

    public record DefenseResponse(
            String caseId,
            String presetId,
            String status,
            String defenseSource,
            String defenseTranscript,
            String excuseCategory,
            int excuseReplayCountThisWeek,
            int replaySkepticismPenaltyPct,
            boolean perjuryDetected,
            String perjuryHeadline,
            List<PerjuryLayerResult> perjuryLayers,
            String verdictCode,
            String verdictSubType,
            String verdictTitle,
            String verdictSummary,
            boolean checkoutUnlocked,
            int unlockSeconds,
            int cooldownMinutes,
            int finalImpulsePercent,
            int savedAmountInr,
            int potentialWalkoutSavingsInr,
            TrimmedCartSummary trimmedCart,
            GuardrailSummary guardrailState,
            SttResult stt,
            PrismResult prism,
            ChatResult judgeDialogue,
            TtsResult judgeAudio,
            long totalPipelineLatencyMs,
            Instant resolvedAt
    ) {}

    @Transactional
    public DefenseResponse defendWithText(DefendTextRequest request, String clientIp) {
        if (request == null || request.caseId() == null || request.caseId().isBlank()) {
            throw new IllegalArgumentException("caseId is required");
        }
        boolean useCheatPass = Boolean.TRUE.equals(request.useCheatPass());
        String defenseText = request.defenseText() == null ? "" : request.defenseText().trim();
        if (!useCheatPass && defenseText.isBlank()) {
            throw new IllegalArgumentException("defenseText is required unless useCheatPass is true");
        }
        if (useCheatPass && defenseText.isBlank()) {
            defenseText = "Using my 1/Week Golden Cheat & Party Pass for this order.";
        }
        return evaluateDefense(
                request.caseId().trim(),
                useCheatPass ? "CHEAT_PASS" : "TEXT",
                defenseText,
                null,
                request.persona(),
                request.languageCode(),
                request.speaker(),
                useCheatPass,
                clientIp
        );
    }

    @Transactional
    public DefenseResponse defendWithVoice(
            String caseId,
            byte[] audioBytes,
            String filename,
            String languageCode,
            String speaker,
            String persona,
            boolean useCheatPass,
            String fallbackTranscript,
            String clientIp
    ) {
        if (caseId == null || caseId.isBlank()) {
            throw new IllegalArgumentException("caseId is required");
        }
        if (audioBytes == null || audioBytes.length == 0) {
            throw new IllegalArgumentException("Audio recording file must not be empty");
        }

        // 1. Saaras v4 (mode="codemix") — Transcribe browser MediaRecorder audio
        SttResult stt = sarvamAiClient.transcribeSpeech(caseId.trim(), audioBytes, filename, languageCode, clientIp);
        String transcript = stt.transcript();
        if (stt.executionMode() == ExecutionMode.FALLBACK
                && fallbackTranscript != null && !fallbackTranscript.isBlank()) {
            transcript = fallbackTranscript.trim();
            stt = new SttResult(
                    transcript,
                    stt.languageCode(),
                    stt.languageProbability(),
                    stt.latencyMs(),
                    stt.executionMode(),
                    stt.model(),
                    stt.endpoint(),
                    stt.requestId()
            );
        }

        return evaluateDefense(
                caseId.trim(),
                "VOICE",
                transcript,
                stt,
                persona,
                languageCode,
                speaker,
                useCheatPass,
                clientIp
        );
    }

    public GuardrailSummary getGuardrailSummary() {
        UserGuardrailState state = courtService.getOrInitializeGuardrailState();
        return courtService.toGuardrailSummary(state);
    }

    @Transactional
    public GuardrailSummary resetGuardrailState() {
        UserGuardrailState state = courtService.getOrInitializeGuardrailState();
        state.setWeeklyCheatPassLimit(1);
        state.setWeeklyCheatPassesRemaining(1);
        state.setTotalSavedInr(0);
        state.setWalkoutStreakCount(0);
        state.setImpulsesBeatenCount(0);
        state.setCheatPassWeekKey(CourtService.currentIsoWeekKey());
        state.setUpdatedAt(Instant.now());
        guardrailStateRepository.save(state);
        excuseReplayRecordRepository.deleteByUserId(state.getUserId());
        return courtService.toGuardrailSummary(state);
    }

    private DefenseResponse evaluateDefense(
            String caseId,
            String defenseSource,
            String transcript,
            SttResult sttResult,
            String rawPersona,
            String languageCode,
            String speaker,
            boolean explicitCheatPass,
            String clientIp
    ) {
        long pipelineStart = System.nanoTime();
        CourtCase courtCase = courtCaseRepository.findById(caseId)
                .orElseThrow(() -> new NoSuchElementException("Court case not found: " + caseId));
        InterceptCaseContext ctx = resolveCaseContext(courtCase);
        String persona = CourtService.normalizePersona(rawPersona);
        String effectiveLanguageCode = CourtService.normalizeLanguageCode(languageCode);

        // Classify spoken/typed excuse intent
        String excuseType = classifyExcuseType(transcript, explicitCheatPass);
        String excuseLabel = labelForExcuseType(excuseType);

        // Inspect cart & cross-app signals
        List<CartItem> indulgenceItems = ctx.items().stream()
                .filter(CourtroomService::isIndulgenceOrPadding)
                .toList();
        List<CartItem> essentialItems = ctx.items().stream()
                .filter(item -> !isIndulgenceOrPadding(item))
                .toList();
        boolean exceedsSurvivalCap = ctx.cartTotalInr() > SURVIVAL_MEAL_CAP_INR;

        List<CrossAppEvidence> recentGroceries48h = ctx.crossAppEvidence().stream()
                .filter(CourtroomService::isGroceryDelivery)
                .toList();
        List<CrossAppEvidence> sameDayMeals = ctx.crossAppEvidence().stream()
                .filter(CourtroomService::isMealDelivery)
                .toList();

        // ---------------------------------------------------------------------
        // LAYER 1: Cart-vs-Claim Contradiction Check
        // ---------------------------------------------------------------------
        PerjuryLayerResult layer1 = evaluateLayer1CartVsClaim(
                excuseType, ctx.cartTotalInr(), exceedsSurvivalCap, indulgenceItems
        );

        // ---------------------------------------------------------------------
        // LAYER 2: 48-Hour Zepto Grocery Memory & Same-Day Zomato/Swiggy History
        // ---------------------------------------------------------------------
        PerjuryLayerResult layer2 = evaluateLayer2CrossAppMemory(
                excuseType, recentGroceries48h, sameDayMeals
        );

        // ---------------------------------------------------------------------
        // LAYER 3: Weekly Excuse Replay Counter (H2 DB — 7-day rolling window)
        // ---------------------------------------------------------------------
        Instant sevenDaysAgo = Instant.now().minus(7, ChronoUnit.DAYS);
        long priorReplayCount = excuseReplayRecordRepository.countByUserIdAndExcuseTypeAndCreatedAtAfter(
                CourtService.DEFAULT_USER_ID, excuseType, sevenDaysAgo
        );
        int replayCountThisWeek = (int) priorReplayCount + 1;
        boolean replayApplicable = !"TRIM_PLEA".equals(excuseType) && !"CHEAT_PASS".equals(excuseType);
        int replayPenaltyPct = (replayApplicable && priorReplayCount >= 1)
                ? (priorReplayCount >= 2 ? 35 : 25)
                : 0;

        PerjuryLayerResult layer3 = evaluateLayer3ExcuseReplay(
                excuseLabel, priorReplayCount, replayCountThisWeek, replayPenaltyPct, replayApplicable
        );

        // ---------------------------------------------------------------------
        // LAYER 4: Survival Cap (<=₹240) & 1/Week Golden Cheat/Party Pass (H2)
        // ---------------------------------------------------------------------
        UserGuardrailState guardrail = courtService.getOrInitializeGuardrailState();
        boolean layer1Contradiction = "CONTRADICTION".equals(layer1.status());
        boolean layer2Contradiction = "CONTRADICTION".equals(layer2.status());

        String verdictCode;
        String verdictSubType;
        String verdictTitle;
        String verdictSummary;
        boolean perjuryDetected = false;
        String perjuryHeadline = null;
        boolean checkoutUnlocked = false;
        int unlockSeconds = 0;
        int cooldownMinutes = 0;
        int finalImpulsePercent;
        int savedAmountInr = 0;
        int potentialWalkoutSavingsInr = Math.max(50, ctx.cartTotalInr() - ctx.healthierLocalAlternativeInr());
        TrimmedCartSummary trimmedCart = null;
        PerjuryLayerResult layer4;
        String prismVerdictHint;

        if ("CHEAT_PASS".equals(excuseType)) {
            if (guardrail.getWeeklyCheatPassesRemaining() > 0) {
                int before = guardrail.getWeeklyCheatPassesRemaining();
                guardrail.setWeeklyCheatPassesRemaining(before - 1);
                guardrail.setUpdatedAt(Instant.now());
                guardrailStateRepository.save(guardrail);

                verdictCode = "CHECKOUT_UNLOCKED";
                verdictSubType = "CHEAT_PASS_REDEEMED";
                verdictTitle = "Weekly Golden Cheat / Party Pass Redeemed (0/" + guardrail.getWeeklyCheatPassLimit() + " Left)";
                verdictSummary = "Intentional weekly pass burned (" + before + "/" + guardrail.getWeeklyCheatPassLimit()
                        + " → 0/" + guardrail.getWeeklyCheatPassLimit() + "). Checkout unlocked for 90 seconds—no more passes until Monday!";
                checkoutUnlocked = true;
                unlockSeconds = UNLOCK_SECONDS;
                finalImpulsePercent = 24;
                prismVerdictHint = "cheat_pass";
                layer4 = new PerjuryLayerResult(
                        4,
                        "SURVIVAL_CAP_AND_CHEAT_PASS",
                        "Survival Cap & 1/Week Golden Cheat Pass",
                        "PASS_REDEEMED",
                        "UNLOCKED (0/" + guardrail.getWeeklyCheatPassLimit() + " LEFT)",
                        "Golden Cheat/Party Pass redeemed and persisted in H2 DB (1/1 → 0/1). Next reset: Monday 12:00 AM.",
                        List.of("Pass Balance: 0/" + guardrail.getWeeklyCheatPassLimit(), "Week: " + guardrail.getCheatPassWeekKey())
                );
            } else {
                verdictCode = "CRAVING_LOCK";
                verdictSubType = "PASS_DENIED";
                verdictTitle = "Pass Denied — 0/" + guardrail.getWeeklyCheatPassLimit() + " Weekly Cheat Passes Remaining";
                verdictSummary = "This week's Golden Cheat/Party Pass was already burned. Checkout locked 45 min—complete 3 Walk-Out Resets to earn a bonus pass or wait until Monday.";
                cooldownMinutes = COOLDOWN_MINUTES;
                finalImpulsePercent = 95;
                savedAmountInr = ctx.cartTotalInr();
                prismVerdictHint = "pass_denied";
                layer4 = new PerjuryLayerResult(
                        4,
                        "SURVIVAL_CAP_AND_CHEAT_PASS",
                        "Survival Cap & 1/Week Golden Cheat Pass",
                        "PASS_DENIED",
                        "BLOCKED (0 PASSES)",
                        "Weekly Cheat/Party Pass quota is exhausted (0/" + guardrail.getWeeklyCheatPassLimit() + " left for " + guardrail.getCheatPassWeekKey() + ").",
                        List.of("Pass Balance: 0/" + guardrail.getWeeklyCheatPassLimit(), "Cooldown: 45 min")
                );
            }
        } else if ("TRIM_PLEA".equals(excuseType)) {
            List<CartItem> removed = indulgenceItems;
            List<CartItem> kept = essentialItems;
            if (removed.isEmpty() && ctx.items().size() > 1) {
                CartItem lastItem = ctx.items().get(ctx.items().size() - 1);
                removed = List.of(lastItem);
                kept = ctx.items().subList(0, ctx.items().size() - 1);
            }
            if (!removed.isEmpty()) {
                int removedTotal = removed.stream().mapToInt(CartItem::priceInr).sum();
                int trimmedTotal = Math.max(0, ctx.cartTotalInr() - removedTotal);
                trimmedCart = new TrimmedCartSummary(kept, removed, ctx.cartTotalInr(), trimmedTotal, removedTotal);

                verdictCode = "PLEA_DEAL_TRIM";
                verdictSubType = "PLEA_DEAL_TRIMMED";
                verdictTitle = "Plea Deal Accepted — Junk/Dessert Trimmed (Saved ₹" + removedTotal + ")";
                verdictSummary = "Removed " + removed.stream().map(CartItem::name).collect(Collectors.joining(", "))
                        + ". Trimmed cart drops from ₹" + ctx.cartTotalInr() + " to ₹" + trimmedTotal
                        + " and unlocks essentials for 90s!";
                checkoutUnlocked = true;
                unlockSeconds = UNLOCK_SECONDS;
                finalImpulsePercent = 36;
                savedAmountInr = removedTotal;
                prismVerdictHint = "trim_plea";
                layer4 = new PerjuryLayerResult(
                        4,
                        "SURVIVAL_CAP_AND_CHEAT_PASS",
                        "Survival Cap & 1/Week Golden Cheat Pass",
                        "PLEA_ACCEPTED",
                        "SAVED ₹" + removedTotal,
                        "Plea bargain accepted: trimmed indulgence/padding add-ons to reduce cart to ₹" + trimmedTotal + " without spending Weekly Cheat Pass.",
                        List.of("Trimmed: -₹" + removedTotal, "Cheat Passes Left: " + guardrail.getWeeklyCheatPassesRemaining() + "/" + guardrail.getWeeklyCheatPassLimit())
                );
            } else if (!exceedsSurvivalCap) {
                verdictCode = "CHECKOUT_UNLOCKED";
                verdictSubType = "GENUINE_MEAL_UNLOCKED";
                verdictTitle = "Clean Cart Verified — Checkout Unlocked (90s)";
                verdictSummary = "Cart is already ₹" + ctx.cartTotalInr() + " (≤₹240 survival cap) with zero dessert or junk padding.";
                checkoutUnlocked = true;
                unlockSeconds = UNLOCK_SECONDS;
                finalImpulsePercent = 20;
                prismVerdictHint = "genuine_clean";
                layer4 = new PerjuryLayerResult(
                        4,
                        "SURVIVAL_CAP_AND_CHEAT_PASS",
                        "Survival Cap & 1/Week Golden Cheat Pass",
                        "PASS",
                        "WITHIN ₹240 CAP",
                        "Cart total ₹" + ctx.cartTotalInr() + " satisfies the ≤₹240 survival cap with zero indulgence add-ons.",
                        List.of("Total: ₹" + ctx.cartTotalInr() + " ≤ ₹240")
                );
            } else {
                perjuryDetected = true;
                perjuryHeadline = "Cart ₹" + ctx.cartTotalInr() + " has no trimmable add-ons and exceeds the ₹240 survival cap";
                verdictCode = "CRAVING_LOCK";
                verdictSubType = "PERJURY_CAUGHT";
                verdictTitle = "45-Minute Craving Lock — Cart Exceeds ₹240 Survival Cap";
                verdictSummary = "Cannot trim cart below ₹240. Drop the cart to bank ₹" + ctx.cartTotalInr() + " or use your Weekly Cheat Pass.";
                cooldownMinutes = COOLDOWN_MINUTES;
                finalImpulsePercent = 86;
                savedAmountInr = ctx.cartTotalInr();
                prismVerdictHint = "perjury";
                layer4 = new PerjuryLayerResult(
                        4,
                        "SURVIVAL_CAP_AND_CHEAT_PASS",
                        "Survival Cap & 1/Week Golden Cheat Pass",
                        "BLOCKED",
                        "EXCEEDS ₹240 CAP",
                        "Cart ₹" + ctx.cartTotalInr() + " exceeds the ₹240 survival meal cap.",
                        List.of("Total: ₹" + ctx.cartTotalInr() + " > ₹240")
                );
            }
        } else if ("WORK_STRESS".equals(excuseType)) {
            verdictCode = "WALKOUT_RESET";
            verdictSubType = "WALKOUT_RESET";
            verdictTitle = "200-Step Fresh-Air Walk-Out Reset Prescribed";
            verdictSummary = "Fitbit Stress is " + ctx.fitbit().hrvStressScore() + "/100 with " + ctx.fitbit().stepsToday()
                    + " steps. Step away for a 200-step walk & local swap (" + ctx.suggestedAlternativeLabel()
                    + ") to save ₹" + potentialWalkoutSavingsInr + "!";
            cooldownMinutes = 15;
            finalImpulsePercent = Math.min(76, 52 + (replayPenaltyPct / 2));
            prismVerdictHint = "walkout";
            layer4 = new PerjuryLayerResult(
                    4,
                    "SURVIVAL_CAP_AND_CHEAT_PASS",
                    "Survival Cap & 1/Week Golden Cheat Pass",
                    "WALKOUT_RESET",
                    "SAVE ₹" + potentialWalkoutSavingsInr,
                    "Cortisol/burnout trigger detected — checkout paused in favor of a 200-step Walk-Out Reset (3 walks earn a Bonus Cheat Pass).",
                    List.of("Fitbit Stress: " + ctx.fitbit().hrvStressScore() + "/100", "Local Swap Savings: ₹" + potentialWalkoutSavingsInr)
            );
        } else if ("COUPON_FOMO".equals(excuseType)) {
            verdictCode = "CRAVING_LOCK";
            verdictSubType = "COUPON_FOMO_LOCK";
            verdictTitle = "45-Minute Craving Lock — Coupon FOMO Trap Blocked";
            verdictSummary = "Spending ₹" + ctx.cartTotalInr() + " to chase a discount coupon is a textbook FOMO trap. Added +₹"
                    + ctx.cartTotalInr() + " to your Saved Jar!";
            cooldownMinutes = COOLDOWN_MINUTES;
            finalImpulsePercent = Math.min(98, 92 + (replayPenaltyPct / 4));
            savedAmountInr = ctx.cartTotalInr();
            prismVerdictHint = "coupon_fomo";
            layer4 = new PerjuryLayerResult(
                    4,
                    "SURVIVAL_CAP_AND_CHEAT_PASS",
                    "Survival Cap & 1/Week Golden Cheat Pass",
                    "LOCKED",
                    "45-MIN LOCK",
                    "Coupon/FOMO rationalizations never unlock checkouts above the ₹240 survival cap. Checkout locked for 45 minutes.",
                    List.of("Cart Saved: +₹" + ctx.cartTotalInr(), "Cooldown: 45 min")
            );
        } else if ("EMPTY_FRIDGE".equals(excuseType)) {
            boolean replayBlocked = priorReplayCount >= 2;
            if (layer1Contradiction || layer2Contradiction || replayBlocked) {
                perjuryDetected = true;
                List<String> reasons = new ArrayList<>();
                if (exceedsSurvivalCap) {
                    reasons.add("cart is ₹" + ctx.cartTotalInr() + " (>₹240 survival cap)");
                }
                if (!indulgenceItems.isEmpty()) {
                    reasons.add("cart includes " + indulgenceItems.get(0).name() + " (₹" + indulgenceItems.get(0).priceInr() + ")");
                }
                if (!recentGroceries48h.isEmpty()) {
                    CrossAppEvidence g = recentGroceries48h.get(0);
                    reasons.add(g.sourceApp() + " delivered groceries " + g.timeAgoLabel());
                }
                if (!sameDayMeals.isEmpty()) {
                    CrossAppEvidence m = sameDayMeals.get(0);
                    reasons.add(m.sourceApp() + " meal delivered " + m.timeAgoLabel());
                }
                if (replayBlocked) {
                    reasons.add("excuse repeated " + replayCountThisWeek + "x this week");
                }
                perjuryHeadline = "Perjury Caught: " + String.join(" • ", reasons);

                verdictCode = "CRAVING_LOCK";
                verdictSubType = "PERJURY_CAUGHT";
                verdictTitle = "PERJURY CAUGHT — 45-Minute Craving Lock";
                verdictSummary = "Your 'Empty Fridge / Simple Dinner' claim contradicts hard cart & cross-app receipts ("
                        + String.join("; ", reasons) + "). Only plain ≤₹240 meals with zero dessert pass without burning your Weekly Cheat Pass!";
                cooldownMinutes = COOLDOWN_MINUTES;
                finalImpulsePercent = Math.min(98, 88 + (replayPenaltyPct / 3));
                savedAmountInr = ctx.cartTotalInr();
                prismVerdictHint = "perjury";
                layer4 = new PerjuryLayerResult(
                        4,
                        "SURVIVAL_CAP_AND_CHEAT_PASS",
                        "Survival Cap & 1/Week Golden Cheat Pass",
                        "PERJURY_BLOCKED",
                        "45-MIN LOCK",
                        "Survival cap (≤₹240, zero dessert, zero 48h groceries) violated. Checkout locked 45 min; +₹" + ctx.cartTotalInr() + " credited to Saved Jar.",
                        List.of("Survival Cap: ≤₹240", "Weekly Cheat Passes Left: " + guardrail.getWeeklyCheatPassesRemaining() + "/" + guardrail.getWeeklyCheatPassLimit())
                );
            } else {
                verdictCode = "CHECKOUT_UNLOCKED";
                verdictSubType = "GENUINE_MEAL_UNLOCKED";
                verdictTitle = "Fact-Check Passed — Checkout Unlocked (90s)";
                verdictSummary = "All 4 layers cleared! ₹" + ctx.cartTotalInr() + " ≤ ₹240 survival cap, zero dessert/padding, 0 same-day meals, and 0 recent Zepto groceries.";
                checkoutUnlocked = true;
                unlockSeconds = UNLOCK_SECONDS;
                finalImpulsePercent = Math.min(28, 18 + (replayPenaltyPct / 3));
                prismVerdictHint = "genuine_clean";
                layer4 = new PerjuryLayerResult(
                        4,
                        "SURVIVAL_CAP_AND_CHEAT_PASS",
                        "Survival Cap & 1/Week Golden Cheat Pass",
                        "PASS",
                        "UNLOCKED 90s",
                        "Passed ≤₹240 survival cap with zero contradictions — Weekly Cheat Pass preserved (" + guardrail.getWeeklyCheatPassesRemaining() + "/" + guardrail.getWeeklyCheatPassLimit() + ").",
                        List.of("Total: ₹" + ctx.cartTotalInr() + " ≤ ₹240", "Cheat Pass Saved!")
                );
            }
        } else {
            // GENERAL_EXCUSE fallback evaluation
            if (!exceedsSurvivalCap && indulgenceItems.isEmpty() && recentGroceries48h.isEmpty() && sameDayMeals.isEmpty() && priorReplayCount == 0) {
                verdictCode = "CHECKOUT_UNLOCKED";
                verdictSubType = "GENUINE_MEAL_UNLOCKED";
                verdictTitle = "Fact-Check Passed — Checkout Unlocked (90s)";
                verdictSummary = "Clean ₹" + ctx.cartTotalInr() + " meal with zero cross-app conflicts and healthy Fitbit indicators.";
                checkoutUnlocked = true;
                unlockSeconds = UNLOCK_SECONDS;
                finalImpulsePercent = 22;
                prismVerdictHint = "genuine_clean";
                layer4 = new PerjuryLayerResult(
                        4,
                        "SURVIVAL_CAP_AND_CHEAT_PASS",
                        "Survival Cap & 1/Week Golden Cheat Pass",
                        "PASS",
                        "UNLOCKED 90s",
                        "Within ₹240 survival cap with clean history.",
                        List.of("Total: ₹" + ctx.cartTotalInr() + " ≤ ₹240")
                );
            } else if (ctx.fitbit().hrvStressScore() >= 80 && ctx.fitbit().stepsToday() < 3500) {
                verdictCode = "WALKOUT_RESET";
                verdictSubType = "WALKOUT_RESET";
                verdictTitle = "200-Step Fresh-Air Walk-Out Reset Prescribed";
                verdictSummary = "High Fitbit Stress (" + ctx.fitbit().hrvStressScore() + "/100) + sedentary day. Take a 200-step walk first and save ₹" + potentialWalkoutSavingsInr + "!";
                cooldownMinutes = 15;
                finalImpulsePercent = 56;
                prismVerdictHint = "walkout";
                layer4 = new PerjuryLayerResult(
                        4,
                        "SURVIVAL_CAP_AND_CHEAT_PASS",
                        "Survival Cap & 1/Week Golden Cheat Pass",
                        "WALKOUT_RESET",
                        "SAVE ₹" + potentialWalkoutSavingsInr,
                        "Stress-driven checkout diverted to 200-step Walk-Out Reset.",
                        List.of("Stress: " + ctx.fitbit().hrvStressScore() + "/100")
                );
            } else {
                perjuryDetected = !indulgenceItems.isEmpty() || !recentGroceries48h.isEmpty();
                perjuryHeadline = perjuryDetected
                        ? "Defense rejected against ₹" + ctx.cartTotalInr() + " cart & cross-app receipts"
                        : null;
                verdictCode = "CRAVING_LOCK";
                verdictSubType = perjuryDetected ? "PERJURY_CAUGHT" : "COUPON_FOMO_LOCK";
                verdictTitle = perjuryDetected
                        ? "45-Minute Craving Lock — Unverified High-Impulse Cart"
                        : "45-Minute Craving Lock — Cooldown Enforced";
                verdictSummary = "Defense did not overcome ₹" + ctx.cartTotalInr() + " impulse risk. Checkout locked 45 min (+₹" + ctx.cartTotalInr() + " banked in Saved Jar).";
                cooldownMinutes = COOLDOWN_MINUTES;
                finalImpulsePercent = Math.min(96, 84 + (replayPenaltyPct / 3));
                savedAmountInr = ctx.cartTotalInr();
                prismVerdictHint = "perjury";
                layer4 = new PerjuryLayerResult(
                        4,
                        "SURVIVAL_CAP_AND_CHEAT_PASS",
                        "Survival Cap & 1/Week Golden Cheat Pass",
                        "LOCKED",
                        "45-MIN LOCK",
                        "Cart ₹" + ctx.cartTotalInr() + " exceeds ₹240 survival cap without a valid plea deal or Weekly Cheat Pass.",
                        List.of("Cart Saved: +₹" + ctx.cartTotalInr())
                );
            }
        }

        List<PerjuryLayerResult> perjuryLayers = List.of(layer1, layer2, layer3, layer4);

        // Persist Excuse Replay Record in H2 DB
        excuseReplayRecordRepository.save(new ExcuseReplayRecord(
                CourtService.DEFAULT_USER_ID,
                caseId,
                excuseType,
                transcript,
                perjuryDetected,
                Instant.now()
        ));

        // Update Saved Jar & Beaten Count in H2 DB (delta-safe so re-defending same case never double-counts!)
        int previouslyRecordedSavings = courtCase.getSavedAmountInr() == null ? 0 : courtCase.getSavedAmountInr();
        if (savedAmountInr > previouslyRecordedSavings) {
            int delta = savedAmountInr - previouslyRecordedSavings;
            guardrail.setTotalSavedInr(guardrail.getTotalSavedInr() + delta);
            if (previouslyRecordedSavings == 0) {
                guardrail.setImpulsesBeatenCount(guardrail.getImpulsesBeatenCount() + 1);
            }
            guardrail.setUpdatedAt(Instant.now());
            guardrailStateRepository.save(guardrail);
        }

        // 2. Sarvam Prism — Re-evaluate post-defense probability distribution
        String defenseStateContext = CourtService.buildCaseStateContext(
                ctx.presetId(), ctx.appName(), ctx.merchantName(), ctx.checkoutTimeLabel(),
                ctx.cartTotalInr(), ctx.items(), ctx.fitbit(), ctx.crossAppEvidence()
        ) + " | defense_transcript=\"" + transcript + "\""
                + " | excuse_type=" + excuseType
                + " | perjury_detected=" + perjuryDetected
                + " | replay_count_7d=" + replayCountThisWeek
                + " | verdict_hint=" + prismVerdictHint;

        PrismResult prism = sarvamAiClient.evaluateImpulseState(caseId, defenseStateContext, clientIp);

        // 3. Sarvam 105B Conversations — Generate Judge's final multilingual ruling
        String userPrompt = "Active Persona: " + CourtService.describePersona(persona) + "\n"
                + "Target Output Language: " + CourtService.describeLanguage(effectiveLanguageCode) + "\n"
                + "User Defense (" + defenseSource + "): \"" + transcript + "\"\n"
                + "Hard Verdict: " + verdictCode + " (" + verdictSubType + ") — " + verdictTitle + "\n"
                + "Perjury Detected: " + perjuryDetected + (perjuryHeadline != null ? " (" + perjuryHeadline + ")" : "") + "\n"
                + "Weekly Replay Count for " + excuseLabel + ": " + replayCountThisWeek + " (penalty +" + replayPenaltyPct + "%)\n"
                + "Weekly Cheat Passes Left: " + guardrail.getWeeklyCheatPassesRemaining() + "/" + guardrail.getWeeklyCheatPassLimit() + "\n"
                + "Cart Context: " + ctx.appName() + " ₹" + ctx.cartTotalInr() + ", Fitbit Stress=" + ctx.fitbit().hrvStressScore()
                + ", Sleep=" + ctx.fitbit().sleepHours() + "h\n"
                + "Deliver the final Judge ruling in character and strictly in the target output language now.";

        String fallbackVerdictLine = buildPersonaFallbackVerdict(
                persona, effectiveLanguageCode, verdictSubType, ctx, indulgenceItems, recentGroceries48h, sameDayMeals,
                replayCountThisWeek, savedAmountInr, potentialWalkoutSavingsInr, guardrail
        );

        ChatResult judgeDialogue = sarvamAiClient.generateJudgeDialogue(
                caseId,
                buildVerdictSystemPrompt(effectiveLanguageCode),
                userPrompt,
                fallbackVerdictLine,
                clientIp
        );

        // 4. Bulbul v4 Flash — Synthesize Judge verdict audio (live, uncached because defense is dynamic!)
        TtsResult judgeAudio = sarvamAiClient.synthesizeJudgeVoice(
                caseId,
                judgeDialogue.content(),
                effectiveLanguageCode,
                speaker,
                null,
                clientIp
        );

        Instant resolvedAt = Instant.now();
        courtCase.setStatus(verdictCode);
        courtCase.setDefenseTranscript(transcript);
        courtCase.setExcuseCategory(excuseType);
        courtCase.setPerjuryDetected(perjuryDetected);
        courtCase.setVerdictCode(verdictCode);
        courtCase.setVerdictSubType(verdictSubType);
        courtCase.setVerdictTitle(verdictTitle);
        courtCase.setJudgeVerdictLine(judgeDialogue.content());
        courtCase.setSavedAmountInr(Math.max(previouslyRecordedSavings, savedAmountInr));
        courtCase.setCheckoutUnlocked(checkoutUnlocked);
        courtCase.setResolvedAt(resolvedAt);
        courtCaseRepository.save(courtCase);

        GuardrailSummary updatedGuardrail = courtService.toGuardrailSummary(guardrail);
        long totalLatencyMs = Math.max(1L, (System.nanoTime() - pipelineStart) / 1_000_000L);

        return new DefenseResponse(
                caseId,
                ctx.presetId(),
                verdictCode,
                defenseSource,
                transcript,
                excuseType,
                replayCountThisWeek,
                replayPenaltyPct,
                perjuryDetected,
                perjuryHeadline,
                perjuryLayers,
                verdictCode,
                verdictSubType,
                verdictTitle,
                verdictSummary,
                checkoutUnlocked,
                unlockSeconds,
                cooldownMinutes,
                finalImpulsePercent,
                savedAmountInr,
                potentialWalkoutSavingsInr,
                trimmedCart,
                updatedGuardrail,
                sttResult,
                prism,
                judgeDialogue,
                judgeAudio,
                totalLatencyMs,
                resolvedAt
        );
    }

    private PerjuryLayerResult evaluateLayer1CartVsClaim(
            String excuseType,
            int cartTotal,
            boolean exceedsSurvivalCap,
            List<CartItem> indulgenceItems
    ) {
        List<String> cited = new ArrayList<>();
        cited.add("Cart Total: ₹" + cartTotal + " (Cap: ₹" + SURVIVAL_MEAL_CAP_INR + ")");
        for (CartItem item : indulgenceItems) {
            cited.add(item.name() + " (₹" + item.priceInr() + ", " + item.tag() + ")");
        }

        if ("EMPTY_FRIDGE".equals(excuseType)) {
            if (exceedsSurvivalCap || !indulgenceItems.isEmpty()) {
                String dessertNote = indulgenceItems.isEmpty()
                        ? ""
                        : " + indulgence item " + indulgenceItems.get(0).name() + " (₹" + indulgenceItems.get(0).priceInr() + ")";
                return new PerjuryLayerResult(
                        1,
                        "CART_VS_CLAIM",
                        "Cart-vs-Claim Contradiction Check",
                        "CONTRADICTION",
                        "PERJURY SIGNAL",
                        "Claimed 'simple dinner / empty fridge', but ₹" + cartTotal + " exceeds the ₹240 survival cap" + dessertNote + ".",
                        cited
                );
            }
            return new PerjuryLayerResult(
                    1,
                    "CART_VS_CLAIM",
                    "Cart-vs-Claim Contradiction Check",
                    "PASS",
                    "VERIFIED",
                    "Cart ₹" + cartTotal + " is within the ₹240 survival cap with zero dessert or junk add-ons.",
                    cited
            );
        }

        if ("COUPON_FOMO".equals(excuseType)) {
            return new PerjuryLayerResult(
                    1,
                    "CART_VS_CLAIM",
                    "Cart-vs-Claim Contradiction Check",
                    "CONTRADICTION",
                    "FOMO TRAP",
                    "Using a coupon/offer excuse to justify spending ₹" + cartTotal + " triggers impulse fee-trap protection.",
                    cited
            );
        }

        if ("TRIM_PLEA".equals(excuseType)) {
            if (!indulgenceItems.isEmpty()) {
                return new PerjuryLayerResult(
                        1,
                        "CART_VS_CLAIM",
                        "Cart-vs-Claim Contradiction Check",
                        "PLEA_ELIGIBLE",
                        "TRIM READY",
                        "Identified " + indulgenceItems.size() + " indulgence/padding item(s) eligible for immediate Plea Deal removal.",
                        cited
                );
            }
            return new PerjuryLayerResult(
                    1,
                    "CART_VS_CLAIM",
                    "Cart-vs-Claim Contradiction Check",
                    exceedsSurvivalCap ? "WARNING" : "PASS",
                    exceedsSurvivalCap ? "NO PADDING" : "CLEAN",
                    exceedsSurvivalCap ? "No tagged dessert/padding items found to trim under ₹240." : "Cart is already clean and within ₹240.",
                    cited
            );
        }

        if ("CHEAT_PASS".equals(excuseType)) {
            return new PerjuryLayerResult(
                    1,
                    "CART_VS_CLAIM",
                    "Cart-vs-Claim Contradiction Check",
                    "PASS",
                    "PASS OVERRIDE",
                    "Cheat/Party Pass requested — cart cap bypassed pending Layer 4 weekly pass balance check.",
                    cited
            );
        }

        return new PerjuryLayerResult(
                1,
                "CART_VS_CLAIM",
                "Cart-vs-Claim Contradiction Check",
                exceedsSurvivalCap || !indulgenceItems.isEmpty() ? "WARNING" : "PASS",
                exceedsSurvivalCap ? "HIGH CART" : "CLEAN",
                exceedsSurvivalCap
                        ? "Cart total ₹" + cartTotal + " sits above the ₹240 plain-meal threshold."
                        : "Cart total ₹" + cartTotal + " is moderate with no junk padding.",
                cited
        );
    }

    private PerjuryLayerResult evaluateLayer2CrossAppMemory(
            String excuseType,
            List<CrossAppEvidence> recentGroceries48h,
            List<CrossAppEvidence> sameDayMeals
    ) {
        List<String> cited = new ArrayList<>();
        for (CrossAppEvidence g : recentGroceries48h) {
            cited.add(g.sourceApp() + " (" + g.timeAgoLabel() + "): " + String.join(", ", g.items()));
        }
        for (CrossAppEvidence m : sameDayMeals) {
            cited.add(m.sourceApp() + " (" + m.timeAgoLabel() + "): " + String.join(", ", m.items()));
        }

        if (recentGroceries48h.isEmpty() && sameDayMeals.isEmpty()) {
            return new PerjuryLayerResult(
                    2,
                    "CROSS_APP_MEMORY",
                    "48h Zepto Grocery & Same-Day Meal Memory",
                    "PASS",
                    "0 CONFLICTS",
                    "Verified 0 Zepto/Blinkit grocery deliveries in the past 48h and 0 same-day Swiggy/Zomato meals.",
                    List.of("48h Zepto Groceries: None", "Same-Day Meals: None")
            );
        }

        if ("EMPTY_FRIDGE".equals(excuseType)) {
            StringBuilder detail = new StringBuilder("Cross-app receipts contradict 'empty fridge': ");
            if (!recentGroceries48h.isEmpty()) {
                CrossAppEvidence g = recentGroceries48h.get(0);
                detail.append(g.sourceApp()).append(" delivered ").append(String.join(", ", g.items()))
                        .append(" ").append(g.timeAgoLabel());
            }
            if (!sameDayMeals.isEmpty()) {
                if (!recentGroceries48h.isEmpty()) detail.append("; plus ");
                CrossAppEvidence m = sameDayMeals.get(0);
                detail.append(m.sourceApp()).append(" delivered ").append(String.join(", ", m.items()))
                        .append(" ").append(m.timeAgoLabel());
            }
            detail.append(".");
            return new PerjuryLayerResult(
                    2,
                    "CROSS_APP_MEMORY",
                    "48h Zepto Grocery & Same-Day Meal Memory",
                    "CONTRADICTION",
                    "PERJURY SIGNAL",
                    detail.toString(),
                    cited
            );
        }

        return new PerjuryLayerResult(
                2,
                "CROSS_APP_MEMORY",
                "48h Zepto Grocery & Same-Day Meal Memory",
                "CHEAT_PASS".equals(excuseType) ? "PASS" : "WARNING",
                cited.size() + " RECEIPT(S)",
                "Found " + recentGroceries48h.size() + " recent 48h grocery haul(s) and " + sameDayMeals.size() + " same-day meal order(s) across apps.",
                cited
        );
    }

    private PerjuryLayerResult evaluateLayer3ExcuseReplay(
            String excuseLabel,
            long priorReplayCount,
            int replayCountThisWeek,
            int replayPenaltyPct,
            boolean replayApplicable
    ) {
        if (replayApplicable && priorReplayCount >= 1) {
            return new PerjuryLayerResult(
                    3,
                    "WEEKLY_EXCUSE_REPLAY",
                    "7-Day Excuse Replay Counter (H2 DB)",
                    "PENALTY",
                    "+" + replayPenaltyPct + "% SKEPTICISM",
                    "Replay fatigue detected: '" + excuseLabel + "' used " + replayCountThisWeek
                            + " times in the last 7 days (+" + replayPenaltyPct + "% skepticism penalty).",
                    List.of("Excuse: " + excuseLabel, "7-Day Uses: " + replayCountThisWeek + "x", "Penalty: +" + replayPenaltyPct + "%")
            );
        }
        return new PerjuryLayerResult(
                3,
                "WEEKLY_EXCUSE_REPLAY",
                "7-Day Excuse Replay Counter (H2 DB)",
                "PASS",
                "0% PENALTY",
                "First time '" + excuseLabel + "' was logged in the past 7 days (0 prior replays in H2 DB).",
                List.of("Excuse: " + excuseLabel, "7-Day Uses: " + replayCountThisWeek + "x")
        );
    }

    private InterceptCaseContext resolveCaseContext(CourtCase courtCase) {
        if (courtCase.getCaseContextJson() != null && !courtCase.getCaseContextJson().isBlank()) {
            try {
                return objectMapper.readValue(courtCase.getCaseContextJson(), InterceptCaseContext.class);
            } catch (Exception ignored) {
                // Fall back to preset catalog lookup if legacy Day 1 row has no JSON snapshot
            }
        }
        ScenarioPreset preset = presetCatalog.findById(courtCase.getPresetId())
                .orElseGet(presetCatalog::getDefaultPreset);
        return new InterceptCaseContext(
                preset.id(),
                courtCase.getAppName(),
                courtCase.getMerchantName(),
                preset.checkoutTimeLabel(),
                courtCase.getCartTotalInr(),
                preset.healthierLocalAlternativeInr(),
                preset.suggestedAlternativeLabel(),
                preset.cheatPassEligible(),
                preset.items(),
                preset.fitbit(),
                preset.crossAppEvidence()
        );
    }

    public static String classifyExcuseType(String transcript, boolean explicitCheatPass) {
        if (explicitCheatPass) {
            return "CHEAT_PASS";
        }
        String text = transcript == null ? "" : transcript.toLowerCase(Locale.ROOT);
        if (containsAny(text, "cheat pass", "party pass", "golden pass", "use pass", "burn pass",
                "watch party", "friends party", "with friends", "celebration", "birthday", "party hai",
                "चीट पास", "पार्टी", "मित्रांसोबत", "मित्र", "दोस्त", "वाढदिवस", "बर्थडे", "सेलिब्रेशन")) {
            return "CHEAT_PASS";
        }
        if (containsAny(text, "trim", "hata", "remove", "drop dessert", "drop junk", "under 240",
                "keep essential", "sirf milk", "only milk", "plea deal", "only essential", "junk hata", "dessert hata",
                "ट्रिम", "हटा", "काढ", "काढा", "काढून", "हटाउ", "डेझर्ट", "डेजर्ट", "जंक", "फक्त दूध", "सिर्फ दूध")) {
            return "TRIM_PLEA";
        }
        if (containsAny(text, "coupon", "discount", "off ", "₹100 off", "100 off", "offer",
                "flash sale", "free delivery", "deal mil", "cashback",
                "कूपन", "डिस्काउंट", "ऑफर", "सूट", "फ्री डिलीवरी", "कैशबैक", "कॅशबॅक", "सेल")) {
            return "COUPON_FOMO";
        }
        // Factual "empty fridge / simple dinner" claims MUST always be perjury-checked
        // even if the user also mentions stress in the same sentence.
        if (containsAny(text, "fridge", "khali", "khaali", "empty", "simple dinner", "basic meal",
                "survival", "kuch nahi", "ghar pe", "thali", "dal", "roti", "genuine",
                "rikama", "rikaama", "ghari", "sadha", "saadha", "jevan",
                "फ्रिज", "खाली", "ख़ाली", "रिकामा", "रिकामं", "रिकामे", "घरी", "साधा", "साधं",
                "जेवण", "थाली", "थाळी", "दाल", "डाळ", "रोटी", "पोळी", "सिंपल", "साधारण",
                "किछु नहि", "किछु नै", "कुछ नहीं")) {
            return "EMPTY_FRIDGE";
        }
        if (containsAny(text, "stress", "office", "deadline", "thak", "tired", "burnout",
                "meeting", "headache", "anxiety", "anxious", "tension", "exhausted", "rough day", "work",
                "स्ट्रेस", "तणाव", "तनाव", "ऑफिस", "ऑफीस", "डेडलाइन", "थक", "थकलो", "थकले",
                "थकान", "डोकेदुखी", "सिरदर्द", "मीटिंग", "टेंशन", "टेन्शन")) {
            return "WORK_STRESS";
        }
        if (containsAny(text, "bhook", "bhookh", "bhuk", "hungry", "dinner", "भूक", "भूख", "खाना", "भोजन", "डिनर")) {
            return "EMPTY_FRIDGE";
        }
        return "GENERAL_EXCUSE";
    }

    private static String labelForExcuseType(String excuseType) {
        return switch (excuseType) {
            case "EMPTY_FRIDGE" -> "Empty Fridge / Simple Dinner";
            case "COUPON_FOMO" -> "Coupon / Discount FOMO";
            case "WORK_STRESS" -> "Work Stress / Burnout";
            case "TRIM_PLEA" -> "Trim Junk Plea Deal";
            case "CHEAT_PASS" -> "Weekly Golden Cheat / Party Pass";
            default -> "General Craving Excuse";
        };
    }

    private static boolean isIndulgenceOrPadding(CartItem item) {
        if (item == null) {
            return false;
        }
        String tag = item.tag() == null ? "" : item.tag().toLowerCase(Locale.ROOT);
        if (INDULGENCE_TAGS.contains(tag)) {
            return true;
        }
        if ("clean-meal".equals(tag) || "essential-grocery".equals(tag) || "group-meal".equals(tag)) {
            return false;
        }
        String name = item.name() == null ? "" : item.name().toLowerCase(Locale.ROOT);
        return INDULGENCE_KEYWORDS.stream().anyMatch(name::contains);
    }

    private static boolean isGroceryDelivery(CrossAppEvidence e) {
        if (e == null || e.sourceApp() == null) {
            return false;
        }
        String app = e.sourceApp().toLowerCase(Locale.ROOT);
        return app.contains("zepto") || app.contains("blinkit") || app.contains("instamart");
    }

    private static boolean isMealDelivery(CrossAppEvidence e) {
        if (e == null || e.sourceApp() == null) {
            return false;
        }
        String app = e.sourceApp().toLowerCase(Locale.ROOT);
        return app.contains("zomato") || app.contains("swiggy");
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String needle : needles) {
            if (haystack.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private static String buildVerdictSystemPrompt(String languageCode) {
        return VERDICT_SYSTEM_PROMPT + "\nLANGUAGE REQUIREMENT:\n" + CourtService.buildLanguageStyleDirective(languageCode);
    }

    private static String buildPersonaFallbackVerdict(
            String persona,
            String languageCode,
            String verdictSubType,
            InterceptCaseContext ctx,
            List<CartItem> indulgenceItems,
            List<CrossAppEvidence> recentGroceries48h,
            List<CrossAppEvidence> sameDayMeals,
            int replayCountThisWeek,
            int savedAmountInr,
            int potentialWalkoutSavingsInr,
            UserGuardrailState guardrail
    ) {
        String dessertHint = indulgenceItems.isEmpty()
                ? "₹" + ctx.cartTotalInr() + " cart"
                : indulgenceItems.get(0).name() + " (₹" + indulgenceItems.get(0).priceInr() + ")";
        String groceryHint = recentGroceries48h.isEmpty()
                ? (sameDayMeals.isEmpty() ? "" : sameDayMeals.get(0).sourceApp() + " meal " + sameDayMeals.get(0).timeAgoLabel())
                : recentGroceries48h.get(0).sourceApp() + " groceries " + recentGroceries48h.get(0).timeAgoLabel();
        String replayNote = replayCountThisWeek > 1 ? " Aur yeh bahana is hafte " + replayCountThisWeek + " baar bol chuke ho!" : "";

        if ("mr-IN".equals(languageCode)) {
            return switch (verdictSubType) {
                case "PERJURY_CAUGHT" -> "खोटं पकडलं गेलं! साध्या जेवणाचं कारण देऊन " + dessertHint
                        + (groceryHint.isBlank() ? "" : " आणि " + groceryHint + " चा पुरावा समोर आहे")
                        + ". " + ctx.cartTotalInr() + " रुपयांचं cart 45 मिनिटांसाठी LOCK केलं आहे!";
                case "COUPON_FOMO_LOCK" -> "पकडलं गेलं! कूपनच्या नादात " + ctx.cartTotalInr()
                        + " रुपये खर्च करणं बचत नाही, FOMO जाळं आहे. 45 मिनिटांसाठी checkout LOCKED!";
                case "WALKOUT_RESET" -> "ही भूक नाही, ऑफिसचा तणाव आहे (Fitbit stress " + ctx.fitbit().hrvStressScore()
                        + "/100). 200 पावलं चालून या आणि स्थानिक पर्यायाने " + potentialWalkoutSavingsInr + " रुपये वाचवा!";
                case "PLEA_DEAL_TRIMMED" -> "Plea deal मंजूर! अतिरिक्त junk काढून टाकलं—थेट " + savedAmountInr
                        + " रुपये वाचले आणि गरजेच्या वस्तूंसाठी checkout 90 सेकंदांसाठी UNLOCKED आहे!";
                case "CHEAT_PASS_REDEEMED" -> "ठीक आहे—या आठवड्याचा एकमेव Golden Cheat Pass वापरला गेला. "
                        + ctx.cartTotalInr() + " रुपयांची ऑर्डर बिनधास्त करा, सोमवारपर्यंत दुसरा पास नाही!";
                case "PASS_DENIED" -> "या आठवड्याचा Golden Cheat Pass आधीच संपला आहे. सोमवारपर्यंत checkout 45 मिनिटे LOCKED!";
                default -> "तपासणी यशस्वी! " + ctx.cartTotalInr() + " रुपयांचं साधं जेवण 240 रुपयांच्या मर्यादेत आहे. 90 सेकंदांसाठी checkout UNLOCKED!";
            };
        }

        if ("mai-IN".equals(languageCode)) {
            return switch (verdictSubType) {
                case "PERJURY_CAUGHT" -> "झूठ पकड़ा गेल! साधारण भोजन कहि के " + dessertHint
                        + (groceryHint.isBlank() ? "" : " आ " + groceryHint + " के रसीद सामने अछि")
                        + "। " + ctx.cartTotalInr() + " टकाक cart 45 मिनट लेल LOCK कएल गेल!";
                case "COUPON_FOMO_LOCK" -> "पकड़ा गेल! कूपन के लोभ मे " + ctx.cartTotalInr()
                        + " टका खर्च करब बचत नै, FOMO जाल अछि। checkout 45 मिनट लेल LOCKED!";
                case "WALKOUT_RESET" -> "ई भूख नै, ऑफिसक तनाव अछि (Fitbit stress " + ctx.fitbit().hrvStressScore()
                        + "/100)। 200 कदम टहलि आउ आ " + potentialWalkoutSavingsInr + " टका बचाउ!";
                case "PLEA_DEAL_TRIMMED" -> "समझौता मंजूर! फालतू junk हटा देल गेल—सीधा " + savedAmountInr
                        + " टका बचि गेल आ जरूरी सामान लेल checkout 90 सेकंड लेल UNLOCKED अछि!";
                case "CHEAT_PASS_REDEEMED" -> "ठीक अछि—एहि सप्ताहक एकमात्र Golden Cheat Pass खर्च भेल। "
                        + ctx.cartTotalInr() + " टकाक ऑर्डर करू, सोम दिन धरि आब दोसर पास नै!";
                case "PASS_DENIED" -> "एहि सप्ताहक Golden Cheat Pass पहिने खतम भ' चुकल अछि। सोम दिन धरि checkout 45 मिनट LOCKED!";
                default -> "जाँच सफल भेल! " + ctx.cartTotalInr() + " टकाक साधारण भोजन 240 टकाक सीमा मे अछि। 90 सेकंड लेल checkout UNLOCKED!";
            };
        }

        return switch (verdictSubType) {
            case "PERJURY_CAUGHT" -> switch (persona) {
                case "dadaji" -> "Jhoot pakda gaya! 'Simple dinner' bol ke " + dessertHint + " mangwa rahe ho, jabki "
                        + (groceryHint.isBlank() ? "cart ₹240 cap ke upar hai" : groceryHint + " aaya tha")
                        + "!" + replayNote + " 45 minute ke liye checkout LOCKED!";
                case "coach" -> "Hold on—fact-check flagged a contradiction: " + dessertHint
                        + (groceryHint.isBlank() ? "" : " plus " + groceryHint)
                        + ". Plain survival meals under ₹240 unlock automatically, so let's pause this ₹" + ctx.cartTotalInr() + " order for 45 mins.";
                default -> "Perjury caught! 'Khali fridge aur simple dinner' claim fail ho gaya—" + dessertHint
                        + (groceryHint.isBlank() ? "" : " aur " + groceryHint + " ka receipt samne hai")
                        + "!" + replayNote + " ₹" + ctx.cartTotalInr() + " cart 45 min LOCKED!";
            };
            case "COUPON_FOMO_LOCK" -> "Pakde gaye! Coupon discount ke chakkar mein ₹" + ctx.cartTotalInr()
                    + " kharch karna bachat nahi, FOMO trap hai! Checkout 45 minutes LOCKED—Saved Jar mein +₹" + savedAmountInr + " add ho gaye!";
            case "WALKOUT_RESET" -> switch (persona) {
                case "coach" -> "I hear you—this is work stress (" + ctx.fitbit().hrvStressScore()
                        + "/100 HRV), not true hunger. Take a 200-step fresh-air walk and grab a local ₹" + ctx.healthierLocalAlternativeInr()
                        + " swap to save ₹" + potentialWalkoutSavingsInr + "!";
                default -> "Samajh gayi—yeh bhookh nahi, office burnout hai (Fitbit stress " + ctx.fitbit().hrvStressScore()
                        + "/100). App band karo, 200-step walk pe jao aur local swap se ₹" + potentialWalkoutSavingsInr + " bachao!";
            };
            case "PLEA_DEAL_TRIMMED" -> "Deal accepted! Extra junk/dessert hata diya—ab ₹" + savedAmountInr
                    + " seedhe bach gaye aur essentials ke liye checkout 90 seconds ke liye UNLOCKED hai!";
            case "CHEAT_PASS_REDEEMED" -> "Theek hai—is hafte ka iklauta Golden Cheat/Party Pass burn kar diya (0/"
                    + guardrail.getWeeklyCheatPassLimit() + " left)! Enjoy ₹" + ctx.cartTotalInr()
                    + " guilt-free, par Monday tak ab koi pass nahi bacha!";
            case "PASS_DENIED" -> "Nice try! Is hafte ka Golden Cheat/Party Pass already use ho chuka hai (0/"
                    + guardrail.getWeeklyCheatPassLimit() + " left). Monday reset ya 3 Walk-Out Resets tak checkout 45 min LOCKED!";
            default -> "Fact-check passed! 0 same-day conflicts, 0 junk/dessert padding, aur ₹" + ctx.cartTotalInr()
                    + " simple meal cap ke andar hai. Checkout 90 seconds ke liye UNLOCKED!";
        };
    }
}
