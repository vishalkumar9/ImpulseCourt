package com.impulsecourt.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.impulsecourt.entity.CourtCase;
import com.impulsecourt.entity.ExcuseReplayRecord;
import com.impulsecourt.entity.TelemetryEvent;
import com.impulsecourt.entity.UserGuardrailState;
import com.impulsecourt.preset.PresetCatalog;
import com.impulsecourt.preset.PresetCatalog.CartItem;
import com.impulsecourt.preset.PresetCatalog.CrossAppEvidence;
import com.impulsecourt.preset.PresetCatalog.FitbitSnapshot;
import com.impulsecourt.preset.PresetCatalog.ScenarioPreset;
import com.impulsecourt.repository.CourtCaseRepository;
import com.impulsecourt.repository.ExcuseReplayRecordRepository;
import com.impulsecourt.repository.TelemetryEventRepository;
import com.impulsecourt.repository.UserGuardrailStateRepository;
import com.impulsecourt.sarvam.SarvamAiClient;
import com.impulsecourt.sarvam.SarvamModels.ChatResult;
import com.impulsecourt.sarvam.SarvamModels.PrismResult;
import com.impulsecourt.sarvam.SarvamModels.TtsResult;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.temporal.WeekFields;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class CourtService {

    public static final String DEFAULT_USER_ID = "demo-user";
    public static final int DEFENSE_WINDOW_SECONDS = 100;

    private static final String PROSECUTOR_SYSTEM_PROMPT = """
            You are Judge Impulse, a sharp, witty, empathetic Indian courtroom prosecutor inside ImpulseCourt.
            Your job is to intercept an impulse food or quick-commerce checkout BEFORE payment.
            Respond in punchy, natural conversational language matching the target language, maximum 2 short sentences (under 48 words).
            STRICT FACTUAL GROUNDING: ONLY cite the exact app name, cart items, rupee amounts, Fitbit sleep/stress/steps, and Cross-App Receipts explicitly given in the prompt. NEVER invent or assume any receipt, restaurant, price, or app that is not explicitly listed.
            Challenge the user to defend this order in 100 seconds. Never preach; be crisp and human.
            """;

    private final PresetCatalog presetCatalog;
    private final SarvamAiClient sarvamAiClient;
    private final CourtCaseRepository courtCaseRepository;
    private final TelemetryEventRepository telemetryEventRepository;
    private final UserGuardrailStateRepository guardrailStateRepository;
    private final ExcuseReplayRecordRepository excuseReplayRecordRepository;
    private final ObjectMapper objectMapper;

    public CourtService(
            PresetCatalog presetCatalog,
            SarvamAiClient sarvamAiClient,
            CourtCaseRepository courtCaseRepository,
            TelemetryEventRepository telemetryEventRepository,
            UserGuardrailStateRepository guardrailStateRepository,
            ExcuseReplayRecordRepository excuseReplayRecordRepository,
            ObjectMapper objectMapper
    ) {
        this.presetCatalog = presetCatalog;
        this.sarvamAiClient = sarvamAiClient;
        this.courtCaseRepository = courtCaseRepository;
        this.telemetryEventRepository = telemetryEventRepository;
        this.guardrailStateRepository = guardrailStateRepository;
        this.excuseReplayRecordRepository = excuseReplayRecordRepository;
        this.objectMapper = objectMapper;
    }

    public record InterceptRequest(
            String presetId,
            String appName,
            String merchantName,
            String checkoutTimeLabel,
            Integer cartTotalInr,
            Double sleepHours,
            Integer hrvStressScore,
            Integer stepsToday,
            Integer dailyStepGoal,
            List<CartItem> customItems,
            List<CrossAppEvidence> customEvidence,
            String languageCode,
            String speaker,
            String persona
    ) {
        public InterceptRequest(
                String presetId,
                String appName,
                String merchantName,
                String checkoutTimeLabel,
                Integer cartTotalInr,
                Double sleepHours,
                Integer hrvStressScore,
                Integer stepsToday,
                List<CartItem> customItems,
                List<CrossAppEvidence> customEvidence,
                String languageCode,
                String speaker,
                String persona
        ) {
            this(presetId, appName, merchantName, checkoutTimeLabel, cartTotalInr, sleepHours,
                    hrvStressScore, stepsToday, null, customItems, customEvidence, languageCode, speaker, persona);
        }

        public InterceptRequest(
                String presetId,
                String appName,
                String merchantName,
                String checkoutTimeLabel,
                Integer cartTotalInr,
                Double sleepHours,
                Integer hrvStressScore,
                Integer stepsToday,
                List<CartItem> customItems,
                String languageCode,
                String speaker,
                String persona
        ) {
            this(presetId, appName, merchantName, checkoutTimeLabel, cartTotalInr, sleepHours,
                    hrvStressScore, stepsToday, null, customItems, null, languageCode, speaker, persona);
        }
    }

    public record InterceptCaseContext(
            String presetId,
            String appName,
            String merchantName,
            String checkoutTimeLabel,
            int cartTotalInr,
            int healthierLocalAlternativeInr,
            String suggestedAlternativeLabel,
            boolean cheatPassEligible,
            List<CartItem> items,
            FitbitSnapshot fitbit,
            List<CrossAppEvidence> crossAppEvidence
    ) {}

    public record GuardrailSummary(
            String userId,
            int weeklyCheatPassesRemaining,
            int weeklyCheatPassLimit,
            int totalSavedInr,
            int walkoutStreakCount,
            int impulsesBeatenCount,
            String cheatPassWeekKey,
            Map<String, Long> weeklyExcuseCounts
    ) {}

    public record InterceptResponse(
            String caseId,
            String presetId,
            String status,
            String appName,
            String merchantName,
            String checkoutTimeLabel,
            int cartTotalInr,
            int defenseWindowSeconds,
            int healthierLocalAlternativeInr,
            String suggestedAlternativeLabel,
            boolean cheatPassEligible,
            List<CartItem> items,
            FitbitSnapshot fitbit,
            List<CrossAppEvidence> crossAppEvidence,
            GuardrailSummary guardrailState,
            PrismResult prism,
            ChatResult prosecutorDialogue,
            TtsResult prosecutorAudio,
            long totalPipelineLatencyMs,
            Instant createdAt
    ) {}

    public record TelemetrySummary(
            int totalRecordedEvents,
            Map<String, Long> countByProduct,
            Map<String, Long> countByMode,
            Map<String, Double> averageLatencyMsByProduct,
            List<TelemetryEvent> recentEvents
    ) {}

    public InterceptResponse interceptCheckout(InterceptRequest request, String clientIp) {
        long pipelineStart = System.nanoTime();
        InterceptRequest effectiveRequest = request != null
                ? request
                : new InterceptRequest(null, null, null, null, null, null, null, null, null, null, null, null);

        ScenarioPreset preset = resolvePreset(effectiveRequest.presetId());
        boolean hasOverrides = hasCustomOverrides(effectiveRequest);
        String persona = normalizePersona(effectiveRequest.persona());
        String languageCode = normalizeLanguageCode(effectiveRequest.languageCode());

        String appName = firstNonBlank(effectiveRequest.appName(), preset.appName());
        String merchantName = firstNonBlank(effectiveRequest.merchantName(), preset.merchantName());
        String checkoutTime = firstNonBlank(effectiveRequest.checkoutTimeLabel(), preset.checkoutTimeLabel());
        List<CartItem> items = (effectiveRequest.customItems() != null && !effectiveRequest.customItems().isEmpty())
                ? effectiveRequest.customItems()
                : preset.items();
        List<CrossAppEvidence> evidence = effectiveRequest.customEvidence() != null
                ? effectiveRequest.customEvidence()
                : preset.crossAppEvidence();
        int cartTotal = (effectiveRequest.cartTotalInr() != null && effectiveRequest.cartTotalInr() > 0)
                ? effectiveRequest.cartTotalInr()
                : preset.totalInr();

        int effectiveDailyStepGoal = (effectiveRequest.dailyStepGoal() != null && effectiveRequest.dailyStepGoal() > 0)
                ? effectiveRequest.dailyStepGoal()
                : preset.fitbit().dailyStepGoal();
        double effectiveSleep = effectiveRequest.sleepHours() != null
                ? effectiveRequest.sleepHours()
                : preset.fitbit().sleepHours();
        int effectiveStress = effectiveRequest.hrvStressScore() != null
                ? effectiveRequest.hrvStressScore()
                : preset.fitbit().hrvStressScore();
        int effectiveSteps = effectiveRequest.stepsToday() != null
                ? effectiveRequest.stepsToday()
                : preset.fitbit().stepsToday();
        int effectiveRestingHr = hasOverrides
                ? (effectiveStress >= 70 ? 82 : 64)
                : preset.fitbit().restingHeartRateBpm();
        String effectiveBurnoutBanner = hasOverrides
                ? buildDynamicBurnoutBanner(effectiveSleep, effectiveStress, effectiveSteps)
                : preset.fitbit().burnoutBanner();
        int effectiveHealthierAlternativeInr = hasOverrides
                ? Math.min(120, Math.max(50, (int) Math.round(cartTotal * 0.25)))
                : preset.healthierLocalAlternativeInr();
        String effectiveSuggestedAlternativeLabel = hasOverrides
                ? buildDynamicSuggestedAlternative(effectiveHealthierAlternativeInr, evidence)
                : preset.suggestedAlternativeLabel();

        FitbitSnapshot fitbit = new FitbitSnapshot(
                effectiveSleep,
                effectiveStress,
                effectiveSteps,
                effectiveDailyStepGoal,
                effectiveRestingHr,
                effectiveBurnoutBanner
        );

        String caseId = "CASE-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String stateContext = buildCaseStateContext(
                hasOverrides ? "custom-scenario" : preset.id(),
                appName,
                merchantName,
                checkoutTime,
                cartTotal,
                items,
                fitbit,
                evidence
        );

        // 1. Sarvam Prism — System-1 probability evaluation
        PrismResult prism = sarvamAiClient.evaluateImpulseState(caseId, stateContext, clientIp);

        // 2. Sarvam 105B Conversations — Multilingual courtroom indictment (Hinglish / Maithili / Marathi)
        String userPrompt = "Active Persona: " + describePersona(persona) + "\n"
                + "Target Output Language: " + describeLanguage(languageCode) + "\n"
                + "Intercepted checkout context:\n" + stateContext
                + "\nSarvam Prism verdict signal: category=" + prism.impulseCategory()
                + ", urge_severity=" + prism.urgeSeverityScore() + "/4"
                + ", emotional_impulse_prob=" + prism.emotionalImpulseProbability()
                + "\nDeliver the opening prosecutor challenge now in the target output language.";

        String fallbackOpening = (!hasOverrides && "didi".equals(persona) && "hi-IN".equals(languageCode))
                ? preset.defaultProsecutorOpening()
                : buildPersonaFallbackOpening(persona, languageCode, appName, checkoutTime, cartTotal, fitbit, items, preset);

        ChatResult dialogue = sarvamAiClient.generateJudgeDialogue(
                caseId,
                buildProsecutorSystemPrompt(languageCode),
                userPrompt,
                fallbackOpening,
                clientIp
        );

        // 3. Bulbul v4 Flash — Synthesize persona-matched prosecutor opening voice
        // In live mode, key cache by exact generated dialogue text so audio ALWAYS matches fresh Sarvam 105B text!
        String resolvedSpeaker = sarvamAiClient.resolvePrimarySpeakerForPersona(effectiveRequest.speaker(), persona);
        String cacheKey = hasOverrides
                ? null
                : sarvamAiClient.isLiveEnabled()
                ? "opening-live:" + preset.id() + ":" + persona + ":" + languageCode + ":" + resolvedSpeaker + ":" + dialogue.content().hashCode()
                : "opening:" + preset.id() + ":" + persona + ":" + languageCode + ":" + resolvedSpeaker;

        TtsResult audio = sarvamAiClient.synthesizeJudgeVoice(
                caseId,
                dialogue.content(),
                languageCode,
                effectiveRequest.speaker(),
                persona,
                cacheKey,
                clientIp
        );

        Instant now = Instant.now();
        CourtCase courtCase = new CourtCase(
                caseId,
                preset.id(),
                appName,
                merchantName,
                cartTotal,
                "AWAITING_DEFENSE",
                prism.impulseCategory(),
                prism.urgeSeverityScore(),
                prism.emotionalImpulseProbability(),
                dialogue.content(),
                now
        );
        courtCase.setCaseContextJson(serializeContext(new InterceptCaseContext(
                preset.id(),
                appName,
                merchantName,
                checkoutTime,
                cartTotal,
                effectiveHealthierAlternativeInr,
                effectiveSuggestedAlternativeLabel,
                preset.cheatPassEligible(),
                items,
                fitbit,
                evidence
        )));
        courtCaseRepository.save(courtCase);

        GuardrailSummary guardrailSummary = toGuardrailSummary(getOrInitializeGuardrailState());
        long totalLatencyMs = Math.max(1L, (System.nanoTime() - pipelineStart) / 1_000_000L);

        return new InterceptResponse(
                caseId,
                preset.id(),
                "AWAITING_DEFENSE",
                appName,
                merchantName,
                checkoutTime,
                cartTotal,
                DEFENSE_WINDOW_SECONDS,
                effectiveHealthierAlternativeInr,
                effectiveSuggestedAlternativeLabel,
                preset.cheatPassEligible(),
                items,
                fitbit,
                evidence,
                guardrailSummary,
                prism,
                dialogue,
                audio,
                totalLatencyMs,
                now
        );
    }

    public List<CourtCase> listRecentCases() {
        return courtCaseRepository.findTop20ByOrderByCreatedAtDesc();
    }

    public UserGuardrailState getOrInitializeGuardrailState() {
        String currentWeekKey = currentIsoWeekKey();
        UserGuardrailState state = guardrailStateRepository.findById(DEFAULT_USER_ID)
                .orElseGet(() -> {
                    UserGuardrailState created = new UserGuardrailState(DEFAULT_USER_ID, 1, 1, 0, 0, Instant.now());
                    created.setCheatPassWeekKey(currentWeekKey);
                    return guardrailStateRepository.save(created);
                });

        // Automatic Monday weekly reset for the 1/Week Golden Cheat/Party Pass
        if (state.getCheatPassWeekKey() == null || !currentWeekKey.equals(state.getCheatPassWeekKey())) {
            state.setCheatPassWeekKey(currentWeekKey);
            if (state.getWeeklyCheatPassLimit() <= 0) {
                state.setWeeklyCheatPassLimit(1);
            }
            if (state.getWeeklyCheatPassesRemaining() < state.getWeeklyCheatPassLimit()) {
                state.setWeeklyCheatPassesRemaining(state.getWeeklyCheatPassLimit());
            }
            state.setUpdatedAt(Instant.now());
            state = guardrailStateRepository.save(state);
        }
        return state;
    }

    public GuardrailSummary toGuardrailSummary(UserGuardrailState guardrail) {
        Instant sevenDaysAgo = Instant.now().minus(7, ChronoUnit.DAYS);
        List<ExcuseReplayRecord> recentExcuses = excuseReplayRecordRepository
                .findByUserIdAndCreatedAtAfterOrderByCreatedAtDesc(guardrail.getUserId(), sevenDaysAgo);
        Map<String, Long> excuseCounts = recentExcuses.stream()
                .collect(Collectors.groupingBy(
                        ExcuseReplayRecord::getExcuseType,
                        LinkedHashMap::new,
                        Collectors.counting()
                ));

        return new GuardrailSummary(
                guardrail.getUserId(),
                guardrail.getWeeklyCheatPassesRemaining(),
                guardrail.getWeeklyCheatPassLimit(),
                guardrail.getTotalSavedInr(),
                guardrail.getWalkoutStreakCount(),
                guardrail.getImpulsesBeatenCount(),
                guardrail.getCheatPassWeekKey(),
                excuseCounts
        );
    }

    public TelemetrySummary getTelemetrySummary() {
        List<TelemetryEvent> recent = telemetryEventRepository.findTop50ByOrderByCreatedAtDesc();
        Map<String, Long> byProduct = recent.stream()
                .collect(Collectors.groupingBy(TelemetryEvent::getSarvamProduct, LinkedHashMap::new, Collectors.counting()));
        Map<String, Long> byMode = recent.stream()
                .collect(Collectors.groupingBy(TelemetryEvent::getExecutionMode, LinkedHashMap::new, Collectors.counting()));
        Map<String, Double> avgLatency = recent.stream()
                .collect(Collectors.groupingBy(
                        TelemetryEvent::getSarvamProduct,
                        LinkedHashMap::new,
                        Collectors.averagingLong(TelemetryEvent::getLatencyMs)
                ));
        avgLatency.replaceAll((k, v) -> Math.round(v * 10.0) / 10.0);
        return new TelemetrySummary(recent.size(), byProduct, byMode, avgLatency, recent);
    }

    public static String currentIsoWeekKey() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        WeekFields wf = WeekFields.ISO;
        return String.format("%d-W%02d", today.get(wf.weekBasedYear()), today.get(wf.weekOfWeekBasedYear()));
    }

    public record PersonaSpec(
            String id,
            String name,
            String tagline,
            String gender,
            String defaultSpeaker
    ) {}

    public record VoiceLanguageSpec(
            String code,
            String name,
            String nativeLabel,
            String bulbulLanguageCode
    ) {}

    public List<PersonaSpec> listPersonas() {
        return List.of(
                new PersonaSpec("didi", "Forensic CA Didi", "Sharp rupee & receipt auditor", "Female",
                        sarvamAiClient.resolvePrimarySpeakerForPersona(null, "didi")),
                new PersonaSpec("dadaji", "Strict Dadaji", "Stern, blunt waste-free elder", "Male",
                        sarvamAiClient.resolvePrimarySpeakerForPersona(null, "dadaji")),
                new PersonaSpec("maa", "Indian Mom (Maa)", "Dramatic ghar-ka-khana guilt trip", "Female",
                        sarvamAiClient.resolvePrimarySpeakerForPersona(null, "maa")),
                new PersonaSpec("gymbro", "Gym & Macro Coach", "Roasts sugar spikes & low protein", "Male",
                        sarvamAiClient.resolvePrimarySpeakerForPersona(null, "gymbro")),
                new PersonaSpec("bestie", "Sarcastic Bestie", "Brutally honest broke-by-20th roast", "Neutral",
                        sarvamAiClient.resolvePrimarySpeakerForPersona(null, "bestie")),
                new PersonaSpec("coach", "Walk-Out Coach", "Calm HRV stress & step-reset guide", "Female",
                        sarvamAiClient.resolvePrimarySpeakerForPersona(null, "coach"))
        );
    }

    public List<VoiceLanguageSpec> listVoiceLanguages() {
        return List.of(
                new VoiceLanguageSpec("hi-IN", "Hinglish / Hindi", "हिन्दी / Hinglish", "hi-IN"),
                new VoiceLanguageSpec("en-IN", "Indian English", "English (India)", "en-IN"),
                new VoiceLanguageSpec("gu-IN", "Gujarati", "ગુજરાતી", "gu-IN"),
                new VoiceLanguageSpec("ta-IN", "Tamil", "தமிழ்", "ta-IN"),
                new VoiceLanguageSpec("kn-IN", "Kannada", "ಕನ್ನಡ", "kn-IN"),
                new VoiceLanguageSpec("te-IN", "Telugu", "తెలుగు", "te-IN"),
                new VoiceLanguageSpec("bn-IN", "Bengali", "বাংলা", "bn-IN"),
                new VoiceLanguageSpec("pa-IN", "Punjabi", "ਪੰਜਾਬੀ", "pa-IN"),
                new VoiceLanguageSpec("mr-IN", "Marathi", "मराठी", "mr-IN"),
                new VoiceLanguageSpec("ml-IN", "Malayalam", "മലയാളം", "ml-IN"),
                new VoiceLanguageSpec("od-IN", "Odia", "ଓଡ଼ିଆ", "od-IN"),
                new VoiceLanguageSpec("mai-IN", "Maithili", "मैथिली", "hi-IN")
        );
    }

    public static String normalizePersona(String rawPersona) {
        if (rawPersona == null || rawPersona.isBlank()) {
            return "didi";
        }
        String p = rawPersona.trim().toLowerCase(Locale.ROOT);
        if (p.contains("maa") || p.contains("mom") || p.contains("mummy")
                || p.contains("mother") || p.contains("amma") || p.contains("ammi")) {
            return "maa";
        }
        if (p.contains("gymbro") || p.contains("gym") || p.contains("fitness")
                || p.contains("macro") || p.contains("nutrition")) {
            return "gymbro";
        }
        if (p.contains("bestie") || p.contains("friend") || p.contains("sarcastic")
                || p.contains("yaar") || p.contains("bro")) {
            return "bestie";
        }
        if (p.contains("dadaji") || p.contains("strict") || p.contains("grandpa") || p.contains("dada")) {
            return "dadaji";
        }
        if (p.contains("coach") || p.contains("walk")) {
            return "coach";
        }
        return "didi";
    }

    public static String describePersona(String persona) {
        return switch (normalizePersona(persona)) {
            case "dadaji" -> "Strict Indian Dadaji (elderly male grandfather) — blunt, witty, zero tolerance for wasted delivery fees and midnight junk; use warm stern grandfather male tone and grammar";
            case "maa" -> "Loving-yet-dramatic Indian Mother (Maa) — warm emotional guilt-trip using affectionate feminine grammar (e.g. 'beta', 'ghar mein khana bana hai'), questioning outside oil, late-night digestion, and wasted rupees";
            case "gymbro" -> "High-energy Indian Gym & Nutrition Coach (male tone) — upbeat fitness coach who calls out refined sugar spikes, junk calories, missing protein macros, sleep debt, and incomplete Fitbit step goals";
            case "bestie" -> "Brutally honest, sarcastic Indian Best Friend — witty casual peer tone who teases midnight FOMO spending, being broke by the 20th of the month, and recycled excuses";
            case "coach" -> "Empathetic Walk-Out Coach — warm, calm, practical, science-backed focus on sleep, HRV stress, and fresh-air resets";
            default -> "Forensic CA Didi (sharp female Chartered Accountant older sister) — witty female Indian auditor using feminine Hindi/Marathi grammar (e.g. 'main bol rahi hoon', 'lock kar dungi') who quotes exact rupees, surge fees, and cross-app receipts";
        };
    }

    public static String buildCaseStateContext(
            String presetId,
            String appName,
            String merchantName,
            String checkoutTime,
            int cartTotal,
            List<CartItem> items,
            FitbitSnapshot fitbit,
            List<CrossAppEvidence> evidence
    ) {
        String itemText = items.stream()
                .map(i -> i.name() + " x" + i.quantity() + " (Rs." + i.priceInr() + ", tag=" + i.tag() + ")")
                .collect(Collectors.joining("; "));
        String evidenceText = evidence.stream()
                .map(e -> e.sourceApp() + " " + e.timeAgoLabel() + ": " + e.summary() + " " + e.items())
                .collect(Collectors.joining(" | "));
        boolean healthyOrder = CourtroomService.isHealthyFoodCart(items);
        return "preset=" + presetId
                + " | app=" + appName
                + " | merchant=" + merchantName
                + " | time=" + checkoutTime
                + " | total_inr=" + cartTotal
                + " | healthy_order=" + healthyOrder
                + " | items=[" + itemText + "]"
                + " | fitbit={sleep_hours=" + fitbit.sleepHours()
                + ", hrv_stress=" + fitbit.hrvStressScore()
                + ", steps=" + fitbit.stepsToday()
                + ", daily_step_goal=" + fitbit.dailyStepGoal()
                + ", remaining_steps=" + fitbit.remainingStepsForGoal() + "}"
                + " | cross_app_evidence=[" + evidenceText + "]";
    }

    private ScenarioPreset resolvePreset(String presetId) {
        if (presetId == null || presetId.isBlank()) {
            return presetCatalog.getDefaultPreset();
        }
        return presetCatalog.findById(presetId)
                .orElseThrow(() -> new NoSuchElementException("Unknown scenario preset: " + presetId));
    }

    private static boolean hasCustomOverrides(InterceptRequest req) {
        return (req.appName() != null && !req.appName().isBlank())
                || (req.merchantName() != null && !req.merchantName().isBlank())
                || (req.checkoutTimeLabel() != null && !req.checkoutTimeLabel().isBlank())
                || req.cartTotalInr() != null
                || req.sleepHours() != null
                || req.hrvStressScore() != null
                || req.stepsToday() != null
                || req.dailyStepGoal() != null
                || (req.customItems() != null && !req.customItems().isEmpty())
                || req.customEvidence() != null;
    }

    public static String normalizeLanguageCode(String rawLanguageCode) {
        if (rawLanguageCode == null || rawLanguageCode.isBlank()) {
            return "hi-IN";
        }
        String trimmed = rawLanguageCode.trim();
        return switch (trimmed.toLowerCase(Locale.ROOT)) {
            case "gu-in", "gu", "gujarati", "gujrati" -> "gu-IN";
            case "ta-in", "ta", "tamil" -> "ta-IN";
            case "kn-in", "kn", "kannada" -> "kn-IN";
            case "te-in", "te", "telugu", "telgu" -> "te-IN";
            case "bn-in", "bn", "bengali", "bangla" -> "bn-IN";
            case "pa-in", "pa", "punjabi" -> "pa-IN";
            case "mr-in", "mr", "marathi" -> "mr-IN";
            case "ml-in", "ml", "malayalam" -> "ml-IN";
            case "od-in", "od", "or-in", "or", "odia", "oriya" -> "od-IN";
            case "mai-in", "mai", "maithili" -> "mai-IN";
            case "en-in", "en", "english" -> "en-IN";
            default -> "hi-IN";
        };
    }

    public static String describeLanguage(String languageCode) {
        return switch (normalizeLanguageCode(languageCode)) {
            case "gu-IN" -> "Gujarati (gu-IN) in natural conversational Gujarati script (code-mixed with app terms like Swiggy, Zomato, Zepto, Fitbit, stress, seconds)";
            case "ta-IN" -> "Tamil (ta-IN) in natural conversational Tamil script (code-mixed with app terms like Swiggy, Zomato, Zepto, Fitbit, stress, seconds)";
            case "kn-IN" -> "Kannada (kn-IN) in natural conversational Kannada script (code-mixed with app terms like Swiggy, Zomato, Zepto, Fitbit, stress, seconds)";
            case "te-IN" -> "Telugu (te-IN) in natural conversational Telugu script (code-mixed with app terms like Swiggy, Zomato, Zepto, Fitbit, stress, seconds)";
            case "bn-IN" -> "Bengali (bn-IN) in natural conversational Bengali script (code-mixed with app terms like Swiggy, Zomato, Zepto, Fitbit, stress, seconds)";
            case "pa-IN" -> "Punjabi (pa-IN) in natural conversational Gurmukhi script (code-mixed with app terms like Swiggy, Zomato, Zepto, Fitbit, stress, seconds)";
            case "mr-IN" -> "Marathi (mr-IN) in natural conversational Devanagari script (code-mixed with common English words like Swiggy, Fitbit, stress, seconds)";
            case "ml-IN" -> "Malayalam (ml-IN) in natural conversational Malayalam script (code-mixed with app terms like Swiggy, Zomato, Zepto, Fitbit, stress, seconds)";
            case "od-IN" -> "Odia (od-IN) in natural conversational Odia script (code-mixed with app terms like Swiggy, Zomato, Zepto, Fitbit, stress, seconds)";
            case "mai-IN" -> "Maithili (mai-IN) in authentic conversational Devanagari script (using genuine Maithili grammar like अहाँक, टकाक, अछि, नै, कोना, बताउ, code-mixed with app names like Swiggy, Fitbit, stress)";
            case "en-IN" -> "Crisp Indian English (en-IN)";
            default -> "Punchy Hinglish (hi-IN — natural Indian English + Hindi words in Roman script)";
        };
    }

    public static String buildLanguageStyleDirective(String languageCode) {
        return switch (normalizeLanguageCode(languageCode)) {
            case "gu-IN" -> """
                    Respond STRICTLY in natural, sharp, witty conversational Gujarati written in Gujarati script
                    (you may keep app/tech terms like Swiggy, Zomato, Zepto, Fitbit, stress, seconds in English).
                    Write spoken currency and time words naturally in Gujarati ('રૂપિયા', 'કલાક', 'સેકન્ડ') using ONLY the exact numbers from the current cart/Fitbit context.
                    """;
            case "ta-IN" -> """
                    Respond STRICTLY in natural, sharp, witty conversational Tamil written in Tamil script
                    (you may keep app/tech terms like Swiggy, Zomato, Zepto, Fitbit, stress, seconds in English).
                    Write spoken currency and time words naturally in Tamil ('ரூபாய்', 'மணி நேரம்', 'வினாடிகள்') using ONLY the exact numbers from the current cart/Fitbit context.
                    """;
            case "kn-IN" -> """
                    Respond STRICTLY in natural, sharp, witty conversational Kannada written in Kannada script
                    (you may keep app/tech terms like Swiggy, Zomato, Zepto, Fitbit, stress, seconds in English).
                    Write spoken currency and time words naturally in Kannada ('ರೂಪಾಯಿ', 'ಗಂಟೆ', 'ಸೆಕೆಂಡ್') using ONLY the exact numbers from the current cart/Fitbit context.
                    """;
            case "te-IN" -> """
                    Respond STRICTLY in natural, sharp, witty conversational Telugu written in Telugu script
                    (you may keep app/tech terms like Swiggy, Zomato, Zepto, Fitbit, stress, seconds in English).
                    Write spoken currency and time words naturally in Telugu ('రూపాయలు', 'గంటలు', 'సెకన్లు') using ONLY the exact numbers from the current cart/Fitbit context.
                    """;
            case "bn-IN" -> """
                    Respond STRICTLY in natural, sharp, witty conversational Bengali written in Bengali script
                    (you may keep app/tech terms like Swiggy, Zomato, Zepto, Fitbit, stress, seconds in English).
                    Write spoken currency and time words naturally in Bengali ('টাকা', 'ঘণ্টা', 'সেকেন্ড') using ONLY the exact numbers from the current cart/Fitbit context.
                    """;
            case "pa-IN" -> """
                    Respond STRICTLY in natural, sharp, witty conversational Punjabi written in Gurmukhi script
                    (you may keep app/tech terms like Swiggy, Zomato, Zepto, Fitbit, stress, seconds in English).
                    Write spoken currency and time words naturally in Punjabi ('ਰੁਪਏ', 'ਘੰਟੇ', 'ਸਕਿੰਟ') using ONLY the exact numbers from the current cart/Fitbit context.
                    """;
            case "mr-IN" -> """
                    Respond STRICTLY in natural, sharp, witty conversational Marathi written in Devanagari script
                    (you may keep app/tech terms like Swiggy, Zomato, Zepto, Fitbit, stress, seconds in English).
                    Write spoken currency and time words naturally in Marathi ('रुपये', 'तास', 'सेकंद') using ONLY the exact numbers from the current cart/Fitbit context.
                    """;
            case "ml-IN" -> """
                    Respond STRICTLY in natural, sharp, witty conversational Malayalam written in Malayalam script
                    (you may keep app/tech terms like Swiggy, Zomato, Zepto, Fitbit, stress, seconds in English).
                    Write spoken currency and time words naturally in Malayalam ('രൂപ', 'മണിക്കൂർ', 'സെക്കൻഡ്') using ONLY the exact numbers from the current cart/Fitbit context.
                    """;
            case "od-IN" -> """
                    Respond STRICTLY in natural, sharp, witty conversational Odia written in Odia script
                    (you may keep app/tech terms like Swiggy, Zomato, Zepto, Fitbit, stress, seconds in English).
                    Write spoken currency and time words naturally in Odia ('ଟଙ୍କା', 'ଘଣ୍ଟା', 'ସେକେଣ୍ଡ') using ONLY the exact numbers from the current cart/Fitbit context.
                    """;
            case "mai-IN" -> """
                    Respond STRICTLY in authentic, witty conversational Maithili written in Devanagari script
                    (use genuine Maithili words & verbs such as अहाँक, टकाक, अछि, नै, कोना, बताउ, मंगबैत; keep app/tech names like Swiggy, Zomato, Zepto, Fitbit, stress in English).
                    Write spoken currency and time words naturally in Maithili ('टका', 'घंटा', 'सेकंड') using ONLY the exact numbers from the current cart/Fitbit context.
                    """;
            case "en-IN" -> """
                    Respond STRICTLY in crisp, witty Indian English.
                    Write spoken currency and time words naturally ('rupees', 'hours', 'seconds') using ONLY the exact numbers from the current cart/Fitbit context.
                    """;
            default -> """
                    Respond in punchy Hinglish (natural Indian English + Hindi words in Roman script).
                    Write spoken currency and time words naturally ('rupaye', 'ghante', 'seconds') using ONLY the exact numbers from the current cart/Fitbit context.
                    """;
        };
    }

    private static String buildProsecutorSystemPrompt(String languageCode) {
        return PROSECUTOR_SYSTEM_PROMPT + "\nLANGUAGE REQUIREMENT:\n" + buildLanguageStyleDirective(languageCode);
    }

    private static String buildPersonaFallbackOpening(
            String persona,
            String languageCode,
            String appName,
            String checkoutTime,
            int cartTotal,
            FitbitSnapshot fitbit,
            List<CartItem> items,
            ScenarioPreset preset
    ) {
        String firstItem = items.isEmpty() ? "cart" : items.get(0).name();
        String lang = normalizeLanguageCode(languageCode);
        String personaTag = switch (persona) {
            case "maa" -> "Maa";
            case "gymbro" -> "Gym Coach";
            case "bestie" -> "Bestie";
            case "dadaji" -> "Dadaji";
            case "coach" -> "Coach";
            default -> "CA Didi";
        };
        return switch (lang) {
            case "gu-IN" -> String.format(
                    "[%s] %s વાગ્યે %s પર %d રૂપિયાનું %s? Fitbit પર stress %d/100 અને ઊંઘ ફક્ત %.1f કલાક છે—100 સેકન્ડમાં તમારો બચાવ સાબિત કરો!",
                    personaTag, checkoutTime, appName, cartTotal, firstItem, fitbit.hrvStressScore(), fitbit.sleepHours()
            );
            case "ta-IN" -> String.format(
                    "[%s] %s மணிக்கு %s-இல் %d ரூபாய்க்கு %s ஆர்டரா? Fitbit-இல் stress %d/100 மற்றும் தூக்கம் வெறும் %.1f மணி நேரம்—100 வினாடிகளில் உன் பக்கத்தை நிரூபி!",
                    personaTag, checkoutTime, appName, cartTotal, firstItem, fitbit.hrvStressScore(), fitbit.sleepHours()
            );
            case "kn-IN" -> String.format(
                    "[%s] %s ಕ್ಕೆ %s ನಲ್ಲಿ %d ರೂಪಾಯಿಯ %s ಆರ್ಡರ್? Fitbit ನಲ್ಲಿ stress %d/100 ಮತ್ತು ನಿದ್ರೆ ಕೇವಲ %.1f ಗಂಟೆ—100 ಸೆಕೆಂಡ್‌ಗಳಲ್ಲಿ ನಿನ್ನ ಕಾರಣ ಸಾಬೀತುಪಡಿಸು!",
                    personaTag, checkoutTime, appName, cartTotal, firstItem, fitbit.hrvStressScore(), fitbit.sleepHours()
            );
            case "te-IN" -> String.format(
                    "[%s] %s గంటలకు %s లో %d రూపాయల %s ఆర్డరా? Fitbit లో stress %d/100 మరియు నిద్ర కేవలం %.1f గంటలు—100 సెకన్లలో నీ కారణం నిరూపించు!",
                    personaTag, checkoutTime, appName, cartTotal, firstItem, fitbit.hrvStressScore(), fitbit.sleepHours()
            );
            case "bn-IN" -> String.format(
                    "[%s] %s টায় %s থেকে %d টাকার %s অর্ডার? Fitbit-এ stress %d/100 আর ঘুম মাত্র %.1f ঘণ্টা—100 সেকেন্ডে তোমার যুক্তি প্রমাণ করো!",
                    personaTag, checkoutTime, appName, cartTotal, firstItem, fitbit.hrvStressScore(), fitbit.sleepHours()
            );
            case "pa-IN" -> String.format(
                    "[%s] %s ਵਜੇ %s ਤੋਂ %d ਰੁਪਏ ਦਾ %s ਆਰਡਰ? Fitbit 'ਤੇ stress %d/100 ਤੇ ਨੀਂਦ ਸਿਰਫ਼ %.1f ਘੰਟੇ—100 ਸਕਿੰਟਾਂ ਵਿੱਚ ਆਪਣਾ ਕਾਰਨ ਸਾਬਤ ਕਰੋ!",
                    personaTag, checkoutTime, appName, cartTotal, firstItem, fitbit.hrvStressScore(), fitbit.sleepHours()
            );
            case "mr-IN" -> String.format(
                    "ऑर्डर, ऑर्डर! %s वाजता %s वर %d रुपयांची %s ऑर्डर? Fitbit वर stress %d/100 आणि झोप फक्त %.1f तास आहे—100 सेकंदांत तुझा बचाव सिद्ध कर!",
                    checkoutTime, appName, cartTotal, firstItem, fitbit.hrvStressScore(), fitbit.sleepHours()
            );
            case "ml-IN" -> String.format(
                    "[%s] %s-ന് %s-ൽ നിന്ന് %d രൂപയുടെ %s ഓർഡറോ? Fitbit-ൽ stress %d/100 ഉം ഉറക്കം വെറും %.1f മണിക്കൂറും ആണ്—100 സെക്കൻഡിനുള്ളിൽ നിന്റെ കാരണം തെളിയിക്കൂ!",
                    personaTag, checkoutTime, appName, cartTotal, firstItem, fitbit.hrvStressScore(), fitbit.sleepHours()
            );
            case "od-IN" -> String.format(
                    "[%s] %s ସମୟରେ %s ରୁ %d ଟଙ୍କାର %s ଅର୍ଡର? Fitbit ରେ stress %d/100 ଆଉ ନିଦ ମାତ୍ର %.1f ଘଣ୍ଟା—100 ସେକେଣ୍ଡରେ ତୁମର କାରଣ ପ୍ରମାଣ କର!",
                    personaTag, checkoutTime, appName, cartTotal, firstItem, fitbit.hrvStressScore(), fitbit.sleepHours()
            );
            case "mai-IN" -> String.format(
                    "ऑर्डर, ऑर्डर! %s बजे %s पर %d टकाक %s ऑर्डर? अहाँक Fitbit पर stress %d/100 आ नींद मात्र %.1f घंटा अछि—100 सेकंड मे अपन पक्ष साबित करू!",
                    checkoutTime, appName, cartTotal, firstItem, fitbit.hrvStressScore(), fitbit.sleepHours()
            );
            case "en-IN" -> switch (persona) {
                case "dadaji" -> String.format(
                        "Ordering %s for ₹%d on %s at %s?! Your Fitbit shows %.1fh sleep and %d/100 stress—check the kitchen first or defend this spend in 100 seconds!",
                        firstItem, cartTotal, appName, checkoutTime, fitbit.sleepHours(), fitbit.hrvStressScore()
                );
                case "maa" -> String.format(
                        "Beta, %s for ₹%d on %s at %s?! I cooked food at home and you slept just %.1fh (stress %d/100)—explain this outside oil in 100 seconds!",
                        firstItem, cartTotal, appName, checkoutTime, fitbit.sleepHours(), fitbit.hrvStressScore()
                );
                case "gymbro" -> String.format(
                        "Bro, put the phone down! %s for ₹%d on %s at %s with %.1fh sleep and %d/100 stress? Justify the sugar spike and missing protein in 100 seconds!",
                        firstItem, cartTotal, appName, checkoutTime, fitbit.sleepHours(), fitbit.hrvStressScore()
                );
                case "bestie" -> String.format(
                        "Bestie, be serious—₹%d for %s on %s at %s when it is not even payday? With %d/100 stress and %.1fh sleep, defend this impulse in 100 seconds!",
                        cartTotal, firstItem, appName, checkoutTime, fitbit.hrvStressScore(), fitbit.sleepHours()
                );
                case "coach" -> String.format(
                        "Pause for 100 seconds—your Fitbit shows %.1fh sleep and %d/100 HRV stress while checking out ₹%d on %s (%s). Tell me out loud: is this genuine hunger or fatigue?",
                        fitbit.sleepHours(), fitbit.hrvStressScore(), cartTotal, appName, firstItem
                );
                default -> String.format(
                        "Order, order! Checking out %s for ₹%d on %s at %s? Your Fitbit shows %.1fh sleep and %d/100 stress—you have 100 seconds to prove your case!",
                        firstItem, cartTotal, appName, checkoutTime, fitbit.sleepHours(), fitbit.hrvStressScore()
                );
            };
            default -> switch (persona) {
                case "dadaji" -> String.format(
                        "%s baje %s se ₹%d ka %s?! Fitbit pe sirf %.1fh neend aur stress %d/100 dikh raha hai—ghar ka fridge check kiya ya seedha paisa phoonkna hai? 100 seconds mein jawab do!",
                        checkoutTime, appName, cartTotal, firstItem, fitbit.sleepHours(), fitbit.hrvStressScore()
                );
                case "maa" -> String.format(
                        "Haye beta, %s baje %s se ₹%d ka bahar ka %s?! Ghar mein khana rakha hai aur tumhari neend sirf %.1fh (stress %d/100)—100 seconds mein batao yeh kya zid hai!",
                        checkoutTime, appName, cartTotal, firstItem, fitbit.sleepHours(), fitbit.hrvStressScore()
                );
                case "gymbro" -> String.format(
                        "Bhai ruk ja! %s baje %s pe ₹%d ka %s? Neend %.1fh aur stress %d/100 hai—protein kahan hai aur is sugar spike ka kya plan hai? 100 seconds mein defend kar!",
                        checkoutTime, appName, cartTotal, firstItem, fitbit.sleepHours(), fitbit.hrvStressScore()
                );
                case "bestie" -> String.format(
                        "Yaar seriously? %s baje %s pe ₹%d ka %s aur mahine ki 20 tareekh bhi nahi aayi! Stress %d/100 aur neend %.1fh—100 seconds mein bol kya bahana hai?",
                        checkoutTime, appName, cartTotal, firstItem, fitbit.hrvStressScore(), fitbit.sleepHours()
                );
                case "coach" -> String.format(
                        "Pause for 100 seconds—your Fitbit shows %.1fh sleep and %d/100 HRV stress while checking out ₹%d on %s (%s). Tell me out loud: is this genuine hunger or fatigue?",
                        fitbit.sleepHours(), fitbit.hrvStressScore(), cartTotal, appName, firstItem
                );
                default -> preset != null && items.equals(preset.items()) && cartTotal == preset.totalInr()
                        ? preset.defaultProsecutorOpening()
                        : String.format(
                        "Order, order! %s pe %s baje ₹%d ka %s checkout? Fitbit stress %d/100 hai aur sleep sirf %.1fh—100 seconds hain, apna case prove karo!",
                        appName, checkoutTime, cartTotal, firstItem, fitbit.hrvStressScore(), fitbit.sleepHours()
                );
            };
        };
    }

    private String serializeContext(InterceptCaseContext context) {
        try {
            return objectMapper.writeValueAsString(context);
        } catch (JsonProcessingException ex) {
            return null;
        }
    }

    private static String buildDynamicBurnoutBanner(double sleepHours, int hrvStressScore, int stepsToday) {
        if (hrvStressScore >= 70 && sleepHours < 5.5) {
            return String.format(Locale.ROOT, "Severe sleep debt (%.1fh) + elevated stress (%d/100)", sleepHours, hrvStressScore);
        }
        if (hrvStressScore >= 70) {
            return String.format(Locale.ROOT, "Elevated HRV stress (%d/100) with %.1fh sleep & %,d steps", hrvStressScore, sleepHours, stepsToday);
        }
        if (sleepHours < 5.5) {
            return String.format(Locale.ROOT, "Sleep debt detected (%.1fh sleep, Stress %d/100)", sleepHours, hrvStressScore);
        }
        return String.format(Locale.ROOT, "Recovered & balanced (%.1fh sleep, %,d steps, Stress %d/100)", sleepHours, stepsToday, hrvStressScore);
    }

    private static String buildDynamicSuggestedAlternative(int localAlternativeInr, List<CrossAppEvidence> evidence) {
        if (evidence != null) {
            for (CrossAppEvidence e : evidence) {
                if (e != null && e.sourceApp() != null) {
                    String app = e.sourceApp().toLowerCase(Locale.ROOT);
                    if (app.contains("zepto") || app.contains("blinkit") || app.contains("instamart")) {
                        return "Home meal from your recent " + e.sourceApp() + " groceries or ₹" + localAlternativeInr + " local swap";
                    }
                }
            }
        }
        return "Quick ₹" + localAlternativeInr + " local alternative or simple home meal";
    }

    private static String firstNonBlank(String candidate, String fallback) {
        return (candidate != null && !candidate.isBlank()) ? candidate.trim() : fallback;
    }
}
