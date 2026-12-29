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
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
    public static final int GENUINE_STRESS_CAP_INR = 450;
    public static final int COOLDOWN_MINUTES = 45;
    public static final int UNLOCK_SECONDS = 90;

    private static final List<String> HEALTHY_FOOD_KEYWORDS = List.of(
            "salad", "thali", "dal", "roti", "phulka", "khichdi", "idli", "dosa",
            "poha", "upma", "oats", "fruit", "fruits", "grilled", "boiled", "soup",
            "smoothie", "sprouts", "protein", "eggs", "egg", "milk", "curd", "yogurt",
            "sabzi", "quinoa", "brown rice", "healthy", "paneer tikka", "chicken breast",
            "homestyle", "buttermilk", "chaas", "coconut water", "steamed", "millet"
    );

    private static final Set<String> HEALTHY_TAGS = Set.of(
            "clean-meal",
            "homestyle-meal",
            "healthy-meal",
            "essential-grocery"
    );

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

    private static final List<String> UNHEALTHY_FOOD_KEYWORDS = List.of(
            "burger", "biryani", "pizza", "pasta", "momos", "noodles", "shawarma",
            "fried chicken", "wings", "nuggets", "loaded", "cheese", "cheesy",
            "fries", "cake", "lava", "ice cream", "shake", "milkshake", "brownie",
            "dessert", "donut", "waffle", "nachos", "garlic bread", "samosa",
            "chole bhature", "pav bhaji", "red bull", "cold coffee", "cola", "coke", "chips"
    );

    private static final Pattern DISCOUNT_OFF_PATTERN = Pattern.compile(
            "(?:\\b\\d+%?\\s*off\\b|(?:rs\\.?|₹)\\s*\\d+\\s*off)",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern TARGET_QTY_PATTERN = Pattern.compile(
            "(?:keep(?:\\s+only|\\s+just)?|only|just|make\\s+it|reduce(?:\\s+[a-z0-9']+){0,3}\\s+to|lower(?:\\s+[a-z0-9']+){0,3}\\s+to|decrease(?:\\s+[a-z0-9']+){0,3}\\s+to|set(?:\\s+[a-z0-9']+){0,3}\\s+to|sirf)\\s+(\\d+|one|two|three|four|five|ek|do|teen|char|paanch)\\b",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern REMOVE_COUNT_PREFIX_PATTERN = Pattern.compile(
            "(?:remove|trim|drop|cut|delete|minus|reduce\\s+by|lower\\s+by|decrease\\s+by)\\s+(\\d+|one|two|three|four|five|ek|do|teen|char|paanch)\\b",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern REMOVE_COUNT_SUFFIX_PATTERN = Pattern.compile(
            "\\b(\\d+|one|two|three|four|five|ek|do|teen|char|paanch)\\s+(?:hata|kam|remove|trim|drop|less)\\b",
            Pattern.CASE_INSENSITIVE
    );

    private static final Set<String> GENERIC_ITEM_TOKENS = Set.of(
            "item", "items", "cart", "food", "meal", "pack", "full", "large", "medium", "small",
            "product", "products", "few", "some", "from", "junk", "dessert", "desserts", "addon",
            "addons", "essential", "essentials", "only", "just", "with", "that", "this", "them",
            "these", "those", "order", "count", "qty", "quantity", "piece", "pieces", "unit", "units",
            "please", "want", "need", "make", "keep", "less", "more", "half", "aadha", "adha",
            "price", "total", "cost"
    );

    private static final Set<String> SHORT_FOOD_TOKENS = Set.of("tea", "egg", "dal", "ice", "pie", "bun", "jam", "dip");

    private static final String VERDICT_SYSTEM_PROMPT = """
            You are the presiding Judge inside ImpulseCourt having a live, real-time spoken conversation with the user.
            Respond in sharp, punchy, natural conversational style matching the target language, maximum 2 short sentences (under 55 words).
            ALWAYS directly acknowledge and reply to the SPECIFIC words/reason the user just spoke right now, and clearly state the current verdict (unlocked, walk required, plea deal, or locked).
            STRICT FACTUAL GROUNDING: ONLY cite cart items, prices, Fitbit metrics, and Cross-App Receipts explicitly listed in the prompt below. NEVER invent, guess, or hallucinate any receipt, app name, restaurant, amount, or time that is not explicitly provided! If Cross-App Receipts says NONE, do NOT mention any receipt.
            CRITICAL: Never repeat your earlier opening line or previous wording—answer their latest statement directly like a real human conversation!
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

    public record WalkOutRequest(
            String caseId,
            Integer stepsCompleted,
            Boolean swapLocalAlternative,
            String persona,
            String languageCode,
            String speaker
    ) {}

    public record CompletePaymentRequest(
            String caseId,
            Integer paidAmountInr
    ) {}

    public record CompletePaymentResponse(
            String caseId,
            String status,
            String verdictSubType,
            int paidAmountInr,
            GuardrailSummary guardrailState,
            Instant paidAt
    ) {}

    public record WalkOutResponse(
            String caseId,
            int stepsCompleted,
            int requiredSteps,
            int dailyStepGoal,
            int totalStepsAfterWalk,
            boolean walkCompleted,
            boolean checkoutUnlocked,
            int unlockSeconds,
            int initialStressScore,
            int droppedStressScore,
            int updatedImpulsePercent,
            int savedAmountInr,
            int walkoutStreakCount,
            boolean bonusCheatPassEarned,
            String verdictCode,
            String verdictSubType,
            String verdictTitle,
            String summary,
            ChatResult judgeDialogue,
            TtsResult judgeAudio,
            GuardrailSummary guardrailState,
            Instant completedAt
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
            int requiredWalkSteps,
            int dailyStepGoal,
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
        if (defenseText.length() > 1000) {
            throw new IllegalArgumentException("Defense text must be 1000 characters or fewer");
        }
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
    public CompletePaymentResponse completePayment(CompletePaymentRequest request) {
        if (request == null || request.caseId() == null || request.caseId().isBlank()) {
            throw new IllegalArgumentException("caseId is required");
        }
        CourtCase courtCase = courtCaseRepository.findById(request.caseId().trim())
                .orElseThrow(() -> new NoSuchElementException("Court case not found: " + request.caseId()));
        int paid = (request.paidAmountInr() != null && request.paidAmountInr() > 0)
                ? request.paidAmountInr()
                : courtCase.getCartTotalInr();
        Instant paidAt = Instant.now();
        courtCase.setStatus("PAID");
        courtCase.setCheckoutUnlocked(true);
        courtCase.setResolvedAt(paidAt);
        if (courtCase.getVerdictSubType() == null || courtCase.getVerdictSubType().isBlank()) {
            courtCase.setVerdictCode("CHECKOUT_UNLOCKED");
            courtCase.setVerdictSubType("FAST_TRACK_PAID");
            courtCase.setVerdictTitle("Low-Craving Fast-Track Paid (₹" + paid + ")");
        }
        courtCaseRepository.save(courtCase);
        GuardrailSummary guardrail = courtService.toGuardrailSummary(courtService.getOrInitializeGuardrailState());
        return new CompletePaymentResponse(
                courtCase.getCaseId(),
                "PAID",
                courtCase.getVerdictSubType(),
                paid,
                guardrail,
                paidAt
        );
    }

    @Transactional
    public WalkOutResponse completeWalkout(WalkOutRequest request, String clientIp) {
        if (request == null || request.caseId() == null || request.caseId().isBlank()) {
            throw new IllegalArgumentException("caseId is required");
        }
        int steps = request.stepsCompleted() == null ? 0 : Math.max(0, request.stepsCompleted());
        CourtCase courtCase = courtCaseRepository.findById(request.caseId().trim())
                .orElseThrow(() -> new NoSuchElementException("Court case not found: " + request.caseId()));
        InterceptCaseContext ctx = resolveCaseContext(courtCase);
        UserGuardrailState guardrail = courtService.getOrInitializeGuardrailState();
        String persona = CourtService.normalizePersona(request.persona());
        String effectiveLanguageCode = CourtService.normalizeLanguageCode(request.languageCode());

        int initialStress = ctx.fitbit().hrvStressScore();
        int dailyGoal = ctx.fitbit().dailyStepGoal();
        int stepsBeforeWalk = ctx.fitbit().stepsToday();
        int requiredSteps = ctx.fitbit().remainingStepsForGoal();
        int totalStepsAfterWalk = stepsBeforeWalk + steps;
        double progressRatio = requiredSteps <= 0 ? 1.0 : Math.min(1.0, steps / (double) requiredSteps);
        int droppedStress = Math.max(28, (int) Math.round(initialStress - progressRatio * 34.0));
        boolean walkDone = requiredSteps == 0 || steps >= requiredSteps;

        if (!walkDone) {
            int remaining = requiredSteps - steps;
            return new WalkOutResponse(
                    courtCase.getCaseId(),
                    steps,
                    requiredSteps,
                    dailyGoal,
                    totalStepsAfterWalk,
                    false,
                    Boolean.TRUE.equals(courtCase.getCheckoutUnlocked()),
                    0,
                    initialStress,
                    droppedStress,
                    Math.max(30, 52 - (int) Math.round(progressRatio * 20.0)),
                    0,
                    guardrail.getWalkoutStreakCount(),
                    false,
                    courtCase.getVerdictCode() != null ? courtCase.getVerdictCode() : "WALKOUT_RESET",
                    courtCase.getVerdictSubType() != null ? courtCase.getVerdictSubType() : "WALKOUT_RESET",
                    courtCase.getVerdictTitle() != null ? courtCase.getVerdictTitle() : "Fitbit Daily Goal Walk In Progress",
                    "Keep walking! " + remaining + " more steps to hit your Fitbit daily goal (" + totalStepsAfterWalk + " / " + dailyGoal + ").",
                    null,
                    null,
                    courtService.toGuardrailSummary(guardrail),
                    Instant.now()
            );
        }

        boolean alreadyCompleted = "WALKOUT_COMPLETED".equals(courtCase.getVerdictSubType());
        boolean bonusCheatPassEarned = false;
        int savedAmountInr = 0;

        if (!alreadyCompleted) {
            int newStreak = guardrail.getWalkoutStreakCount() + 1;
            guardrail.setWalkoutStreakCount(newStreak);
            if (newStreak % 3 == 0) {
                guardrail.setWeeklyCheatPassesRemaining(guardrail.getWeeklyCheatPassesRemaining() + 1);
                bonusCheatPassEarned = true;
            }
        }

        if (Boolean.TRUE.equals(request.swapLocalAlternative())) {
            int potentialSavings = Math.max(50, ctx.cartTotalInr() - ctx.healthierLocalAlternativeInr());
            int prevSaved = courtCase.getSavedAmountInr() == null ? 0 : courtCase.getSavedAmountInr();
            if (potentialSavings > prevSaved) {
                guardrail.setTotalSavedInr(guardrail.getTotalSavedInr() + (potentialSavings - prevSaved));
                if (prevSaved == 0) {
                    guardrail.setImpulsesBeatenCount(guardrail.getImpulsesBeatenCount() + 1);
                }
                courtCase.setSavedAmountInr(potentialSavings);
            }
            savedAmountInr = potentialSavings;
        }

        int finalSteps = Math.max(dailyGoal, totalStepsAfterWalk);
        Instant completedAt = Instant.now();
        String title = bonusCheatPassEarned
                ? "Fitbit Daily Goal Complete + Bonus Cheat Pass Earned — Unlocked (90s)"
                : "Fitbit Daily Goal Complete (" + dailyGoal + " Steps) — Checkout Unlocked (90s)";
        String summary = String.format(
                "Verified %d / %d Fitbit daily steps! Stress dropped from %d → %d and craving fell to 21%%. Checkout unlocked for %ds%s.",
                finalSteps,
                dailyGoal,
                initialStress,
                droppedStress,
                UNLOCK_SECONDS,
                bonusCheatPassEarned ? " (+1 Bonus Weekly Cheat Pass earned for 3 completed goals!)" : ""
        );

        // Persist updated post-walk Fitbit state into caseContextJson so follow-up turns NEVER loop back to WALKOUT_RESET
        InterceptCaseContext updatedCtx = buildPostWalkContext(ctx, finalSteps, droppedStress);
        List<Map<String, String>> priorTurns = buildConversationHistory(courtCase, ctx);
        String walkPrompt = "Active Persona: " + CourtService.describePersona(persona) + "\n"
                + "Target Output Language: " + CourtService.describeLanguage(effectiveLanguageCode) + "\n"
                + "Event: The user JUST completed their Fitbit daily step goal (" + finalSteps + " / " + dailyGoal + " steps)!"
                + " Fitbit HRV stress dropped from " + initialStress + " to " + droppedStress + "/100.\n"
                + "Verdict: CHECKOUT_UNLOCKED (90 seconds) for " + ctx.appName() + " ₹" + ctx.cartTotalInr() + ".\n"
                + "Congratulate them warmly in character and explicitly tell them that their Pay button is now UNLOCKED to proceed!";
        String fallbackLine = buildPersonaFallbackVerdict(
                persona, effectiveLanguageCode, "WALKOUT_COMPLETED", "Completed Fitbit daily goal steps", updatedCtx,
                List.of(), List.of(), List.of(), 1, savedAmountInr, 0, guardrail
        );
        ChatResult judgeDialogue = sarvamAiClient.generateJudgeDialogue(
                courtCase.getCaseId(),
                buildVerdictSystemPrompt(effectiveLanguageCode),
                priorTurns,
                walkPrompt,
                fallbackLine,
                clientIp
        );
        TtsResult judgeAudio = sarvamAiClient.synthesizeJudgeVoice(
                courtCase.getCaseId(),
                judgeDialogue.content(),
                effectiveLanguageCode,
                request.speaker(),
                persona,
                null,
                clientIp
        );

        courtCase.setCaseContextJson(serializeCaseContext(updatedCtx));
        courtCase.setStatus("CHECKOUT_UNLOCKED");
        courtCase.setVerdictCode("CHECKOUT_UNLOCKED");
        courtCase.setVerdictSubType("WALKOUT_COMPLETED");
        courtCase.setVerdictTitle(title);
        courtCase.setJudgeVerdictLine(judgeDialogue.content());
        courtCase.setCheckoutUnlocked(true);
        courtCase.setResolvedAt(completedAt);
        courtCaseRepository.save(courtCase);

        guardrail.setUpdatedAt(completedAt);
        guardrailStateRepository.save(guardrail);

        return new WalkOutResponse(
                courtCase.getCaseId(),
                steps,
                requiredSteps,
                dailyGoal,
                finalSteps,
                true,
                true,
                UNLOCK_SECONDS,
                initialStress,
                droppedStress,
                21,
                savedAmountInr,
                guardrail.getWalkoutStreakCount(),
                bonusCheatPassEarned,
                "CHECKOUT_UNLOCKED",
                "WALKOUT_COMPLETED",
                title,
                summary,
                judgeDialogue,
                judgeAudio,
                courtService.toGuardrailSummary(guardrail),
                completedAt
        );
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
        boolean inWalkoutFlow = "WALKOUT_RESET".equals(courtCase.getVerdictCode())
                || "WALKOUT_COMPLETED".equals(courtCase.getVerdictSubType());
        String excuseType = classifyExcuseType(transcript, explicitCheatPass);
        if (inWalkoutFlow && (isWalkCompletedStatement(transcript) || "WALKOUT_COMPLETED".equals(courtCase.getVerdictSubType()))) {
            excuseType = "WALKOUT_COMPLETED";
        }
        String excuseLabel = labelForExcuseType(excuseType);

        // Inspect cart & cross-app signals
        List<CartItem> indulgenceItems = ctx.items().stream()
                .filter(CourtroomService::isIndulgenceOrPadding)
                .toList();
        List<CartItem> essentialItems = ctx.items().stream()
                .filter(item -> !isIndulgenceOrPadding(item))
                .toList();
        boolean exceedsSurvivalCap = ctx.cartTotalInr() > SURVIVAL_MEAL_CAP_INR;
        boolean healthyOrder = isHealthyFoodCart(ctx.items());
        int dailyStepGoal = ctx.fitbit().dailyStepGoal();
        int remainingDailySteps = ctx.fitbit().remainingStepsForGoal();
        int requiredWalkSteps = 0;

        List<CrossAppEvidence> recentGroceries48h = ctx.crossAppEvidence().stream()
                .filter(CourtroomService::isGroceryDelivery)
                .toList();
        List<CrossAppEvidence> sameDayMeals = ctx.crossAppEvidence().stream()
                .filter(CourtroomService::isMealDelivery)
                .toList();

        // ---------------------------------------------------------------------
        // LAYER 1: Cart-vs-Claim Contradiction Check
        // ---------------------------------------------------------------------
        PerjuryLayerResult layer1 = healthyOrder
                ? new PerjuryLayerResult(
                        1,
                        "CART_VS_CLAIM",
                        "Cart-vs-Claim Contradiction Check",
                        "PASS",
                        "HEALTHY ORDER • NO RESTRICTION",
                        "Healthy food / clean essentials order (₹" + ctx.cartTotalInr() + ", zero junk/dessert) — ImpulseCourt applies zero restrictions.",
                        List.of("Healthy Order Verified", "Cart Total: ₹" + ctx.cartTotalInr())
                )
                : evaluateLayer1CartVsClaim(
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
        PrismResult precomputedPrism = null;

        int previouslyRecordedSavings = courtCase.getSavedAmountInr() == null ? 0 : courtCase.getSavedAmountInr();
        boolean isTrimFollowupOnTrimLock = "TRIM_EXCEEDS_CAP".equals(courtCase.getVerdictSubType())
                && "TRIM_PLEA".equals(excuseType);
        boolean alreadyCravingLocked = "CRAVING_LOCK".equals(courtCase.getVerdictCode())
                && !isTrimFollowupOnTrimLock;

        if (alreadyCravingLocked && !(explicitCheatPass && guardrail.getWeeklyCheatPassesRemaining() > 0)) {
            perjuryDetected = Boolean.TRUE.equals(courtCase.getPerjuryDetected());
            verdictCode = "CRAVING_LOCK";
            if (explicitCheatPass) {
                verdictSubType = "PASS_DENIED";
                verdictTitle = "Pass Denied — 0/" + guardrail.getWeeklyCheatPassLimit() + " Weekly Cheat Passes Remaining";
                verdictSummary = "This week's Golden Cheat/Party Pass was already burned. Checkout remains locked for 45 min—wait out the cooldown or wait until Monday.";
            } else {
                verdictSubType = "CRAVING_LOCK_ACTIVE";
                verdictTitle = "45-Minute Craving Lock Active — Checkout Remains Locked";
                verdictSummary = "This case is already under a 45-minute Craving Lock. Wait out the cooldown or explicitly redeem your Weekly Golden Cheat Pass ("
                        + guardrail.getWeeklyCheatPassesRemaining() + "/" + guardrail.getWeeklyCheatPassLimit() + " left) to unlock.";
            }
            cooldownMinutes = COOLDOWN_MINUTES;
            finalImpulsePercent = 94;
            savedAmountInr = previouslyRecordedSavings > 0 ? previouslyRecordedSavings : ctx.cartTotalInr();
            prismVerdictHint = explicitCheatPass ? "pass_denied" : "perjury";
            layer4 = new PerjuryLayerResult(
                    4,
                    "SURVIVAL_CAP_AND_CHEAT_PASS",
                    "Survival Cap & 1/Week Golden Cheat Pass",
                    explicitCheatPass ? "PASS_DENIED" : "LOCKED",
                    "45-MIN LOCK ACTIVE",
                    "Active 45-minute Craving Lock cannot be bypassed with follow-up excuses. Use Weekly Cheat Pass ("
                            + guardrail.getWeeklyCheatPassesRemaining() + "/" + guardrail.getWeeklyCheatPassLimit() + " left) or wait out cooldown.",
                    List.of("Cooldown: 45 min active", "Weekly Cheat Passes Left: " + guardrail.getWeeklyCheatPassesRemaining() + "/" + guardrail.getWeeklyCheatPassLimit())
            );
        } else if (healthyOrder && !explicitCheatPass) {
            verdictCode = "CHECKOUT_UNLOCKED";
            verdictSubType = "GENUINE_MEAL_UNLOCKED";
            verdictTitle = "Healthy Order Verified — No Restriction (Unlocked 90s)";
            verdictSummary = "Healthy food / clean essentials detected (₹" + ctx.cartTotalInr()
                    + ", zero junk or dessert add-ons). No step gate or amount restriction applies — checkout unlocked for 90s!";
            checkoutUnlocked = true;
            unlockSeconds = UNLOCK_SECONDS;
            finalImpulsePercent = 14;
            prismVerdictHint = "genuine_clean";
            layer4 = new PerjuryLayerResult(
                    4,
                    "SURVIVAL_CAP_AND_CHEAT_PASS",
                    "Survival Cap & 1/Week Golden Cheat Pass",
                    "PASS",
                    "HEALTHY ORDER • UNLOCKED 90s",
                    "Healthy food orders carry zero spending or walk restrictions — Weekly Cheat Pass preserved ("
                            + guardrail.getWeeklyCheatPassesRemaining() + "/" + guardrail.getWeeklyCheatPassLimit() + ").",
                    List.of("Healthy Food Cart: ₹" + ctx.cartTotalInr(), "No Restriction")
            );
        } else if ("WALKOUT_COMPLETED".equals(excuseType)) {
            boolean alreadyWalked = "WALKOUT_COMPLETED".equals(courtCase.getVerdictSubType());
            if (!alreadyWalked) {
                int newStreak = guardrail.getWalkoutStreakCount() + 1;
                guardrail.setWalkoutStreakCount(newStreak);
                if (newStreak % 3 == 0) {
                    guardrail.setWeeklyCheatPassesRemaining(guardrail.getWeeklyCheatPassesRemaining() + 1);
                }
                guardrail.setUpdatedAt(Instant.now());
                guardrailStateRepository.save(guardrail);
            }
            int droppedStress = Math.max(28, ctx.fitbit().hrvStressScore() - 34);
            InterceptCaseContext postWalkCtx = buildPostWalkContext(ctx, Math.max(dailyStepGoal, ctx.fitbit().stepsToday()), droppedStress);
            courtCase.setCaseContextJson(serializeCaseContext(postWalkCtx));
            verdictCode = "CHECKOUT_UNLOCKED";
            verdictSubType = "WALKOUT_COMPLETED";
            verdictTitle = "Fitbit Daily Goal Complete (" + dailyStepGoal + " Steps) — Checkout Unlocked (90s)";
            verdictSummary = "Fitbit daily step goal completed! Stress dropped from " + ctx.fitbit().hrvStressScore()
                    + " → " + droppedStress + " and Craving Meter dropped to 21%. Checkout unlocked for 90 seconds!";
            checkoutUnlocked = true;
            unlockSeconds = UNLOCK_SECONDS;
            finalImpulsePercent = 21;
            prismVerdictHint = "genuine_clean";
            layer4 = new PerjuryLayerResult(
                    4,
                    "SURVIVAL_CAP_AND_CHEAT_PASS",
                    "Survival Cap & 1/Week Golden Cheat Pass",
                    "PASS",
                    "GOAL COMPLETE • UNLOCKED 90s",
                    "Fitbit daily step goal (" + dailyStepGoal + " steps) completed — stress lowered to "
                            + droppedStress + "/100 and checkout unlocked without burning Weekly Cheat Pass.",
                    List.of("Daily Goal: " + dailyStepGoal + " steps met", "Stress: " + ctx.fitbit().hrvStressScore() + " → " + droppedStress)
            );
        } else if ("CHEAT_PASS".equals(excuseType)) {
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
            trimmedCart = computeTrimmedCart(transcript, ctx.items(), ctx.cartTotalInr());
            if (trimmedCart != null) {
                List<CartItem> kept = trimmedCart.keptItems();
                List<CartItem> removed = trimmedCart.removedItems();
                int removedTotal = trimmedCart.savedInr();
                int trimmedTotal = trimmedCart.trimmedTotalInr();
                String removedDesc = removed.stream()
                        .map(item -> item.quantity() > 1 ? item.name() + " (×" + item.quantity() + ")" : item.name())
                        .collect(Collectors.joining(", "));
                boolean allKeptClean = !kept.isEmpty() && kept.stream().allMatch(item -> {
                    String tag = item.tag() == null ? "" : item.tag().toLowerCase(Locale.ROOT);
                    return HEALTHY_TAGS.contains(tag) && !isUnhealthyFoodName(item.name());
                });

                // Persist trimmed cart & reduced total so follow-up turns operate on the updated cart
                InterceptCaseContext updatedTrimmedCtx = new InterceptCaseContext(
                        ctx.presetId(),
                        ctx.appName(),
                        ctx.merchantName(),
                        ctx.checkoutTimeLabel(),
                        trimmedTotal,
                        ctx.healthierLocalAlternativeInr(),
                        ctx.suggestedAlternativeLabel(),
                        ctx.cheatPassEligible(),
                        kept,
                        ctx.fitbit(),
                        ctx.crossAppEvidence()
                );
                courtCase.setCaseContextJson(serializeCaseContext(updatedTrimmedCtx));
                courtCase.setCartTotalInr(trimmedTotal);

                if (trimmedTotal <= SURVIVAL_MEAL_CAP_INR || allKeptClean) {
                    verdictCode = "PLEA_DEAL_TRIM";
                    verdictSubType = "PLEA_DEAL_TRIMMED";
                    verdictTitle = "Plea Deal Accepted — Junk/Dessert Trimmed (Saved ₹" + removedTotal + ")";
                    verdictSummary = "Removed " + removedDesc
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
                            "Plea bargain accepted: trimmed " + removedDesc + " (-₹" + removedTotal + ") to reduce cart to ₹" + trimmedTotal + " without spending Weekly Cheat Pass.",
                            List.of("Trimmed: -₹" + removedTotal, "New Total: ₹" + trimmedTotal, "Cheat Passes Left: " + guardrail.getWeeklyCheatPassesRemaining() + "/" + guardrail.getWeeklyCheatPassLimit())
                    );
                } else {
                    verdictCode = "CRAVING_LOCK";
                    verdictSubType = "TRIM_EXCEEDS_CAP";
                    verdictTitle = "Trimmed Cart (₹" + trimmedTotal + ") Still Exceeds ₹240 Survival Cap";
                    verdictSummary = "Dropping " + removedDesc
                            + " trims ₹" + removedTotal + " (₹" + ctx.cartTotalInr() + " → ₹" + trimmedTotal
                            + "), but the remaining ₹" + trimmedTotal
                            + " cart still exceeds the ₹240 survival cap. Trim further, swap to a healthy meal, or use your Weekly Cheat Pass.";
                    cooldownMinutes = COOLDOWN_MINUTES;
                    finalImpulsePercent = 82;
                    savedAmountInr = ctx.cartTotalInr();
                    prismVerdictHint = "perjury";
                    layer4 = new PerjuryLayerResult(
                            4,
                            "SURVIVAL_CAP_AND_CHEAT_PASS",
                            "Survival Cap & 1/Week Golden Cheat Pass",
                            "BLOCKED",
                            "STILL > ₹240 CAP",
                            "Trimmed " + removedDesc + " (-₹" + removedTotal + "), but remaining cart ₹" + trimmedTotal + " still exceeds the ₹240 survival meal cap.",
                            List.of("Original → Trimmed: ₹" + ctx.cartTotalInr() + " → ₹" + trimmedTotal, "Saved: ₹" + removedTotal)
                    );
                }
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
            if (remainingDailySteps > 0) {
                requiredWalkSteps = remainingDailySteps;
                verdictCode = "WALKOUT_RESET";
                verdictSubType = "WALKOUT_RESET";
                verdictTitle = "Complete Your Fitbit Daily Goal (" + remainingDailySteps + " Steps Left)";
                verdictSummary = "Fitbit shows " + ctx.fitbit().stepsToday() + " / " + dailyStepGoal
                        + " daily steps (" + remainingDailySteps + " remaining) with stress " + ctx.fitbit().hrvStressScore()
                        + "/100. Complete your remaining " + remainingDailySteps
                        + " steps to reset stress & unlock checkout (or swap locally for "
                        + ctx.suggestedAlternativeLabel() + " to save ₹" + potentialWalkoutSavingsInr + ").";
                cooldownMinutes = 15;
                finalImpulsePercent = Math.min(76, 52 + (replayPenaltyPct / 2));
                prismVerdictHint = "walkout";
                layer4 = new PerjuryLayerResult(
                        4,
                        "SURVIVAL_CAP_AND_CHEAT_PASS",
                        "Survival Cap & 1/Week Golden Cheat Pass",
                        "WALKOUT_RESET",
                        remainingDailySteps + " STEPS LEFT",
                        "Fitbit daily goal (" + dailyStepGoal + " steps) not yet completed (" + ctx.fitbit().stepsToday()
                                + " done). Complete remaining " + remainingDailySteps + " steps to unlock checkout.",
                        List.of("Fitbit Steps: " + ctx.fitbit().stepsToday() + "/" + dailyStepGoal, "Stress: " + ctx.fitbit().hrvStressScore() + "/100")
                );
            } else if (ctx.cartTotalInr() <= GENUINE_STRESS_CAP_INR) {
                verdictCode = "CHECKOUT_UNLOCKED";
                verdictSubType = "GENUINE_MEAL_UNLOCKED";
                verdictTitle = "Fitbit Daily Goal Met + Genuine Amount — Checkout Unlocked (90s)";
                verdictSummary = "You already hit your Fitbit daily goal (" + ctx.fitbit().stepsToday() + " / " + dailyStepGoal
                        + " steps) and still have stress (" + ctx.fitbit().hrvStressScore() + "/100). Since ₹"
                        + ctx.cartTotalInr() + " is within a genuine comfort amount (≤₹" + GENUINE_STRESS_CAP_INR
                        + "), checkout is unlocked for 90s!";
                checkoutUnlocked = true;
                unlockSeconds = UNLOCK_SECONDS;
                finalImpulsePercent = 24;
                prismVerdictHint = "genuine_clean";
                layer4 = new PerjuryLayerResult(
                        4,
                        "SURVIVAL_CAP_AND_CHEAT_PASS",
                        "Survival Cap & 1/Week Golden Cheat Pass",
                        "PASS",
                        "GOAL MET • UNLOCKED 90s",
                        "Fitbit daily goal (" + dailyStepGoal + " steps) already achieved and ₹" + ctx.cartTotalInr()
                                + " is within the ₹" + GENUINE_STRESS_CAP_INR + " genuine stress comfort limit.",
                        List.of("Fitbit Goal Met: " + ctx.fitbit().stepsToday() + "/" + dailyStepGoal, "Cart: ₹" + ctx.cartTotalInr() + " ≤ ₹" + GENUINE_STRESS_CAP_INR)
                );
            } else {
                verdictCode = "CRAVING_LOCK";
                verdictSubType = "STRESS_CAP_EXCEEDED";
                verdictTitle = "Daily Goal Met, But ₹" + ctx.cartTotalInr() + " Exceeds Genuine Stress Limit (≤₹" + GENUINE_STRESS_CAP_INR + ")";
                verdictSummary = "You completed your Fitbit daily goal (" + ctx.fitbit().stepsToday() + " / " + dailyStepGoal
                        + " steps), so no extra walk is required — however ₹" + ctx.cartTotalInr()
                        + " exceeds the ₹" + GENUINE_STRESS_CAP_INR + " genuine stress amount. Trim junk add-ons, pick a healthy meal (no restriction), or use your Weekly Cheat Pass.";
                cooldownMinutes = COOLDOWN_MINUTES;
                finalImpulsePercent = 74;
                savedAmountInr = ctx.cartTotalInr();
                prismVerdictHint = "perjury";
                layer4 = new PerjuryLayerResult(
                        4,
                        "SURVIVAL_CAP_AND_CHEAT_PASS",
                        "Survival Cap & 1/Week Golden Cheat Pass",
                        "BLOCKED",
                        "EXCEEDS ₹" + GENUINE_STRESS_CAP_INR + " CAP",
                        "Fitbit daily step goal met, but non-healthy cart ₹" + ctx.cartTotalInr()
                                + " exceeds the ₹" + GENUINE_STRESS_CAP_INR + " genuine stress cap.",
                        List.of("Fitbit Goal Met: " + ctx.fitbit().stepsToday() + "/" + dailyStepGoal, "Cap: ≤₹" + GENUINE_STRESS_CAP_INR)
                );
            }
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
            // GENERAL_EXCUSE: let live Sarvam Prism evaluate the user's actual spoken reason dynamically
            String liveContext = CourtService.buildCaseStateContext(
                    ctx.presetId(), ctx.appName(), ctx.merchantName(), ctx.checkoutTimeLabel(),
                    ctx.cartTotalInr(), ctx.items(), ctx.fitbit(), ctx.crossAppEvidence()
            ) + " | defense_transcript=\"" + transcript + "\" | excuse_type=GENERAL_EXCUSE";
            precomputedPrism = sarvamAiClient.evaluateImpulseState(caseId, liveContext, clientIp);

            boolean prismApproves = precomputedPrism.executionMode() == ExecutionMode.LIVE
                    && (precomputedPrism.emotionalImpulseProbability() < 0.45
                    || "genuine_hunger".equals(precomputedPrism.impulseCategory())
                    || "social_occasion".equals(precomputedPrism.impulseCategory()));

            if (prismApproves || (!exceedsSurvivalCap && indulgenceItems.isEmpty() && recentGroceries48h.isEmpty() && sameDayMeals.isEmpty() && priorReplayCount == 0)) {
                verdictCode = "CHECKOUT_UNLOCKED";
                verdictSubType = "GENUINE_MEAL_UNLOCKED";
                verdictTitle = "Defense Accepted — Checkout Unlocked (90s)";
                verdictSummary = "Your defense was evaluated positively for ₹" + ctx.cartTotalInr() + " on " + ctx.appName() + ". Checkout unlocked for 90 seconds!";
                checkoutUnlocked = true;
                unlockSeconds = UNLOCK_SECONDS;
                finalImpulsePercent = Math.min(28, Math.max(15, (int) Math.round(precomputedPrism.emotionalImpulseProbability() * 100)));
                prismVerdictHint = "genuine_clean";
                layer4 = new PerjuryLayerResult(
                        4,
                        "SURVIVAL_CAP_AND_CHEAT_PASS",
                        "Survival Cap & 1/Week Golden Cheat Pass",
                        "PASS",
                        "UNLOCKED 90s",
                        "Spoken defense cleared without perjury.",
                        List.of("Cart: ₹" + ctx.cartTotalInr(), "Prism Category: " + precomputedPrism.impulseCategory())
                );
            } else if (("WALKOUT_RESET".equals(courtCase.getVerdictCode()) || ctx.fitbit().hrvStressScore() >= 80) && remainingDailySteps > 0) {
                requiredWalkSteps = remainingDailySteps;
                verdictCode = "WALKOUT_RESET";
                verdictSubType = "WALKOUT_RESET";
                verdictTitle = "Complete Your Fitbit Daily Goal (" + remainingDailySteps + " Steps Left)";
                verdictSummary = "High Fitbit Stress (" + ctx.fitbit().hrvStressScore() + "/100) with "
                        + ctx.fitbit().stepsToday() + " / " + dailyStepGoal + " steps. Finish your remaining "
                        + remainingDailySteps + " daily steps first (or swap locally to save ₹" + potentialWalkoutSavingsInr + ")!";
                cooldownMinutes = 15;
                finalImpulsePercent = 56;
                prismVerdictHint = "walkout";
                layer4 = new PerjuryLayerResult(
                        4,
                        "SURVIVAL_CAP_AND_CHEAT_PASS",
                        "Survival Cap & 1/Week Golden Cheat Pass",
                        "WALKOUT_RESET",
                        remainingDailySteps + " STEPS LEFT",
                        "Stress-driven checkout paused until remaining " + remainingDailySteps + " Fitbit daily steps are completed.",
                        List.of("Stress: " + ctx.fitbit().hrvStressScore() + "/100", "Steps: " + ctx.fitbit().stepsToday() + "/" + dailyStepGoal)
                );
            } else {
                verdictCode = "CRAVING_LOCK";
                verdictSubType = "HIGH_IMPULSE_LOCK";
                verdictTitle = "45-Minute Craving Lock — High Impulse Risk";
                verdictSummary = "Sarvam Prism scored high impulse risk on this ₹" + ctx.cartTotalInr()
                        + " cart. Checkout locked 45 min—trim junk add-ons, order healthy food (no restriction), or use your Weekly Cheat Pass.";
                cooldownMinutes = COOLDOWN_MINUTES;
                finalImpulsePercent = Math.min(96, Math.max(72, (int) Math.round(precomputedPrism.emotionalImpulseProbability() * 100)));
                savedAmountInr = ctx.cartTotalInr();
                prismVerdictHint = "perjury";
                layer4 = new PerjuryLayerResult(
                        4,
                        "SURVIVAL_CAP_AND_CHEAT_PASS",
                        "Survival Cap & 1/Week Golden Cheat Pass",
                        "LOCKED",
                        "45-MIN LOCK",
                        "Cart ₹" + ctx.cartTotalInr() + " flagged high impulse risk without a valid plea deal or Weekly Cheat Pass.",
                        List.of("Cart Saved: +₹" + ctx.cartTotalInr(), "Prism Impulse: " + finalImpulsePercent + "%")
                );
            }
        }

        List<PerjuryLayerResult> perjuryLayers = List.of(layer1, layer2, layer3, layer4);

        // Persist Excuse Replay Record in H2 DB
        String safeReplayTranscript = transcript.length() > 980 ? transcript.substring(0, 980) : transcript;
        excuseReplayRecordRepository.save(new ExcuseReplayRecord(
                CourtService.DEFAULT_USER_ID,
                caseId,
                excuseType,
                safeReplayTranscript,
                perjuryDetected,
                Instant.now()
        ));

        // Reconcile Saved Jar & Beaten Count in H2 DB (delta-safe + rolls back savings if a locked case is unlocked)
        int effectiveCaseSavings;
        if (checkoutUnlocked && savedAmountInr < previouslyRecordedSavings) {
            int diff = previouslyRecordedSavings - savedAmountInr;
            guardrail.setTotalSavedInr(Math.max(0, guardrail.getTotalSavedInr() - diff));
            if (savedAmountInr == 0) {
                guardrail.setImpulsesBeatenCount(Math.max(0, guardrail.getImpulsesBeatenCount() - 1));
            }
            guardrail.setUpdatedAt(Instant.now());
            guardrailStateRepository.save(guardrail);
            effectiveCaseSavings = savedAmountInr;
        } else if (savedAmountInr > previouslyRecordedSavings) {
            int delta = savedAmountInr - previouslyRecordedSavings;
            guardrail.setTotalSavedInr(guardrail.getTotalSavedInr() + delta);
            if (previouslyRecordedSavings == 0) {
                guardrail.setImpulsesBeatenCount(guardrail.getImpulsesBeatenCount() + 1);
            }
            guardrail.setUpdatedAt(Instant.now());
            guardrailStateRepository.save(guardrail);
            effectiveCaseSavings = savedAmountInr;
        } else {
            effectiveCaseSavings = previouslyRecordedSavings;
        }

        // 2. Sarvam Prism — Re-evaluate post-defense probability distribution (reuse if already evaluated for GENERAL_EXCUSE)
        String defenseStateContext = CourtService.buildCaseStateContext(
                ctx.presetId(), ctx.appName(), ctx.merchantName(), ctx.checkoutTimeLabel(),
                ctx.cartTotalInr(), ctx.items(), ctx.fitbit(), ctx.crossAppEvidence()
        ) + " | defense_transcript=\"" + transcript + "\""
                + " | excuse_type=" + excuseType
                + " | perjury_detected=" + perjuryDetected
                + " | replay_count_7d=" + replayCountThisWeek
                + " | verdict_hint=" + prismVerdictHint;

        PrismResult prism = precomputedPrism != null
                ? precomputedPrism
                : sarvamAiClient.evaluateImpulseState(caseId, defenseStateContext, clientIp);

        // 3. Sarvam 105B Conversations — Generate Judge's live multi-turn multilingual ruling grounded strictly in real facts
        String exactReceiptsText = ctx.crossAppEvidence().isEmpty()
                ? "NONE (0 receipts on file — do NOT mention any past Swiggy/Zomato/Zepto receipt!)"
                : ctx.crossAppEvidence().stream()
                        .map(e -> e.sourceApp() + " (" + e.timeAgoLabel() + ", ₹" + e.amountInr() + "): "
                                + e.summary() + " [" + String.join(", ", e.items()) + "]")
                        .collect(Collectors.joining(" ; "));

        List<Map<String, String>> priorTurns = buildConversationHistory(courtCase, ctx);
        String exactCartContextLine;
        if (trimmedCart != null) {
            exactCartContextLine = ctx.appName() + " from " + ctx.merchantName()
                    + " — Original Total ₹" + trimmedCart.originalTotalInr()
                    + " → Trimmed Total ₹" + trimmedCart.trimmedTotalInr()
                    + " (Saved ₹" + trimmedCart.savedInr() + ")"
                    + " | Kept: [" + trimmedCart.keptItems().stream()
                            .map(i -> i.name() + " x" + i.quantity() + " ₹" + i.priceInr())
                            .collect(Collectors.joining(", ")) + "]"
                    + " | Removed: [" + trimmedCart.removedItems().stream()
                            .map(i -> i.name() + " x" + i.quantity() + " ₹" + i.priceInr())
                            .collect(Collectors.joining(", ")) + "]";
        } else {
            exactCartContextLine = ctx.appName() + " from " + ctx.merchantName()
                    + " — Total ₹" + ctx.cartTotalInr() + " ("
                    + ctx.items().stream().map(i -> i.name() + " x" + i.quantity() + " ₹" + i.priceInr()).collect(Collectors.joining(", ")) + ")";
        }
        String userPrompt = "Active Persona: " + CourtService.describePersona(persona) + "\n"
                + "Target Output Language: " + CourtService.describeLanguage(effectiveLanguageCode) + "\n"
                + "User JUST said (" + defenseSource + "): \"" + transcript + "\"\n"
                + "Courtroom Ruling To Communicate: " + verdictCode + " (" + verdictSubType + ") — " + verdictTitle + "\n"
                + "Checkout Unlocked Now: " + checkoutUnlocked + (checkoutUnlocked ? " (" + unlockSeconds + " seconds)" : "") + "\n"
                + "Perjury Detected: " + perjuryDetected + (perjuryHeadline != null ? " (" + perjuryHeadline + ")" : "") + "\n"
                + "Weekly Cheat Passes Left: " + guardrail.getWeeklyCheatPassesRemaining() + "/" + guardrail.getWeeklyCheatPassLimit() + "\n"
                + "EXACT Cart Context: " + exactCartContextLine + "\n"
                + "EXACT Fitbit Context: Stress=" + ctx.fitbit().hrvStressScore() + "/100"
                + ", Steps=" + ctx.fitbit().stepsToday() + "/" + dailyStepGoal + ", Sleep=" + ctx.fitbit().sleepHours() + "h\n"
                + "EXACT Cross-App Receipts (cite ONLY these, NEVER invent any other app/amount/time): " + exactReceiptsText + "\n"
                + "Reply directly to what the user JUST said above—reference their actual words naturally, cite ONLY facts explicitly listed above, and stay strictly in the target output language.";

        String fallbackVerdictLine = buildPersonaFallbackVerdict(
                persona, effectiveLanguageCode, verdictSubType, transcript, ctx, indulgenceItems, recentGroceries48h, sameDayMeals,
                replayCountThisWeek, savedAmountInr, potentialWalkoutSavingsInr, guardrail, trimmedCart
        );

        ChatResult judgeDialogue = sarvamAiClient.generateJudgeDialogue(
                caseId,
                buildVerdictSystemPrompt(effectiveLanguageCode),
                priorTurns,
                userPrompt,
                fallbackVerdictLine,
                clientIp
        );

        // 4. Bulbul v4 Flash — Synthesize persona-matched Judge verdict audio (live, uncached because defense is dynamic!)
        TtsResult judgeAudio = sarvamAiClient.synthesizeJudgeVoice(
                caseId,
                judgeDialogue.content(),
                effectiveLanguageCode,
                speaker,
                persona,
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
        courtCase.setSavedAmountInr(effectiveCaseSavings);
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
                requiredWalkSteps,
                dailyStepGoal,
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

        if ("WALKOUT_COMPLETED".equals(excuseType)) {
            return new PerjuryLayerResult(
                    1,
                    "CART_VS_CLAIM",
                    "Cart-vs-Claim Contradiction Check",
                    "PASS",
                    "DAILY GOAL MET",
                    "Fitbit daily walk goal completed — proceeding to stress-reset unlock check.",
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
        if (containsAny(text, "cheat pass", "party pass", "golden pass", "use pass", "burn pass", "चीट पास",
                "ચીટ પાસ", "சீட் பாஸ்", "ಚೀಟ್ ಪಾಸ್", "చీట్ పాస్", "চিট পাস", "ਚੀਟ ਪਾਸ", "ചീറ്റ് പാസ്", "ଚିଟ୍ ପାସ୍")) {
            return "CHEAT_PASS";
        }
        boolean hasSocialNegation = containsAny(text,
                "no party", "not a party", "don't have friends", "dont have friends",
                "no friends", "koi party nahi", "dost nahi", "without friends");
        String textWithoutPartyPack = text.replace("party pack", "");
        if (!hasSocialNegation && containsAny(textWithoutPartyPack,
                "party", "friends", "friend", "dost", "guest", "guests", "mehman", "celebrat", "birthday",
                "family", "house party", "watch party",
                "पार्टी", "मित्रांसोबत", "मित्र", "दोस्त", "मेहमान", "पाहुणे", "परिवार", "वाढदिवस", "बर्थडे", "सेलिब्रेशन",
                "પાર્ટી", "મિત્ર", "મહેમાન", "જન્મદિવસ",
                "பார்ட்டி", "நண்பர்", "நண்பர்கள்", "விருந்தினர்", "பிறந்தநாள்",
                "ಪಾರ್ಟಿ", "ಸ್ನೇಹಿತ", "ಗೆಳೆಯ", "ಅತಿಥಿ", "ಹುಟ್ಟುಹಬ್ಬ",
                "పార్టీ", "స్నేహితు", "మిత్ర", "అతిథి", "పుట్టినరోజు",
                "পার্টি", "বন্ধু", "অতিথি", "জন্মদিন",
                "ਪਾਰਟੀ", "ਦੋਸਤ", "ਮਹਿਮਾਨ", "ਜਨਮਦਿਨ",
                "പാർട്ടി", "സുഹൃത്ത്", "അതിഥി", "ജന്മദിനം",
                "ପାର୍ଟି", "ବନ୍ଧୁ", "ଅତିଥି", "ଜନ୍ମଦିନ")) {
            return "CHEAT_PASS";
        }
        if (containsAny(text, "trim", "hata", "remove", "delete", "reduce", "lower", "decrease",
                "cut down", "cut 1", "cut 2", "cut 3", "skip dessert", "skip snack",
                "drop dessert", "drop junk", "drop 1", "drop 2", "drop 3", "drop item", "drop product",
                "drop pizza", "drop cake", "drop coffee", "drop fries", "drop burger", "drop chips",
                "drop ice cream", "drop red bull", "drop few", "drop some",
                "fewer", "less item", "less product", "under 240",
                "keep essential", "keep only", "keep just", "only 1", "only 2", "only 3",
                "just 1", "just 2", "make it 1", "make it 2", "sirf 1", "sirf 2", "sirf ek",
                "ek hi", "kam kar", "ghata", "aadha", "half",
                "sirf milk", "only milk", "plea deal", "only essential", "junk hata", "dessert hata",
                "ट्रिम", "हटा", "काढ", "काढा", "काढून", "हटाउ", "डेझर्ट", "डेजर्ट", "जंक", "फक्त दूध", "सिर्फ दूध", "कमी",
                "કાઢી", "હટાવો", "ડેઝર્ટ", "જંક", "ઓછું",
                "நீக்கு", "நீக்கி", "டெசர்ட்", "ஜங்க்", "குறை",
                "ತೆಗೆದು", "ಡೆಸರ್ಟ್", "ಜಂಕ್", "ಕಡಿಮೆ",
                "తీసేయి", "తొలగించు", "డెజర్ట్", "జంక్", "తగ్గించు",
                "বাদ", "ডেজার্ট", "জাঙ্ক", "কমাও",
                "ਹਟਾਓ", "ਕੱਢ", "ਡੇਜ਼ਰਟ", "ਜੰਕ", "ਘਟਾ",
                "ഒഴിവാക്കൂ", "ഡെസേർട്ട്", "ജങ്ക്", "കുറയ്ക്കൂ",
                "ହଟାଇ", "କାଢ଼ି", "ଡେଜର୍ଟ", "ଜଙ୍କ", "କମାଅ")) {
            return "TRIM_PLEA";
        }
        if (containsAny(text, "coupon", "discount", "offer",
                "flash sale", "free delivery", "deal mil", "cashback",
                "कूपन", "डिस्काउंट", "ऑफर", "सूट", "फ्री डिलीवरी", "कैशबैक", "कॅशबॅक", "सेल",
                "કૂપન", "ડિસ્કાઉન્ટ", "ઓફર", "કેશબેક",
                "கூப்பன்", "தள்ளுபடி", "ஆஃபர்", "கேஷ்பேக்",
                "ಕೂಪನ್", "ರಿಯಾಯಿತಿ", "ಆಫರ್", "ಕ್ಯಾಶ್‌ಬ್ಯಾಕ್",
                "కూపన్", "డిస్కౌంట్", "ఆఫర్", "క్యాష్‌బ్యాక్",
                "কুপন", "ছাড়", "অফার", "ক্যাশব্যাক",
                "ਕੂਪਨ", "ਡਿਸਕਾਊਂਟ", "ਆਫਰ", "ਕੈਸ਼ਬੈਕ",
                "കൂപ്പൺ", "ഡിസ്കൗണ്ട്", "ഓഫർ", "ക്യാഷ്ബാക്ക്",
                "କୁପନ", "ରିହାତି", "ଅଫର", "କ୍ୟାସବ୍ୟାକ")
                || DISCOUNT_OFF_PATTERN.matcher(text).find()) {
            return "COUPON_FOMO";
        }
        // Factual "empty fridge / simple dinner" claims MUST always be perjury-checked
        // even if the user also mentions stress in the same sentence.
        if (containsAny(text, "fridge", "khali", "khaali", "empty", "simple dinner", "basic meal",
                "survival", "kuch nahi", "ghar pe", "thali", "dal", "roti", "genuine",
                "rikama", "rikaama", "ghari", "sadha", "saadha", "jevan",
                "फ्रिज", "खाली", "ख़ाली", "रिकामा", "रिकामं", "रिकामे", "घरी", "साधा", "साधं",
                "जेवण", "थाली", "थाळी", "दाल", "डाळ", "रोटी", "पोळी", "सिंपल", "साधारण",
                "किछु नहि", "किछु नै", "कुछ नहीं",
                "ફ્રિજ", "ખાલી", "ઘરમાં", "સાદું", "જમવાનું", "દાળ", "રોટલી",
                "ஃபிரிட்ஜ்", "காலி", "வீட்டில்", "சாதாரண", "சாப்பாடு", "உணவு",
                "ಫ್ರಿಡ್ಜ್", "ಖಾಲಿ", "ಮನೆಯಲ್ಲಿ", "ಸರಳ", "ಊಟ",
                "ఫ్రిజ్", "ఖాళీ", "ఇంట్లో", "సింపుల్", "భోజనం", "సాధారణ",
                "ফ্রিজ", "খালি", "বাড়িতে", "সাধারণ", "খাবার",
                "ਫਰਿੱਜ", "ਖਾਲੀ", "ਘਰ ਵਿੱਚ", "ਸਾਦਾ", "ਖਾਣਾ", "ਦਾਲ", "ਰੋਟੀ",
                "ഫ്രിഡ്ജ്", "കാലി", "വീട്ടിൽ", "സാധാരണ", "ഭക്ഷണം",
                "ଫ୍ରିଜ୍", "ଫ୍ରିଜ", "ଖାଲି", "ଘରେ", "ସାଧା", "ଖାଦ୍ୟ")) {
            return "EMPTY_FRIDGE";
        }
        if (!isWalkRefusal(text) && containsAny(text, "walked", "walk done", "walk complete", "completed walk", "finished walk",
                "200 steps", "200 step", "chal ke", "tahal", "चालून आलो", "टहल",
                "ચાલી લીધું", "நடந்து முடித்தேன்", "ನಡೆದು ಮುಗಿಸಿದೆ", "నడిచాను", "হেঁটে নিয়েছি", "ਤੁਰ ਲਿਆ", "നടന്നു കഴിഞ്ഞു", "ଚାଲି ସାରିଲି")) {
            return "WALKOUT_COMPLETED";
        }
        if (containsAny(text, "stress", "office", "deadline", "thak", "tired", "burnout",
                "meeting", "headache", "anxiety", "anxious", "tension", "exhausted", "rough day", "work",
                "स्ट्रेस", "तणाव", "तनाव", "ऑफिस", "ऑफीस", "डेडलाइन", "थक", "थकलो", "थकले",
                "थकान", "डोकेदुखी", "सिरदर्द", "मीटिंग", "टेंशन", "टेन्शन",
                "તણાવ", "ઓફિસ", "થાક", "માથાનો દુખાવો",
                "மன அழுத்தம்", "அலுவலகம்", "சோர்வு", "தலைவலி",
                "ಒತ್ತಡ", "ಆಫೀಸ್", "ಆಯಾಸ", "ತಲೆನೋವು",
                "ఒత్తిడి", "ఆఫీస్", "అలసట", "తలనొప్పి",
                "চাপ", "অফিস", "ক্লান্ত", "মাথাব্যথা",
                "ਤਣਾਅ", "ਦਫ਼ਤਰ", "ਥੱਕ", "ਸਿਰਦਰਦ",
                "സമ്മർദ്ദം", "ഓഫീസ്", "ക്ഷീണം", "തലവേദന",
                "ଚାପ", "ଅଫିସ", "ଥକି", "ମୁଣ୍ଡବିନ୍ଧା")) {
            return "WORK_STRESS";
        }
        return "GENERAL_EXCUSE";
    }

    private static String labelForExcuseType(String excuseType) {
        return switch (excuseType) {
            case "EMPTY_FRIDGE" -> "Empty Fridge / Simple Dinner";
            case "COUPON_FOMO" -> "Coupon / Discount FOMO";
            case "WORK_STRESS" -> "Work Stress / Burnout";
            case "WALKOUT_COMPLETED" -> "Fitbit Daily Step Goal Completed";
            case "TRIM_PLEA" -> "Trim Junk Plea Deal";
            case "CHEAT_PASS" -> "Weekly Golden Cheat / Party Pass";
            default -> "General Craving Excuse";
        };
    }

    private static boolean isWalkRefusal(String lowerText) {
        return containsAny(lowerText,
                "don't want", "dont want", "not done", "not walked",
                "haven't walked", "havent walked", "didn't walk", "didnt walk",
                "won't walk", "wont walk", "can't walk", "cant walk",
                "no walk", "nahi chal", "nahi kiya", "refuse", "skip");
    }

    private static boolean isWalkCompletedStatement(String transcript) {
        String text = transcript == null ? "" : transcript.toLowerCase(Locale.ROOT);
        if (isWalkRefusal(text)) {
            return false;
        }
        return containsAny(text,
                "walk", "steps", "step", "done", "complete", "completed", "finish", "finished",
                "ho gaya", "kar liya", "poora", "pura", "chal", "tahal",
                "चालून", "झालं", "पूर्ण", "टहल", "हो गया", "कर लिया", "पूरा",
                "ચાલી", "પૂરું", "நடந்து", "முடிந்தது", "ನಡೆದು", "ಮುಗಿಸಿದೆ",
                "నడిచాను", "పూర్తయింది", "হেঁটে", "সম্পূর্ণ", "ਤੁਰ", "ਪੂਰਾ",
                "നടന്നു", "പൂർത്തിയായി", "ଚାଲି", "ସମ୍ପୂର୍ଣ୍ଣ");
    }

    private InterceptCaseContext buildPostWalkContext(InterceptCaseContext ctx, int completedSteps, int droppedStress) {
        FitbitSnapshot updatedFitbit = new FitbitSnapshot(
                ctx.fitbit().sleepHours(),
                droppedStress,
                completedSteps,
                ctx.fitbit().dailyStepGoal(),
                Math.max(60, ctx.fitbit().restingHeartRateBpm() - 8),
                "Fitbit daily goal completed (" + completedSteps + " / " + ctx.fitbit().dailyStepGoal() + " steps)"
        );
        return new InterceptCaseContext(
                ctx.presetId(),
                ctx.appName(),
                ctx.merchantName(),
                ctx.checkoutTimeLabel(),
                ctx.cartTotalInr(),
                ctx.healthierLocalAlternativeInr(),
                ctx.suggestedAlternativeLabel(),
                ctx.cheatPassEligible(),
                ctx.items(),
                updatedFitbit,
                ctx.crossAppEvidence()
        );
    }

    private List<Map<String, String>> buildConversationHistory(CourtCase courtCase, InterceptCaseContext ctx) {
        List<Map<String, String>> turns = new ArrayList<>();
        if (courtCase.getProsecutorOpeningLine() != null && !courtCase.getProsecutorOpeningLine().isBlank()) {
            turns.add(Map.of(
                    "role", "user",
                    "content", "Intercepted " + ctx.appName() + " checkout (₹" + ctx.cartTotalInr()
                            + " at " + ctx.merchantName() + "). Open the courtroom challenge."
            ));
            turns.add(Map.of("role", "assistant", "content", courtCase.getProsecutorOpeningLine()));
        }
        if (courtCase.getDefenseTranscript() != null && !courtCase.getDefenseTranscript().isBlank()
                && courtCase.getJudgeVerdictLine() != null && !courtCase.getJudgeVerdictLine().isBlank()) {
            turns.add(Map.of("role", "user", "content", courtCase.getDefenseTranscript()));
            turns.add(Map.of("role", "assistant", "content", courtCase.getJudgeVerdictLine()));
        }
        return turns;
    }

    private String serializeCaseContext(InterceptCaseContext ctx) {
        try {
            return objectMapper.writeValueAsString(ctx);
        } catch (Exception ignored) {
            return null;
        }
    }

    public static boolean isHealthyFoodCart(List<CartItem> items) {
        if (items == null || items.isEmpty()) {
            return false;
        }
        for (CartItem item : items) {
            if (item == null || isIndulgenceOrPadding(item) || isUnhealthyFoodName(item.name())) {
                return false;
            }
            String tag = item.tag() == null ? "" : item.tag().toLowerCase(Locale.ROOT);
            if (HEALTHY_TAGS.contains(tag)) {
                continue;
            }
            String name = item.name() == null ? "" : item.name().toLowerCase(Locale.ROOT);
            boolean matchesHealthyName = HEALTHY_FOOD_KEYWORDS.stream().anyMatch(name::contains);
            if (!matchesHealthyName) {
                return false;
            }
        }
        return true;
    }

    private static boolean isUnhealthyFoodName(String name) {
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        return UNHEALTHY_FOOD_KEYWORDS.stream().anyMatch(lower::contains);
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

    static TrimmedCartSummary computeTrimmedCart(String transcript, List<CartItem> items, int cartTotalInr) {
        if (items == null || items.isEmpty()) {
            return null;
        }
        String text = transcript == null ? "" : transcript.toLowerCase(Locale.ROOT);
        Integer targetQty = parseCountFromMatcher(TARGET_QTY_PATTERN.matcher(text));
        Integer removeCount = parseCountFromMatcher(REMOVE_COUNT_PREFIX_PATTERN.matcher(text));
        if (removeCount == null) {
            removeCount = parseCountFromMatcher(REMOVE_COUNT_SUFFIX_PATTERN.matcher(text));
        }
        boolean wantHalf = containsAny(text, "half", "aadha", "adha");

        List<Integer> matchedIndices = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            if (matchesNamedItem(text, items.get(i).name())) {
                matchedIndices.add(i);
            }
        }

        List<CartItem> kept = new ArrayList<>();
        List<CartItem> removed = new ArrayList<>();

        // Strategy A: Explicit item name(s) matched in user statement
        if (!matchedIndices.isEmpty()) {
            Set<Integer> matchedSet = new HashSet<>(matchedIndices);
            int totalUnitsKept = 0;
            for (int i = 0; i < items.size(); i++) {
                if (!matchedSet.contains(i)) {
                    totalUnitsKept += items.get(i).quantity();
                }
            }
            for (int i = 0; i < items.size(); i++) {
                CartItem item = items.get(i);
                if (!matchedSet.contains(i)) {
                    kept.add(item);
                    continue;
                }
                int qty = Math.max(1, item.quantity());
                if (targetQty != null && targetQty >= 1 && qty > targetQty) {
                    addSplitItem(item, targetQty, kept, removed);
                    totalUnitsKept += targetQty;
                } else if (removeCount != null && qty > 1 && removeCount >= 1 && removeCount < qty) {
                    int newQty = qty - removeCount;
                    addSplitItem(item, newQty, kept, removed);
                    totalUnitsKept += newQty;
                } else if (wantHalf && qty > 1) {
                    int newQty = Math.max(1, qty / 2);
                    addSplitItem(item, newQty, kept, removed);
                    totalUnitsKept += newQty;
                } else if (totalUnitsKept >= 1) {
                    removed.add(item);
                } else if (qty > 1) {
                    addSplitItem(item, 1, kept, removed);
                    totalUnitsKept += 1;
                } else {
                    kept.add(item);
                    totalUnitsKept += qty;
                }
            }
        }
        // Strategy B: No specific item named, but numeric count or "half" requested
        else if (targetQty != null && targetQty >= 1) {
            boolean reducedAnyQty = false;
            for (CartItem item : items) {
                if (item.quantity() > targetQty) {
                    addSplitItem(item, targetQty, kept, removed);
                    reducedAnyQty = true;
                } else {
                    kept.add(item);
                }
            }
            if (!reducedAnyQty) {
                kept.clear();
                removed.clear();
                if (items.size() > targetQty) {
                    List<Integer> priority = new ArrayList<>();
                    for (int i = 0; i < items.size(); i++) {
                        if (!isIndulgenceOrPadding(items.get(i))) priority.add(i);
                    }
                    for (int i = 0; i < items.size(); i++) {
                        if (isIndulgenceOrPadding(items.get(i))) priority.add(i);
                    }
                    Set<Integer> keepIdx = new HashSet<>(priority.subList(0, targetQty));
                    for (int i = 0; i < items.size(); i++) {
                        if (keepIdx.contains(i)) {
                            kept.add(items.get(i));
                        } else {
                            removed.add(items.get(i));
                        }
                    }
                } else {
                    kept.addAll(items);
                }
            }
        } else if (wantHalf) {
            boolean halvedAnyQty = false;
            for (CartItem item : items) {
                if (item.quantity() > 1) {
                    addSplitItem(item, Math.max(1, item.quantity() / 2), kept, removed);
                    halvedAnyQty = true;
                } else {
                    kept.add(item);
                }
            }
            if (!halvedAnyQty && items.size() > 1) {
                kept.clear();
                removed.clear();
                int toRemove = Math.max(1, items.size() / 2);
                List<Integer> dropOrder = new ArrayList<>();
                for (int i = items.size() - 1; i >= 0; i--) {
                    if (isIndulgenceOrPadding(items.get(i))) dropOrder.add(i);
                }
                for (int i = items.size() - 1; i >= 0; i--) {
                    if (!isIndulgenceOrPadding(items.get(i))) dropOrder.add(i);
                }
                Set<Integer> removeIdx = new HashSet<>(dropOrder.subList(0, Math.min(toRemove, items.size() - 1)));
                for (int i = 0; i < items.size(); i++) {
                    if (removeIdx.contains(i)) removed.add(items.get(i));
                    else kept.add(items.get(i));
                }
            }
        } else if (removeCount != null && removeCount >= 1) {
            int remainingToRemove = removeCount;
            List<CartItem> working = new ArrayList<>(items);
            int totalUnits = working.stream().mapToInt(it -> Math.max(1, it.quantity())).sum();
            int[] newQtys = new int[working.size()];
            for (int i = 0; i < working.size(); i++) {
                newQtys[i] = Math.max(1, working.get(i).quantity());
            }
            List<Integer> dropOrder = new ArrayList<>();
            for (int i = working.size() - 1; i >= 0; i--) {
                if (isIndulgenceOrPadding(working.get(i))) dropOrder.add(i);
            }
            for (int i = working.size() - 1; i >= 0; i--) {
                if (!isIndulgenceOrPadding(working.get(i))) dropOrder.add(i);
            }
            for (int idx : dropOrder) {
                if (remainingToRemove <= 0 || totalUnits <= 1) break;
                int canTakeFromItem = Math.min(newQtys[idx], Math.min(remainingToRemove, totalUnits - 1));
                newQtys[idx] -= canTakeFromItem;
                remainingToRemove -= canTakeFromItem;
                totalUnits -= canTakeFromItem;
            }
            for (int i = 0; i < working.size(); i++) {
                CartItem item = working.get(i);
                int origQty = Math.max(1, item.quantity());
                if (newQtys[i] == 0) {
                    removed.add(item);
                } else if (newQtys[i] < origQty) {
                    addSplitItem(item, newQtys[i], kept, removed);
                } else {
                    kept.add(item);
                }
            }
        }
        // Strategy C: Generic trim plea ("trim few products from cart", "drop dessert and trim junk")
        else {
            List<CartItem> indulgences = items.stream().filter(CourtroomService::isIndulgenceOrPadding).toList();
            List<CartItem> essentials = items.stream().filter(item -> !isIndulgenceOrPadding(item)).toList();
            if (!indulgences.isEmpty() && !essentials.isEmpty()) {
                kept.addAll(essentials);
                removed.addAll(indulgences);
            } else if (!indulgences.isEmpty()) {
                if (items.size() > 1) {
                    kept.add(items.get(0));
                    removed.addAll(items.subList(1, items.size()));
                } else if (items.get(0).quantity() > 1) {
                    addSplitItem(items.get(0), 1, kept, removed);
                }
            } else {
                if (items.size() > 1) {
                    kept.addAll(items.subList(0, items.size() - 1));
                    removed.add(items.get(items.size() - 1));
                } else if (items.get(0).quantity() > 1) {
                    addSplitItem(items.get(0), 1, kept, removed);
                }
            }
        }

        if (removed.isEmpty() || kept.isEmpty()) {
            return null;
        }
        int removedTotal = removed.stream().mapToInt(CartItem::priceInr).sum();
        int trimmedTotal = Math.max(0, cartTotalInr - removedTotal);
        return new TrimmedCartSummary(kept, removed, cartTotalInr, trimmedTotal, removedTotal);
    }

    private static void addSplitItem(CartItem item, int newQty, List<CartItem> kept, List<CartItem> removed) {
        int oldQty = Math.max(1, item.quantity());
        int safeNewQty = Math.max(1, Math.min(oldQty - 1, newQty));
        int keptPrice = (int) Math.round((double) item.priceInr() * safeNewQty / oldQty);
        int removedPrice = Math.max(0, item.priceInr() - keptPrice);
        kept.add(new CartItem(item.name(), safeNewQty, keptPrice, item.tag()));
        removed.add(new CartItem(item.name(), oldQty - safeNewQty, removedPrice, item.tag()));
    }

    private static Integer parseCountFromMatcher(Matcher matcher) {
        if (!matcher.find()) {
            return null;
        }
        String raw = matcher.group(1).toLowerCase(Locale.ROOT);
        int parsed = switch (raw) {
            case "one", "ek" -> 1;
            case "two", "do" -> 2;
            case "three", "teen" -> 3;
            case "four", "char" -> 4;
            case "five", "paanch" -> 5;
            default -> {
                try {
                    yield Integer.parseInt(raw);
                } catch (NumberFormatException ex) {
                    yield -1;
                }
            }
        };
        return (parsed >= 1 && parsed <= 20) ? parsed : null;
    }

    private static boolean matchesNamedItem(String lowerTranscript, String itemName) {
        if (itemName == null || itemName.isBlank()) {
            return false;
        }
        String[] tokens = itemName.toLowerCase(Locale.ROOT).split("[^a-z0-9]+");
        for (String token : tokens) {
            if (token.isEmpty() || GENERIC_ITEM_TOKENS.contains(token)) {
                continue;
            }
            if (token.length() < 4 && !SHORT_FOOD_TOKENS.contains(token)) {
                continue;
            }
            String singular = (token.length() > 4 && token.endsWith("s"))
                    ? token.substring(0, token.length() - 1)
                    : token;
            if (lowerTranscript.contains(token) || lowerTranscript.contains(singular)) {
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
            String userTranscript,
            InterceptCaseContext ctx,
            List<CartItem> indulgenceItems,
            List<CrossAppEvidence> recentGroceries48h,
            List<CrossAppEvidence> sameDayMeals,
            int replayCountThisWeek,
            int savedAmountInr,
            int potentialWalkoutSavingsInr,
            UserGuardrailState guardrail
    ) {
        return buildPersonaFallbackVerdict(
                persona, languageCode, verdictSubType, userTranscript, ctx, indulgenceItems, recentGroceries48h,
                sameDayMeals, replayCountThisWeek, savedAmountInr, potentialWalkoutSavingsInr, guardrail, null
        );
    }

    private static String buildPersonaFallbackVerdict(
            String persona,
            String languageCode,
            String verdictSubType,
            String userTranscript,
            InterceptCaseContext ctx,
            List<CartItem> indulgenceItems,
            List<CrossAppEvidence> recentGroceries48h,
            List<CrossAppEvidence> sameDayMeals,
            int replayCountThisWeek,
            int savedAmountInr,
            int potentialWalkoutSavingsInr,
            UserGuardrailState guardrail,
            TrimmedCartSummary trimmedCart
    ) {
        String heardQuote = (userTranscript == null || userTranscript.isBlank())
                ? ""
                : "\"" + (userTranscript.length() > 64 ? userTranscript.substring(0, 64) + "..." : userTranscript) + "\" — ";
        String dessertHint = indulgenceItems.isEmpty()
                ? "₹" + ctx.cartTotalInr() + " cart"
                : indulgenceItems.get(0).name() + " (₹" + indulgenceItems.get(0).priceInr() + ")";
        String groceryHint = recentGroceries48h.isEmpty()
                ? (sameDayMeals.isEmpty() ? "" : sameDayMeals.get(0).sourceApp() + " meal " + sameDayMeals.get(0).timeAgoLabel())
                : recentGroceries48h.get(0).sourceApp() + " groceries " + recentGroceries48h.get(0).timeAgoLabel();
        String replayNote = replayCountThisWeek > 1 ? " Aur yeh bahana is hafte " + replayCountThisWeek + " baar bol chuke ho!" : "";
        int remainingSteps = ctx.fitbit().remainingStepsForGoal();
        int dailyGoal = ctx.fitbit().dailyStepGoal();
        String stepsPhraseEn = remainingSteps > 0 ? remainingSteps + " remaining Fitbit steps" : "your Fitbit daily step goal";
        String stepsPhraseMr = remainingSteps > 0 ? remainingSteps + " उरलेली पावलं" : "Fitbit दैनंदिन टप्पा";
        String stepsPhraseMai = remainingSteps > 0 ? remainingSteps + " बाकी कदम" : "Fitbit दैनिक लक्ष्य";
        String stepsPhraseGu = remainingSteps > 0 ? remainingSteps + " બાકી પગલાં" : "Fitbit દૈનિક લક્ષ્ય";
        String stepsPhraseTa = remainingSteps > 0 ? remainingSteps + " மீதமுள்ள அடிகள்" : "Fitbit தினசரி இலக்கு";
        String stepsPhraseKn = remainingSteps > 0 ? remainingSteps + " ಬಾಕಿ ಹೆಜ್ಜೆಗಳು" : "Fitbit ದೈನಂದಿನ ಗುರಿ";
        String stepsPhraseTe = remainingSteps > 0 ? remainingSteps + " మిగిలిన అడుగులు" : "Fitbit రోజువారీ లక్ష్యం";
        String stepsPhraseBn = remainingSteps > 0 ? remainingSteps + " বাকি পদক্ষেপ" : "Fitbit দৈনিক লক্ষ্য";
        String stepsPhrasePa = remainingSteps > 0 ? remainingSteps + " ਬਾਕੀ ਕਦਮ" : "Fitbit ਰੋਜ਼ਾਨਾ ਟੀਚਾ";
        String stepsPhraseMl = remainingSteps > 0 ? remainingSteps + " ബാക്കി ചുവടുകൾ" : "Fitbit ദൈനംദിന ലക്ഷ്യം";
        String stepsPhraseOd = remainingSteps > 0 ? remainingSteps + " ବାକି ପାଦ" : "Fitbit ଦୈନିକ ଲକ୍ଷ୍ୟ";

        if ("gu-IN".equals(languageCode)) {
            return switch (verdictSubType) {
                case "PERJURY_CAUGHT" -> "જૂઠ પકડાયું! સાદા જમવાનું બહાનું અને " + dessertHint
                        + (groceryHint.isBlank() ? "" : " તથા " + groceryHint + " નો પુરાવો સામે છે")
                        + ". " + ctx.cartTotalInr() + " રૂપિયાનું cart 45 મિનિટ માટે LOCK કર્યું છે!";
                case "COUPON_FOMO_LOCK" -> "પકડાઈ ગયા! કૂપનની લાલચમાં " + ctx.cartTotalInr()
                        + " રૂપિયા ખર્ચવા એ બચત નથી, FOMO જાળ છે. 45 મિનિટ માટે checkout LOCKED!";
                case "STRESS_CAP_EXCEEDED" -> "તમે " + dailyGoal + " પગલાંનું Fitbit લક્ષ્ય પૂરું કર્યું, પણ " + ctx.cartTotalInr()
                        + " રૂપિયા ₹" + GENUINE_STRESS_CAP_INR + " મર્યાદાથી વધુ છે. 45 મિનિટ માટે checkout LOCKED!";
                case "CRAVING_LOCK_ACTIVE" -> "45 મિનિટનો Craving Lock હજુ ચાલુ છે. રાહ જુઓ અથવા Weekly Golden Cheat Pass વાપરો.";
                case "TRIM_EXCEEDS_CAP", "HIGH_IMPULSE_LOCK" -> ctx.cartTotalInr()
                        + " રૂપિયાનું cart ઉચ્ચ આવેગ જોખમમાં છે. 45 મિનિટ માટે checkout LOCKED!";
                case "WALKOUT_RESET" -> "આ ભૂખ નથી, ઓફિસનો તણાવ છે (Fitbit stress " + ctx.fitbit().hrvStressScore()
                        + "/100). " + stepsPhraseGu + " પૂરા કરો અને " + potentialWalkoutSavingsInr + " રૂપિયા બચાવો!";
                case "WALKOUT_COMPLETED" -> "શાબાશ! " + dailyGoal + " પગલાંનું Fitbit દૈનિક લક્ષ્ય પૂરું થયું—90 સેકન્ડ માટે checkout UNLOCKED છે!";
                case "PLEA_DEAL_TRIMMED" -> "Plea deal મંજૂર! વધારાનો જંક કાઢી નાખ્યો—સીધા " + savedAmountInr
                        + " રૂપિયા બચ્યા અને checkout 90 સેકન્ડ માટે UNLOCKED છે!";
                case "CHEAT_PASS_REDEEMED" -> "ઠીક છે—આ અઠવાડિયાનો Golden Cheat Pass વપરાઈ ગયો. "
                        + ctx.cartTotalInr() + " રૂપિયાનો ઓર્ડર કરો, સોમવાર સુધી બીજો પાસ નથી!";
                case "PASS_DENIED" -> "આ અઠવાડિયાનો Golden Cheat Pass પહેલેથી ખતમ છે. સોમવાર સુધી checkout 45 મિનિટ LOCKED!";
                default -> "તપાસ સફળ! " + ctx.cartTotalInr() + " રૂપિયાનો સાદો ઓર્ડર 240 રૂપિયાની મર્યાદામાં છે. 90 સેકન્ડ માટે checkout UNLOCKED!";
            };
        }

        if ("ta-IN".equals(languageCode)) {
            return switch (verdictSubType) {
                case "PERJURY_CAUGHT" -> "பொய் பிடிபட்டது! சாதாரண சாப்பாடு என்று சொல்லி " + dessertHint
                        + (groceryHint.isBlank() ? "" : " மற்றும் " + groceryHint + " ரசீது உள்ளது")
                        + ". " + ctx.cartTotalInr() + " ரூபாய் cart 45 நிமிடங்களுக்கு LOCK செய்யப்பட்டது!";
                case "COUPON_FOMO_LOCK" -> "பிடிபட்டாய்! கூப்பனுக்காக " + ctx.cartTotalInr()
                        + " ரூபாய் செலவு செய்வது சேமிப்பு அல்ல, FOMO வலை. checkout 45 நிமிடம் LOCKED!";
                case "STRESS_CAP_EXCEEDED" -> "நீங்கள் " + dailyGoal + " அடி Fitbit இலக்கை முடித்துவிட்டீர்கள், ஆனால் " + ctx.cartTotalInr()
                        + " ரூபாய் ₹" + GENUINE_STRESS_CAP_INR + " வரம்பை விட அதிகம். checkout 45 நிமிடம் LOCKED!";
                case "CRAVING_LOCK_ACTIVE" -> "45 நிமிட Craving Lock இன்னும் செயல்பாட்டில் உள்ளது. காத்திருங்கள் அல்லது Weekly Golden Cheat Pass பயன்படுத்துங்கள்.";
                case "TRIM_EXCEEDS_CAP", "HIGH_IMPULSE_LOCK" -> ctx.cartTotalInr()
                        + " ரூபாய் cart அதிக தூண்டுதல் ஆபத்தில் உள்ளது. checkout 45 நிமிடம் LOCKED!";
                case "WALKOUT_RESET" -> "இது பசி அல்ல, அலுவலக மன அழுத்தம் (Fitbit stress " + ctx.fitbit().hrvStressScore()
                        + "/100). " + stepsPhraseTa + " முடித்து " + potentialWalkoutSavingsInr + " ரூபாய் சேமியுங்கள்!";
                case "WALKOUT_COMPLETED" -> "சபாஷ்! " + dailyGoal + " அடி Fitbit தினசரி இலக்கு முடிந்தது—90 வினாடிகளுக்கு checkout UNLOCKED!";
                case "PLEA_DEAL_TRIMMED" -> "Plea deal ஏற்கப்பட்டது! தேவையற்ற ஜங்க் நீக்கப்பட்டது—" + savedAmountInr
                        + " ரூபாய் சேமிப்பு, 90 வினாடிகளுக்கு checkout UNLOCKED!";
                case "CHEAT_PASS_REDEEMED" -> "சரி—இந்த வாரத்தின் Golden Cheat Pass பயன்படுத்தப்பட்டது. "
                        + ctx.cartTotalInr() + " ரூபாய் ஆர்டர் செய்யுங்கள், திங்கள் வரை வேறு பாஸ் இல்லை!";
                case "PASS_DENIED" -> "இந்த வாரத்தின் Golden Cheat Pass ஏற்கனவே முடிந்துவிட்டது. checkout 45 நிமிடம் LOCKED!";
                default -> "சரிபார்ப்பு வெற்றி! " + ctx.cartTotalInr() + " ரூபாய் சாதாரண உணவு வரம்பிற்குள் உள்ளது. 90 வினாடிகளுக்கு checkout UNLOCKED!";
            };
        }

        if ("kn-IN".equals(languageCode)) {
            return switch (verdictSubType) {
                case "PERJURY_CAUGHT" -> "ಸುಳ್ಳು ಪತ್ತೆಯಾಗಿದೆ! ಸರಳ ಊಟದ ನೆಪ ಹೇಳಿ " + dessertHint
                        + (groceryHint.isBlank() ? "" : " ಮತ್ತು " + groceryHint + " ರಸೀದಿ ಇದೆ")
                        + ". " + ctx.cartTotalInr() + " ರೂಪಾಯಿ cart 45 ನಿಮಿಷ LOCK ಮಾಡಲಾಗಿದೆ!";
                case "COUPON_FOMO_LOCK" -> "ಸಿಕ್ಕಿಬಿದ್ದೆ! ಕೂಪನ್‌ಗಾಗಿ " + ctx.cartTotalInr()
                        + " ರೂಪಾಯಿ ಖರ್ಚು ಮಾಡುವುದು ಉಳಿತಾಯವಲ್ಲ, FOMO ಬಲೆ. checkout 45 ನಿಮಿಷ LOCKED!";
                case "STRESS_CAP_EXCEEDED" -> "ನೀವು " + dailyGoal + " ಹೆಜ್ಜೆಗಳ Fitbit ಗುರಿ ಪೂರ್ಣಗೊಳಿಸಿದ್ದೀರಿ, ಆದರೆ " + ctx.cartTotalInr()
                        + " ರೂಪಾಯಿ ₹" + GENUINE_STRESS_CAP_INR + " ಮಿತಿಯನ್ನು ಮೀರಿದೆ. checkout 45 ನಿಮಿಷ LOCKED!";
                case "CRAVING_LOCK_ACTIVE" -> "45 ನಿಮಿಷಗಳ Craving Lock ಇನ್ನೂ ಚಾಲನೆಯಲ್ಲಿದೆ. ಕಾಯಿರಿ ಅಥವಾ Weekly Golden Cheat Pass ಬಳಸಿ.";
                case "TRIM_EXCEEDS_CAP", "HIGH_IMPULSE_LOCK" -> ctx.cartTotalInr()
                        + " ರೂಪಾಯಿ cart ಹೆಚ್ಚು ಆವೇಗದ ಅಪಾಯದಲ್ಲಿದೆ. checkout 45 ನಿಮಿಷ LOCKED!";
                case "WALKOUT_RESET" -> "ಇದು ಹಸಿವಲ್ಲ, ಆಫೀಸ್ ಒತ್ತಡ (Fitbit stress " + ctx.fitbit().hrvStressScore()
                        + "/100). " + stepsPhraseKn + " ಮುಗಿಸಿ " + potentialWalkoutSavingsInr + " ರೂಪಾಯಿ ಉಳಿಸಿ!";
                case "WALKOUT_COMPLETED" -> "ಶಹಬ್ಬಾಸ್! " + dailyGoal + " ಹೆಜ್ಜೆಗಳ Fitbit ದೈನಂದಿನ ಗುರಿ ಪೂರ್ಣವಾಗಿದೆ—90 ಸೆಕೆಂಡ್‌ಗಳಿಗೆ checkout UNLOCKED!";
                case "PLEA_DEAL_TRIMMED" -> "Plea deal ಸ್ವೀಕರಿಸಲಾಗಿದೆ! ಜಂಕ್ ತೆಗೆದು " + savedAmountInr
                        + " ರೂಪಾಯಿ ಉಳಿತಾಯವಾಗಿದೆ, 90 ಸೆಕೆಂಡ್‌ಗಳಿಗೆ checkout UNLOCKED!";
                case "CHEAT_PASS_REDEEMED" -> "ಸರಿ—ಈ ವಾರದ Golden Cheat Pass ಬಳಸಲಾಗಿದೆ. "
                        + ctx.cartTotalInr() + " ರೂಪಾಯಿ ಆರ್ಡರ್ ಮಾಡಿ, ಸೋಮವಾರದವರೆಗೆ ಬೇರೆ ಪಾಸ್ ಇಲ್ಲ!";
                case "PASS_DENIED" -> "ಈ ವಾರದ Golden Cheat Pass ಈಗಾಗಲೇ ಮುಗಿದಿದೆ. checkout 45 ನಿಮಿಷ LOCKED!";
                default -> "ತಪಾಸಣೆ ಯಶಸ್ವಿ! " + ctx.cartTotalInr() + " ರೂಪಾಯಿ ಸರಳ ಊಟ ಮಿತಿಯಲ್ಲಿದೆ. 90 ಸೆಕೆಂಡ್‌ಗಳಿಗೆ checkout UNLOCKED!";
            };
        }

        if ("te-IN".equals(languageCode)) {
            return switch (verdictSubType) {
                case "PERJURY_CAUGHT" -> "అబద్ధం దొరికింది! సింపుల్ భోజనం అని చెప్పి " + dessertHint
                        + (groceryHint.isBlank() ? "" : " మరియు " + groceryHint + " రసీదు ఉంది")
                        + ". " + ctx.cartTotalInr() + " రూపాయల cart 45 నిమిషాలు LOCK చేయబడింది!";
                case "COUPON_FOMO_LOCK" -> "దొరికిపోయావు! కూపన్ కోసం " + ctx.cartTotalInr()
                        + " రూపాయలు ఖర్చు చేయడం ఆదా కాదు, FOMO ఉచ్చు. checkout 45 నిమిషాలు LOCKED!";
                case "STRESS_CAP_EXCEEDED" -> "మీరు " + dailyGoal + " అడుగుల Fitbit లక్ష్యాన్ని పూర్తి చేశారు, కానీ " + ctx.cartTotalInr()
                        + " రూపాయలు ₹" + GENUINE_STRESS_CAP_INR + " పరిమితిని మించాయి. checkout 45 నిమిషాలు LOCKED!";
                case "CRAVING_LOCK_ACTIVE" -> "45 నిమిషాల Craving Lock ఇంకా కొనసాగుతోంది. వేచి ఉండండి లేదా Weekly Golden Cheat Pass వాడండి.";
                case "TRIM_EXCEEDS_CAP", "HIGH_IMPULSE_LOCK" -> ctx.cartTotalInr()
                        + " రూపాయల cart అధిక ఆవేశంలో ఉంది. checkout 45 నిమిషాలు LOCKED!";
                case "WALKOUT_RESET" -> "ఇది ఆకలి కాదు, ఆఫీస్ ఒత్తిడి (Fitbit stress " + ctx.fitbit().hrvStressScore()
                        + "/100). " + stepsPhraseTe + " పూర్తి చేసి " + potentialWalkoutSavingsInr + " రూపాయలు ఆదా చేయండి!";
                case "WALKOUT_COMPLETED" -> "శభాష్! " + dailyGoal + " అడుగుల Fitbit రోజువారీ లక్ష్యం పూర్తయింది—90 సెకన్లకు checkout UNLOCKED!";
                case "PLEA_DEAL_TRIMMED" -> "Plea deal ఆమోదించబడింది! జంక్ తీసేసి " + savedAmountInr
                        + " రూపాయలు ఆదా చేశారు, 90 సెకన్లకు checkout UNLOCKED!";
                case "CHEAT_PASS_REDEEMED" -> "సరే—ఈ వారం Golden Cheat Pass వాడబడింది. "
                        + ctx.cartTotalInr() + " రూపాయల ఆర్డర్ చేయండి, సోమవారం వరకు మరో పాస్ లేదు!";
                case "PASS_DENIED" -> "ఈ వారం Golden Cheat Pass ఇప్పటికే అయిపోయింది. checkout 45 నిమిషాలు LOCKED!";
                default -> "తనిఖీ విజయవంతమైంది! " + ctx.cartTotalInr() + " రూపాయల సాధారణ భోజనం పరిమితిలో ఉంది. 90 సెకన్లకు checkout UNLOCKED!";
            };
        }

        if ("bn-IN".equals(languageCode)) {
            return switch (verdictSubType) {
                case "PERJURY_CAUGHT" -> "মিথ্যা ধরা পড়েছে! সাধারণ খাবারের অজুহাত দিয়ে " + dessertHint
                        + (groceryHint.isBlank() ? "" : " আর " + groceryHint + " রসিদ সামনে আছে")
                        + "। " + ctx.cartTotalInr() + " টাকার cart 45 মিনিটের জন্য LOCK করা হয়েছে!";
                case "COUPON_FOMO_LOCK" -> "ধরা পড়েছ! কুপনের লোভে " + ctx.cartTotalInr()
                        + " টাকা খরচ করা সঞ্চয় নয়, FOMO ফাঁদ। checkout 45 মিনিট LOCKED!";
                case "STRESS_CAP_EXCEEDED" -> "আপনি " + dailyGoal + " পদক্ষেপের Fitbit লক্ষ্য পূরণ করেছেন, কিন্তু " + ctx.cartTotalInr()
                        + " টাকা ₹" + GENUINE_STRESS_CAP_INR + " সীমার বেশি। checkout 45 মিনিট LOCKED!";
                case "CRAVING_LOCK_ACTIVE" -> "45 মিনিটের Craving Lock এখনো চালু আছে। অপেক্ষা করুন বা Weekly Golden Cheat Pass ব্যবহার করুন।";
                case "TRIM_EXCEEDS_CAP", "HIGH_IMPULSE_LOCK" -> ctx.cartTotalInr()
                        + " টাকার cart উচ্চ আবেগের ঝুঁকিতে আছে। checkout 45 মিনিট LOCKED!";
                case "WALKOUT_RESET" -> "এটা খিদে নয়, অফিসের চাপ (Fitbit stress " + ctx.fitbit().hrvStressScore()
                        + "/100)। " + stepsPhraseBn + " সম্পূর্ণ করে " + potentialWalkoutSavingsInr + " টাকা বাঁচান!";
                case "WALKOUT_COMPLETED" -> "শাবাশ! " + dailyGoal + " পদক্ষেপের Fitbit দৈনিক লক্ষ্য পূর্ণ—90 সেকেন্ডের জন্য checkout UNLOCKED!";
                case "PLEA_DEAL_TRIMMED" -> "Plea deal মঞ্জুর! বাড়তি জাঙ্ক বাদ দিয়ে " + savedAmountInr
                        + " টাকা বেঁচেছে, 90 সেকেন্ডের জন্য checkout UNLOCKED!";
                case "CHEAT_PASS_REDEEMED" -> "ঠিক আছে—এই সপ্তাহের Golden Cheat Pass ব্যবহার করা হলো। "
                        + ctx.cartTotalInr() + " টাকার অর্ডার করুন, সোমবার পর্যন্ত আর পাস নেই!";
                case "PASS_DENIED" -> "এই সপ্তাহের Golden Cheat Pass ইতিমধ্যেই শেষ। checkout 45 মিনিট LOCKED!";
                default -> "যাচাই সফল! " + ctx.cartTotalInr() + " টাকার সাধারণ খাবার সীমার মধ্যেই আছে। 90 সেকেন্ডের জন্য checkout UNLOCKED!";
            };
        }

        if ("pa-IN".equals(languageCode)) {
            return switch (verdictSubType) {
                case "PERJURY_CAUGHT" -> "ਝੂਠ ਫੜਿਆ ਗਿਆ! ਸਾਦੇ ਖਾਣੇ ਦਾ ਬਹਾਨਾ ਬਣਾ ਕੇ " + dessertHint
                        + (groceryHint.isBlank() ? "" : " ਅਤੇ " + groceryHint + " ਦੀ ਰਸੀਦ ਸਾਹਮਣੇ ਹੈ")
                        + "। " + ctx.cartTotalInr() + " ਰੁਪਏ ਦਾ cart 45 ਮਿੰਟ ਲਈ LOCK ਕੀਤਾ ਗਿਆ ਹੈ!";
                case "COUPON_FOMO_LOCK" -> "ਫੜਿਆ ਗਿਆ! ਕੂਪਨ ਦੇ ਚੱਕਰ ਵਿੱਚ " + ctx.cartTotalInr()
                        + " ਰੁਪਏ ਖਰਚਣਾ ਬਚਤ ਨਹੀਂ, FOMO ਜਾਲ ਹੈ। checkout 45 ਮਿੰਟ LOCKED!";
                case "STRESS_CAP_EXCEEDED" -> "ਤੁਸੀਂ " + dailyGoal + " ਕਦਮਾਂ ਦਾ Fitbit ਟੀਚਾ ਪੂਰਾ ਕੀਤਾ, ਪਰ " + ctx.cartTotalInr()
                        + " ਰੁਪਏ ₹" + GENUINE_STRESS_CAP_INR + " ਸੀਮਾ ਤੋਂ ਵੱਧ ਹਨ। checkout 45 ਮਿੰਟ LOCKED!";
                case "CRAVING_LOCK_ACTIVE" -> "45 ਮਿੰਟ ਦਾ Craving Lock ਅਜੇ ਚੱਲ ਰਿਹਾ ਹੈ। ਉਡੀਕ ਕਰੋ ਜਾਂ Weekly Golden Cheat Pass ਵਰਤੋ।";
                case "TRIM_EXCEEDS_CAP", "HIGH_IMPULSE_LOCK" -> ctx.cartTotalInr()
                        + " ਰੁਪਏ ਦਾ cart ਉੱਚ ਆਵੇਗ ਜੋਖਮ ਵਿੱਚ ਹੈ। checkout 45 ਮਿੰਟ LOCKED!";
                case "WALKOUT_RESET" -> "ਇਹ ਭੁੱਖ ਨਹੀਂ, ਦਫ਼ਤਰ ਦਾ ਤਣਾਅ ਹੈ (Fitbit stress " + ctx.fitbit().hrvStressScore()
                        + "/100)। " + stepsPhrasePa + " ਪੂਰੇ ਕਰੋ ਤੇ " + potentialWalkoutSavingsInr + " ਰੁਪਏ ਬਚਾਓ!";
                case "WALKOUT_COMPLETED" -> "ਸ਼ਾਬਾਸ਼! " + dailyGoal + " ਕਦਮਾਂ ਦਾ Fitbit ਰੋਜ਼ਾਨਾ ਟੀਚਾ ਪੂਰਾ ਹੋਇਆ—90 ਸਕਿੰਟ ਲਈ checkout UNLOCKED!";
                case "PLEA_DEAL_TRIMMED" -> "Plea deal ਮਨਜ਼ੂਰ! ਫਾਲਤੂ ਜੰਕ ਹਟਾ ਕੇ " + savedAmountInr
                        + " ਰੁਪਏ ਬਚੇ, 90 ਸਕਿੰਟ ਲਈ checkout UNLOCKED!";
                case "CHEAT_PASS_REDEEMED" -> "ਠੀਕ ਹੈ—ਇਸ ਹਫ਼ਤੇ ਦਾ Golden Cheat Pass ਵਰਤਿਆ ਗਿਆ। "
                        + ctx.cartTotalInr() + " ਰੁਪਏ ਦਾ ਆਰਡਰ ਕਰੋ, ਸੋਮਵਾਰ ਤੱਕ ਹੋਰ ਪਾਸ ਨਹੀਂ!";
                case "PASS_DENIED" -> "ਇਸ ਹਫ਼ਤੇ ਦਾ Golden Cheat Pass ਪਹਿਲਾਂ ਹੀ ਖਤਮ ਹੈ। checkout 45 ਮਿੰਟ LOCKED!";
                default -> "ਜਾਂਚ ਸਫਲ! " + ctx.cartTotalInr() + " ਰੁਪਏ ਦਾ ਸਾਦਾ ਖਾਣਾ ਸੀਮਾ ਵਿੱਚ ਹੈ। 90 ਸਕਿੰਟ ਲਈ checkout UNLOCKED!";
            };
        }

        if ("ml-IN".equals(languageCode)) {
            return switch (verdictSubType) {
                case "PERJURY_CAUGHT" -> "നുണ പിടിക്കപ്പെട്ടു! സാധാരണ ഭക്ഷണം എന്ന് പറഞ്ഞ് " + dessertHint
                        + (groceryHint.isBlank() ? "" : " കൂടാതെ " + groceryHint + " രസീതും ഉണ്ട്")
                        + ". " + ctx.cartTotalInr() + " രൂപയുടെ cart 45 മിനിറ്റ് LOCK ചെയ്തു!";
                case "COUPON_FOMO_LOCK" -> "പിടിക്കപ്പെട്ടു! കൂപ്പണിന് വേണ്ടി " + ctx.cartTotalInr()
                        + " രൂപ ചെലവഴിക്കുന്നത് ലാഭമല്ല, FOMO കെണിയാണ്. checkout 45 മിനിറ്റ് LOCKED!";
                case "STRESS_CAP_EXCEEDED" -> "നിങ്ങൾ " + dailyGoal + " ചുവടുകളുടെ Fitbit ലക്ഷ്യം പൂർത്തിയാക്കി, പക്ഷേ " + ctx.cartTotalInr()
                        + " രൂപ ₹" + GENUINE_STRESS_CAP_INR + " പരിധിക്ക് മുകളിലാണ്. checkout 45 മിനിറ്റ് LOCKED!";
                case "CRAVING_LOCK_ACTIVE" -> "45 മിനിറ്റ് Craving Lock ഇപ്പോഴും സജീവമാണ്. കാത്തിരിക്കുക അല്ലെങ്കിൽ Weekly Golden Cheat Pass ഉപയോഗിക്കുക.";
                case "TRIM_EXCEEDS_CAP", "HIGH_IMPULSE_LOCK" -> ctx.cartTotalInr()
                        + " രൂപയുടെ cart ഉയർന്ന ആവേശ അപകടത്തിലാണ്. checkout 45 മിനിറ്റ് LOCKED!";
                case "WALKOUT_RESET" -> "ഇത് വിശപ്പല്ല, ഓഫീസ് സമ്മർദ്ദമാണ് (Fitbit stress " + ctx.fitbit().hrvStressScore()
                        + "/100). " + stepsPhraseMl + " പൂർത്തിയാക്കി " + potentialWalkoutSavingsInr + " രൂപ ലാഭിക്കൂ!";
                case "WALKOUT_COMPLETED" -> "ശബാഷ്! " + dailyGoal + " ചുവടുകളുടെ Fitbit ദൈനംദിന ലക്ഷ്യം പൂർത്തിയായി—90 സെക്കൻഡിന് checkout UNLOCKED!";
                case "PLEA_DEAL_TRIMMED" -> "Plea deal അംഗീകരിച്ചു! ജങ്ക് ഒഴിവാക്കി " + savedAmountInr
                        + " രൂപ ലാഭിച്ചു, 90 സെക്കൻഡിന് checkout UNLOCKED!";
                case "CHEAT_PASS_REDEEMED" -> "ശരി—ഈ ആഴ്ചത്തെ Golden Cheat Pass ഉപയോഗിച്ചു. "
                        + ctx.cartTotalInr() + " രൂപയ്ക്ക് ഓർഡർ ചെയ്യാം, തിങ്കളാഴ്ച വരെ വേറെ പാസ് ഇല്ല!";
                case "PASS_DENIED" -> "ഈ ആഴ്ചത്തെ Golden Cheat Pass ഇതിനകം തീർന്നു. checkout 45 മിനിറ്റ് LOCKED!";
                default -> "പരിശോധന വിജയിച്ചു! " + ctx.cartTotalInr() + " രൂപയുടെ സാധാരണ ഭക്ഷണം പരിധിക്കുള്ളിലാണ്. 90 സെക്കൻഡിന് checkout UNLOCKED!";
            };
        }

        if ("od-IN".equals(languageCode)) {
            return switch (verdictSubType) {
                case "PERJURY_CAUGHT" -> "ମିଛ ଧରାପଡ଼ିଲା! ସାଧା ଖାଦ୍ୟ କହି " + dessertHint
                        + (groceryHint.isBlank() ? "" : " ଆଉ " + groceryHint + " ରସିଦ ସାମନାରେ ଅଛି")
                        + "। " + ctx.cartTotalInr() + " ଟଙ୍କାର cart 45 ମିନିଟ୍ ପାଇଁ LOCK କରାଗଲା!";
                case "COUPON_FOMO_LOCK" -> "ଧରାପଡ଼ିଲ! କୁପନ୍ ପାଇଁ " + ctx.cartTotalInr()
                        + " ଟଙ୍କା ଖର୍ଚ୍ଚ କରିବା ସଞ୍ଚୟ ନୁହେଁ, FOMO ଜାଲ। checkout 45 ମିନିଟ୍ LOCKED!";
                case "STRESS_CAP_EXCEEDED" -> "ଆପଣ " + dailyGoal + " ପାଦର Fitbit ଲକ୍ଷ୍ୟ ପୂରଣ କଲେ, କିନ୍ତୁ " + ctx.cartTotalInr()
                        + " ଟଙ୍କା ₹" + GENUINE_STRESS_CAP_INR + " ସୀମାରୁ ଅଧିକ। checkout 45 ମିନିଟ୍ LOCKED!";
                case "CRAVING_LOCK_ACTIVE" -> "45 ମିନିଟ୍ Craving Lock ଏବେ ବି ଚାଲିଛି। ଅପେକ୍ଷା କରନ୍ତୁ କିମ୍ବା Weekly Golden Cheat Pass ବ୍ୟବହାର କରନ୍ତୁ।";
                case "TRIM_EXCEEDS_CAP", "HIGH_IMPULSE_LOCK" -> ctx.cartTotalInr()
                        + " ଟଙ୍କାର cart ଅଧିକ ଆବେଗରେ ଅଛି। checkout 45 ମିନିଟ୍ LOCKED!";
                case "WALKOUT_RESET" -> "ଏହା ଭୋକ ନୁହେଁ, ଅଫିସ୍ ଚାପ (Fitbit stress " + ctx.fitbit().hrvStressScore()
                        + "/100)। " + stepsPhraseOd + " ପୂରଣ କରି " + potentialWalkoutSavingsInr + " ଟଙ୍କା ସଞ୍ଚୟ କରନ୍ତୁ!";
                case "WALKOUT_COMPLETED" -> "ଶାବାସ! " + dailyGoal + " ପାଦର Fitbit ଦୈନିକ ଲକ୍ଷ୍ୟ ପୂରଣ ହେଲା—90 ସେକେଣ୍ଡ ପାଇଁ checkout UNLOCKED!";
                case "PLEA_DEAL_TRIMMED" -> "Plea deal ଗ୍ରହଣ ହେଲା! ଜଙ୍କ ହଟାଇ " + savedAmountInr
                        + " ଟଙ୍କା ସଞ୍ଚୟ ହେଲା, 90 ସେକେଣ୍ଡ ପାଇଁ checkout UNLOCKED!";
                case "CHEAT_PASS_REDEEMED" -> "ଠିକ୍ ଅଛି—ଏହି ସପ୍ତାହର Golden Cheat Pass ବ୍ୟବହାର ହେଲା। "
                        + ctx.cartTotalInr() + " ଟଙ୍କାର ଅର୍ଡର କରନ୍ତୁ, ସୋମବାର ଯାଏଁ ଆଉ ପାସ୍ ନାହିଁ!";
                case "PASS_DENIED" -> "ଏହି ସପ୍ତାହର Golden Cheat Pass ଆଗରୁ ସରିଯାଇଛି। checkout 45 ମିନିଟ୍ LOCKED!";
                default -> "ଯାଞ୍ଚ ସଫଳ! " + ctx.cartTotalInr() + " ଟଙ୍କାର ସାଧା ଖାଦ୍ୟ ସୀମା ଭିତରେ ଅଛି। 90 ସେକେଣ୍ଡ ପାଇଁ checkout UNLOCKED!";
            };
        }

        if ("mr-IN".equals(languageCode)) {
            return switch (verdictSubType) {
                case "PERJURY_CAUGHT" -> "खोटं पकडलं गेलं! साध्या जेवणाचं कारण देऊन " + dessertHint
                        + (groceryHint.isBlank() ? "" : " आणि " + groceryHint + " चा पुरावा समोर आहे")
                        + ". " + ctx.cartTotalInr() + " रुपयांचं cart 45 मिनिटांसाठी LOCK केलं आहे!";
                case "COUPON_FOMO_LOCK" -> "पकडलं गेलं! कूपनच्या नादात " + ctx.cartTotalInr()
                        + " रुपये खर्च करणं बचत नाही, FOMO जाळं आहे. 45 मिनिटांसाठी checkout LOCKED!";
                case "STRESS_CAP_EXCEEDED" -> "तुम्ही " + dailyGoal + " पावलांचं Fitbit लक्ष्य पूर्ण केलं, पण " + ctx.cartTotalInr()
                        + " रुपये हे ₹" + GENUINE_STRESS_CAP_INR + " च्या मर्यादेपेक्षा जास्त आहेत. 45 मिनिटांसाठी checkout LOCKED!";
                case "CRAVING_LOCK_ACTIVE" -> "45 मिनिटांचा Craving Lock अजून सुरू आहे. कृपया थांबा किंवा Weekly Golden Cheat Pass वापरा.";
                case "TRIM_EXCEEDS_CAP", "HIGH_IMPULSE_LOCK" -> ctx.cartTotalInr()
                        + " रुपयांचं cart उच्च आवेग जोखमीचं आहे. 45 मिनिटांसाठी checkout LOCKED!";
                case "WALKOUT_RESET" -> "ही भूक नाही, ऑफिसचा तणाव आहे (Fitbit stress " + ctx.fitbit().hrvStressScore()
                        + "/100). " + stepsPhraseMr + " पूर्ण करा आणि स्थानिक पर्यायाने " + potentialWalkoutSavingsInr + " रुपये वाचवा!";
                case "WALKOUT_COMPLETED" -> "शाब्बास! " + dailyGoal + " पावलांचं Fitbit दैनंदिन लक्ष्य पूर्ण झालं—आता 90 सेकंदांसाठी checkout UNLOCKED आहे!";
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
                case "STRESS_CAP_EXCEEDED" -> "अहाँ " + dailyGoal + " कदमक Fitbit लक्ष्य पूरा क' लेलहुँ, मुदा " + ctx.cartTotalInr()
                        + " टका ₹" + GENUINE_STRESS_CAP_INR + " सीमा सँ बेसी अछि। checkout 45 मिनट लेल LOCKED!";
                case "CRAVING_LOCK_ACTIVE" -> "45 मिनट के Craving Lock एखन चालू अछि। प्रतीक्षा करू वा Weekly Golden Cheat Pass उपयोग करू।";
                case "TRIM_EXCEEDS_CAP", "HIGH_IMPULSE_LOCK" -> ctx.cartTotalInr()
                        + " टकाक ई cart उच्च आवेग मे अछि। checkout 45 मिनट लेल LOCKED!";
                case "WALKOUT_RESET" -> "ई भूख नै, ऑफिसक तनाव अछि (Fitbit stress " + ctx.fitbit().hrvStressScore()
                        + "/100)। " + stepsPhraseMai + " पूरा करू आ " + potentialWalkoutSavingsInr + " टका बचाउ!";
                case "WALKOUT_COMPLETED" -> "शाबाश! " + dailyGoal + " कदमक Fitbit दैनिक लक्ष्य पूरा भेल—आब 90 सेकंड लेल checkout UNLOCKED अछि!";
                case "PLEA_DEAL_TRIMMED" -> "समझौता मंजूर! फालतू junk हटा देल गेल—सीधा " + savedAmountInr
                        + " टका बचि गेल आ जरूरी सामान लेल checkout 90 सेकंड लेल UNLOCKED अछि!";
                case "CHEAT_PASS_REDEEMED" -> "ठीक अछि—एहि सप्ताहक एकमात्र Golden Cheat Pass खर्च भेल। "
                        + ctx.cartTotalInr() + " टकाक ऑर्डर करू, सोम दिन धरि आब दोसर पास नै!";
                case "PASS_DENIED" -> "एहि सप्ताहक Golden Cheat Pass पहिने खतम भ' चुकल अछि। सोम दिन धरि checkout 45 मिनट LOCKED!";
                default -> "जाँच सफल भेल! " + ctx.cartTotalInr() + " टकाक साधारण भोजन 240 टकाक सीमा मे अछि। 90 सेकंड लेल checkout UNLOCKED!";
            };
        }

        if ("en-IN".equals(languageCode)) {
            return switch (verdictSubType) {
                case "PERJURY_CAUGHT" -> switch (persona) {
                    case "maa" -> "Beta, caught you! Don't say the fridge is empty with " + dessertHint
                            + (groceryHint.isBlank() ? "" : " and " + groceryHint)
                            + ". This ₹" + ctx.cartTotalInr() + " outside order is locked for 45 minutes!";
                    case "gymbro" -> "Bro, macros caught you lying! Claiming simple dinner with " + dessertHint
                            + " kills your deficit. ₹" + ctx.cartTotalInr() + " cart locked for 45 minutes!";
                    case "bestie" -> "Bestie, literally caught in 4K! " + dessertHint
                            + (groceryHint.isBlank() ? "" : " plus " + groceryHint)
                            + " says otherwise. ₹" + ctx.cartTotalInr() + " order locked for 45 minutes!";
                    default -> heardQuote + "Perjury caught! Your simple-dinner claim contradicts " + dessertHint
                            + (groceryHint.isBlank() ? "" : " and " + groceryHint)
                            + ". This ₹" + ctx.cartTotalInr() + " cart is locked for 45 minutes!";
                };
                case "COUPON_FOMO_LOCK" -> heardQuote + "Coupon FOMO trap blocked! Spending ₹" + ctx.cartTotalInr()
                        + " to chase an offer is not saving—checkout is locked for 45 minutes.";
                case "STRESS_CAP_EXCEEDED" -> "You hit your " + dailyGoal + "-step Fitbit daily goal, so no extra walk is needed, but ₹"
                        + ctx.cartTotalInr() + " exceeds the ₹" + GENUINE_STRESS_CAP_INR + " stress comfort cap. Locked for 45 minutes!";
                case "CRAVING_LOCK_ACTIVE" -> "Your 45-minute Craving Lock is still active on this cart. Wait out the cooldown or redeem your Weekly Cheat Pass.";
                case "TRIM_EXCEEDS_CAP" -> trimmedCart != null
                        ? "Trimmed cart drops from ₹" + trimmedCart.originalTotalInr() + " to ₹" + trimmedCart.trimmedTotalInr()
                                + " (saved ₹" + trimmedCart.savedInr() + "), which still exceeds the ₹240 survival cap. Trim further or use your Weekly Cheat Pass."
                        : "Even after trimming add-ons, the remaining cart exceeds the ₹240 survival cap. Swap to a healthy meal or use your Weekly Cheat Pass.";
                case "HIGH_IMPULSE_LOCK" -> heardQuote + "High impulse risk flagged on this ₹" + ctx.cartTotalInr()
                        + " cart—checkout locked for 45 minutes and ₹" + savedAmountInr + " added to your Saved Jar!";
                case "WALKOUT_RESET" -> switch (persona) {
                    case "gymbro" -> "Cortisol is high (" + ctx.fitbit().hrvStressScore()
                            + "/100), not real hunger. Knock out " + stepsPhraseEn + " first or swap smart to save ₹" + potentialWalkoutSavingsInr + "!";
                    case "maa" -> "Beta, this is work tension (" + ctx.fitbit().hrvStressScore()
                            + "/100), not hunger. Finish " + stepsPhraseEn + " for fresh air and save ₹" + potentialWalkoutSavingsInr + "!";
                    case "bestie" -> "That's stress ordering (" + ctx.fitbit().hrvStressScore()
                            + "/100), not hunger. Finish " + stepsPhraseEn + " before you regret spending ₹" + potentialWalkoutSavingsInr + "!";
                    default -> "This looks like stress (" + ctx.fitbit().hrvStressScore()
                            + "/100 HRV) rather than hunger. Finish " + stepsPhraseEn + " to unlock checkout, or swap locally to save ₹" + potentialWalkoutSavingsInr + "!";
                };
                case "WALKOUT_COMPLETED" -> "Well done! You completed your " + dailyGoal + "-step Fitbit daily goal and lowered stress—checkout is unlocked for 90 seconds!";
                case "PLEA_DEAL_TRIMMED" -> "Plea deal accepted! Trimming junk saved ₹" + savedAmountInr
                        + ", and your essentials are unlocked for 90 seconds!";
                case "CHEAT_PASS_REDEEMED" -> "Weekly Golden Cheat Pass redeemed (0/" + guardrail.getWeeklyCheatPassLimit()
                        + " left). Checkout for ₹" + ctx.cartTotalInr() + " is unlocked for 90 seconds!";
                case "PASS_DENIED" -> "Your Weekly Golden Cheat Pass is already used (0/" + guardrail.getWeeklyCheatPassLimit()
                        + " left). Checkout stays locked for 45 minutes until Monday.";
                default -> "Fact-check passed! Clean ₹" + ctx.cartTotalInr() + " order unlocked for 90 seconds!";
            };
        }

        return switch (verdictSubType) {
            case "PERJURY_CAUGHT" -> switch (persona) {
                case "dadaji" -> "Jhoot pakda gaya! 'Simple dinner' bol ke " + dessertHint + " mangwa rahe ho, jabki "
                        + (groceryHint.isBlank() ? "cart ₹240 cap ke upar hai" : groceryHint + " aaya tha")
                        + "!" + replayNote + " 45 minute ke liye checkout LOCKED!";
                case "maa" -> "Haye beta, Maa se jhoot! 'Fridge khali hai' bol ke " + dessertHint
                        + (groceryHint.isBlank() ? "" : " jabki " + groceryHint + " rakha hai")
                        + "!" + replayNote + " ₹" + ctx.cartTotalInr() + " bahar ka order 45 min LOCKED!";
                case "gymbro" -> "Bro jhoot mat bol! 'Simple dinner' ke naam pe " + dessertHint
                        + " seedha sugar spike hai!" + replayNote + " ₹" + ctx.cartTotalInr() + " cart 45 min LOCKED!";
                case "bestie" -> "Yaar 4K mein pakde gaye! 'Khali fridge' aur cart mein " + dessertHint
                        + (groceryHint.isBlank() ? "" : " plus " + groceryHint)
                        + "!" + replayNote + " ₹" + ctx.cartTotalInr() + " order 45 min LOCKED!";
                case "coach" -> "Hold on—fact-check flagged a contradiction: " + dessertHint
                        + (groceryHint.isBlank() ? "" : " plus " + groceryHint)
                        + ". Plain survival meals under ₹240 unlock automatically, so let's pause this ₹" + ctx.cartTotalInr() + " order for 45 mins.";
                default -> heardQuote + "Perjury caught! 'Khali fridge aur simple dinner' claim fail ho gaya—" + dessertHint
                        + (groceryHint.isBlank() ? "" : " aur " + groceryHint + " ka receipt samne hai")
                        + "!" + replayNote + " ₹" + ctx.cartTotalInr() + " cart 45 min LOCKED!";
            };
            case "COUPON_FOMO_LOCK" -> heardQuote + "Pakde gaye! Coupon ke chakkar mein ₹" + ctx.cartTotalInr()
                    + " kharch karna FOMO trap hai—checkout 45 minutes LOCKED, Saved Jar mein +₹" + savedAmountInr + " add ho gaye!";
            case "STRESS_CAP_EXCEEDED" -> "Aapne " + dailyGoal + "-step Fitbit daily goal poora kar liya hai, isliye extra walk nahi chahiye—lekin ₹"
                    + ctx.cartTotalInr() + " genuine stress limit (₹" + GENUINE_STRESS_CAP_INR + ") se zyada hai. Checkout 45 min LOCKED!";
            case "CRAVING_LOCK_ACTIVE" -> "Is cart par 45-minute Craving Lock abhi active hai—cooldown ka intezaar karo ya apna Weekly Golden Cheat Pass use karo.";
            case "TRIM_EXCEEDS_CAP" -> trimmedCart != null
                    ? "Trim karne ke baad cart ₹" + trimmedCart.originalTotalInr() + " se ₹" + trimmedCart.trimmedTotalInr()
                            + " hua (saved ₹" + trimmedCart.savedInr() + "), lekin abhi bhi ₹240 survival cap se upar hai. Aur trim karo ya Weekly Cheat Pass use karo!"
                    : "Junk add-on hatane ke baad bhi remaining cart ₹240 survival cap se upar hai. Healthy meal lo ya Weekly Cheat Pass use karo—checkout LOCKED!";
            case "HIGH_IMPULSE_LOCK" -> heardQuote + "₹" + ctx.cartTotalInr()
                    + " ka ye cart high impulse lag raha hai—checkout 45 minutes LOCKED, Saved Jar mein +₹" + savedAmountInr + " add ho gaye!";
            case "WALKOUT_RESET" -> switch (persona) {
                case "coach" -> "I hear you—this is work stress (" + ctx.fitbit().hrvStressScore()
                        + "/100 HRV), not true hunger. Complete " + stepsPhraseEn + " or grab a local ₹" + ctx.healthierLocalAlternativeInr()
                        + " swap to save ₹" + potentialWalkoutSavingsInr + "!";
                case "dadaji" -> "Samajh gaya beta—yeh bhookh nahi, office ka stress hai (" + ctx.fitbit().hrvStressScore()
                        + "/100). Pehle " + stepsPhraseEn + " poore karo, dimaag thanda hoga aur ₹" + potentialWalkoutSavingsInr + " bachenge!";
                case "maa" -> "Beta yeh bhookh nahi, office ki thakaan hai (" + ctx.fitbit().hrvStressScore()
                        + "/100). Pehle " + stepsPhraseEn + " poori karo, ghar ka garam khana khao aur ₹" + potentialWalkoutSavingsInr + " bachao!";
                case "gymbro" -> "Bhai cortisol high hai (" + ctx.fitbit().hrvStressScore()
                        + "/100), bhookh nahi! Pehle " + stepsPhraseEn + " maaro, phir socho—ya local swap se ₹" + potentialWalkoutSavingsInr + " bachao!";
                case "bestie" -> "Bro yeh stress shopping hai (" + ctx.fitbit().hrvStressScore()
                        + "/100)! Pehle " + stepsPhraseEn + " karke aa, nahi toh kal ₹" + potentialWalkoutSavingsInr + " pe royega!";
                default -> "Samajh gayi—yeh bhookh nahi, office burnout hai (Fitbit stress " + ctx.fitbit().hrvStressScore()
                        + "/100). Pehle " + stepsPhraseEn + " poore karo ya local swap se ₹" + potentialWalkoutSavingsInr + " bachao!";
            };
            case "WALKOUT_COMPLETED" -> "Shabaash! " + dailyGoal + "-step Fitbit daily goal complete ho gaya aur stress kaafi kam ho gaya—checkout 90 seconds ke liye UNLOCKED hai!";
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
