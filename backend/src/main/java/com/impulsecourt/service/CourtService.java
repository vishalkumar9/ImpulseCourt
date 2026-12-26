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
    public static final int DEFENSE_WINDOW_SECONDS = 22;

    private static final String PROSECUTOR_SYSTEM_PROMPT = """
            You are Judge Impulse, a sharp, witty, empathetic Indian courtroom prosecutor inside ImpulseCourt.
            Your job is to intercept an impulse food or quick-commerce checkout BEFORE payment.
            Respond in punchy Hinglish (natural Indian English + Hindi words in Roman script), maximum 2 short sentences (under 48 words).
            Cite at least two concrete facts from the cart total/items, Fitbit stress/sleep, or cross-app Zepto/Zomato evidence,
            and challenge the user to defend this order in 22 seconds. Never preach; be crisp and dramatic like an Indian courtroom.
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
                String languageCode,
                String speaker,
                String persona
        ) {
            this(presetId, appName, merchantName, checkoutTimeLabel, cartTotalInr, sleepHours,
                    hrvStressScore, stepsToday, customItems, null, languageCode, speaker, persona);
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

        FitbitSnapshot fitbit = new FitbitSnapshot(
                effectiveRequest.sleepHours() != null ? effectiveRequest.sleepHours() : preset.fitbit().sleepHours(),
                effectiveRequest.hrvStressScore() != null ? effectiveRequest.hrvStressScore() : preset.fitbit().hrvStressScore(),
                effectiveRequest.stepsToday() != null ? effectiveRequest.stepsToday() : preset.fitbit().stepsToday(),
                preset.fitbit().restingHeartRateBpm(),
                preset.fitbit().burnoutBanner()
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

        // 2. Sarvam 105B Conversations — Hinglish courtroom indictment
        String userPrompt = "Active Persona: " + describePersona(persona) + "\n"
                + "Intercepted checkout context:\n" + stateContext
                + "\nSarvam Prism verdict signal: category=" + prism.impulseCategory()
                + ", urge_severity=" + prism.urgeSeverityScore() + "/4"
                + ", emotional_impulse_prob=" + prism.emotionalImpulseProbability()
                + "\nDeliver the opening prosecutor challenge now.";

        String fallbackOpening = (!hasOverrides && "didi".equals(persona))
                ? preset.defaultProsecutorOpening()
                : buildPersonaFallbackOpening(persona, appName, checkoutTime, cartTotal, fitbit, items, preset);

        ChatResult dialogue = sarvamAiClient.generateJudgeDialogue(
                caseId,
                PROSECUTOR_SYSTEM_PROMPT,
                userPrompt,
                fallbackOpening,
                clientIp
        );

        // 3. Bulbul v4 Flash — Synthesize prosecutor opening voice (Credit Shield cached for unmodified presets)
        String cacheKey = hasOverrides
                ? null
                : "opening:" + preset.id() + ":" + persona + ":" + firstNonBlank(effectiveRequest.languageCode(), "hi-IN")
                + ":" + firstNonBlank(effectiveRequest.speaker(), "default");

        TtsResult audio = sarvamAiClient.synthesizeJudgeVoice(
                caseId,
                dialogue.content(),
                effectiveRequest.languageCode(),
                effectiveRequest.speaker(),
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
                preset.healthierLocalAlternativeInr(),
                preset.suggestedAlternativeLabel(),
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
                preset.healthierLocalAlternativeInr(),
                preset.suggestedAlternativeLabel(),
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

    public static String normalizePersona(String rawPersona) {
        if (rawPersona == null || rawPersona.isBlank()) {
            return "didi";
        }
        String p = rawPersona.trim().toLowerCase(Locale.ROOT);
        if (p.contains("dadaji") || p.contains("mom") || p.contains("strict")) {
            return "dadaji";
        }
        if (p.contains("coach") || p.contains("walk")) {
            return "coach";
        }
        return "didi";
    }

    public static String describePersona(String persona) {
        return switch (normalizePersona(persona)) {
            case "dadaji" -> "Strict Indian Dadaji / Mom — blunt, witty, zero tolerance for wasted delivery fees and midnight junk";
            case "coach" -> "Empathetic Walk-Out Coach — warm, practical, science-backed focus on sleep, HRV stress, and fresh-air resets";
            default -> "Forensic CA Didi — sharp Hinglish auditor who quotes exact rupees, surge fees, and cross-app receipts";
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
        return "preset=" + presetId
                + " | app=" + appName
                + " | merchant=" + merchantName
                + " | time=" + checkoutTime
                + " | total_inr=" + cartTotal
                + " | items=[" + itemText + "]"
                + " | fitbit={sleep_hours=" + fitbit.sleepHours()
                + ", hrv_stress=" + fitbit.hrvStressScore()
                + ", steps=" + fitbit.stepsToday() + "}"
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
                || (req.customItems() != null && !req.customItems().isEmpty())
                || req.customEvidence() != null;
    }

    private static String buildPersonaFallbackOpening(
            String persona,
            String appName,
            String checkoutTime,
            int cartTotal,
            FitbitSnapshot fitbit,
            List<CartItem> items,
            ScenarioPreset preset
    ) {
        String firstItem = items.isEmpty() ? "cart" : items.get(0).name();
        return switch (persona) {
            case "dadaji" -> String.format(
                    "%s baje %s se ₹%d ka %s?! Fitbit pe sirf %.1fh neend aur stress %d/100 dikh raha hai—ghar ka fridge check kiya ya seedha paisa phoonkna hai? 22 seconds mein jawab do!",
                    checkoutTime, appName, cartTotal, firstItem, fitbit.sleepHours(), fitbit.hrvStressScore()
            );
            case "coach" -> String.format(
                    "Pause for 22 seconds—your Fitbit shows %.1fh sleep and %d/100 HRV stress while checking out ₹%d on %s (%s). Tell me out loud: is this genuine hunger or fatigue?",
                    fitbit.sleepHours(), fitbit.hrvStressScore(), cartTotal, appName, firstItem
            );
            default -> preset != null && items.equals(preset.items()) && cartTotal == preset.totalInr()
                    ? preset.defaultProsecutorOpening()
                    : String.format(
                    "Order, order! %s pe %s baje ₹%d ka %s checkout? Fitbit stress %d/100 hai aur sleep sirf %.1fh—22 seconds hain, apna case prove karo!",
                    appName, checkoutTime, cartTotal, firstItem, fitbit.hrvStressScore(), fitbit.sleepHours()
            );
        };
    }

    private String serializeContext(InterceptCaseContext context) {
        try {
            return objectMapper.writeValueAsString(context);
        } catch (JsonProcessingException ex) {
            return null;
        }
    }

    private static String firstNonBlank(String candidate, String fallback) {
        return (candidate != null && !candidate.isBlank()) ? candidate.trim() : fallback;
    }
}
