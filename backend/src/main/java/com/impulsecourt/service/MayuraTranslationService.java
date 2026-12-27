package com.impulsecourt.service;

import com.impulsecourt.entity.CourtCase;
import com.impulsecourt.repository.CourtCaseRepository;
import com.impulsecourt.sarvam.SarvamAiClient;
import com.impulsecourt.sarvam.SarvamModels.TranslationResult;
import com.impulsecourt.service.CourtService.GuardrailSummary;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * Day 4 — Vernacular Localization Service powered by Sarvam Mayura v1 ({@code POST /translate}).
 * <p>
 * Localizes courtroom verdicts, prosecutor rulings, and H2 Saved Jar summaries across
 * Hinglish/Hindi ({@code hi-IN}), Tamil ({@code ta-IN}), Marathi ({@code mr-IN}),
 * Kannada ({@code kn-IN}), Bengali ({@code bn-IN}), and other Indian languages.
 */
@Service
public class MayuraTranslationService {

    public record SupportedLanguage(
            String code,
            String name,
            String nativeLabel,
            String recommendedMode
    ) {}

    public record TranslateTextRequest(
            String input,
            String sourceLanguageCode,
            String targetLanguageCode,
            String mode,
            String speakerGender,
            String caseId
    ) {}

    public record LocalizeVerdictRequest(
            String caseId,
            String targetLanguageCode,
            String sourceLanguageCode,
            String mode,
            String speakerGender,
            String verdictTitle,
            String verdictSummary,
            String judgeDialogue,
            Integer savedAmountInr
    ) {}

    public record LocalizedVerdictResponse(
            String caseId,
            String sourceLanguageCode,
            String targetLanguageCode,
            String targetLanguageName,
            String mode,
            String originalVerdictTitle,
            String localizedVerdictTitle,
            String originalJudgeVerdict,
            String localizedJudgeVerdict,
            String originalSavingsSummary,
            String localizedSavingsSummary,
            TranslationResult verdictTitleTranslation,
            TranslationResult judgeVerdictTranslation,
            TranslationResult savingsSummaryTranslation,
            GuardrailSummary guardrailState,
            long totalLatencyMs,
            Instant localizedAt
    ) {}

    public record LocalizedSavingsResponse(
            String targetLanguageCode,
            String targetLanguageName,
            String mode,
            String originalSummary,
            String localizedSummary,
            TranslationResult translation,
            GuardrailSummary guardrailState,
            Instant localizedAt
    ) {}

    private static final List<SupportedLanguage> SUPPORTED_LANGUAGES = List.of(
            new SupportedLanguage("hi-IN", "Hindi / Hinglish", "हिन्दी / Hinglish", "code-mixed"),
            new SupportedLanguage("ta-IN", "Tamil", "தமிழ்", "modern-colloquial"),
            new SupportedLanguage("mr-IN", "Marathi", "मराठी", "modern-colloquial"),
            new SupportedLanguage("kn-IN", "Kannada", "ಕನ್ನಡ", "modern-colloquial"),
            new SupportedLanguage("bn-IN", "Bengali", "বাংলা", "modern-colloquial"),
            new SupportedLanguage("te-IN", "Telugu", "తెలుగు", "modern-colloquial"),
            new SupportedLanguage("gu-IN", "Gujarati", "ગુજરાતી", "modern-colloquial"),
            new SupportedLanguage("ml-IN", "Malayalam", "മലയാളം", "modern-colloquial"),
            new SupportedLanguage("pa-IN", "Punjabi", "ਪੰਜਾਬੀ", "modern-colloquial"),
            new SupportedLanguage("od-IN", "Odia", "ଓଡ଼ିଆ", "formal"),
            new SupportedLanguage("en-IN", "Indian English", "English (India)", "formal")
    );

    private final SarvamAiClient sarvamAiClient;
    private final CourtCaseRepository courtCaseRepository;
    private final CourtService courtService;

    public MayuraTranslationService(
            SarvamAiClient sarvamAiClient,
            CourtCaseRepository courtCaseRepository,
            CourtService courtService
    ) {
        this.sarvamAiClient = sarvamAiClient;
        this.courtCaseRepository = courtCaseRepository;
        this.courtService = courtService;
    }

    public List<SupportedLanguage> listSupportedLanguages() {
        return SUPPORTED_LANGUAGES;
    }

    public TranslationResult translateText(TranslateTextRequest request, String clientIp) {
        if (request == null || request.input() == null || request.input().isBlank()) {
            throw new IllegalArgumentException("input text is required for Mayura translation");
        }
        return sarvamAiClient.translateWithMayura(
                request.caseId(),
                request.input(),
                request.sourceLanguageCode(),
                request.targetLanguageCode(),
                request.mode(),
                request.speakerGender(),
                clientIp
        );
    }

    public LocalizedVerdictResponse localizeVerdict(LocalizeVerdictRequest request, String clientIp) {
        if (request == null) {
            throw new IllegalArgumentException("Localization request payload is required");
        }
        long startNanos = System.nanoTime();
        String targetLang = SarvamAiClient.normalizeMayuraTargetLanguage(request.targetLanguageCode());
        String sourceLang = SarvamAiClient.normalizeMayuraSourceLanguage(request.sourceLanguageCode());
        String effectiveMode = (request.mode() != null && !request.mode().isBlank())
                ? request.mode()
                : recommendedModeFor(targetLang);

        CourtCase courtCase = null;
        if (request.caseId() != null && !request.caseId().isBlank()) {
            courtCase = courtCaseRepository.findById(request.caseId().trim())
                    .orElseThrow(() -> new NoSuchElementException("Court case not found: " + request.caseId()));
        }

        GuardrailSummary guardrail = courtService.toGuardrailSummary(courtService.getOrInitializeGuardrailState());

        String verdictTitle = firstNonBlank(
                request.verdictTitle(),
                courtCase != null ? courtCase.getVerdictTitle() : null,
                courtCase != null ? courtCase.getStatus() : null,
                "Checkout Trial Verdict"
        );

        String judgeVerdict = firstNonBlank(
                request.judgeDialogue(),
                request.verdictSummary(),
                courtCase != null ? courtCase.getJudgeVerdictLine() : null,
                courtCase != null ? courtCase.getProsecutorOpeningLine() : null,
                "ImpulseCourt evaluated your checkout cart and recorded the verdict."
        );

        int caseSavedInr = request.savedAmountInr() != null
                ? Math.max(0, request.savedAmountInr())
                : (courtCase != null && courtCase.getSavedAmountInr() != null ? courtCase.getSavedAmountInr() : 0);

        String savingsSummary = buildSavingsSummaryText(caseSavedInr, guardrail);
        String caseIdRef = courtCase != null ? courtCase.getCaseId() : request.caseId();

        TranslationResult titleResult = sarvamAiClient.translateWithMayura(
                caseIdRef, verdictTitle, sourceLang, targetLang, effectiveMode, request.speakerGender(), clientIp
        );
        TranslationResult verdictResult = sarvamAiClient.translateWithMayura(
                caseIdRef, judgeVerdict, sourceLang, targetLang, effectiveMode, request.speakerGender(), clientIp
        );
        TranslationResult savingsResult = sarvamAiClient.translateWithMayura(
                caseIdRef, savingsSummary, "en-IN", targetLang, effectiveMode, request.speakerGender(), clientIp
        );

        long totalLatencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
        return new LocalizedVerdictResponse(
                caseIdRef,
                verdictResult.sourceLanguageCode(),
                targetLang,
                languageNameFor(targetLang),
                verdictResult.mode(),
                verdictTitle,
                titleResult.translatedText(),
                judgeVerdict,
                verdictResult.translatedText(),
                savingsSummary,
                savingsResult.translatedText(),
                titleResult,
                verdictResult,
                savingsResult,
                guardrail,
                totalLatencyMs,
                Instant.now()
        );
    }

    public LocalizedSavingsResponse localizeGuardrailSummary(
            String targetLanguageCode,
            String mode,
            String clientIp
    ) {
        String targetLang = SarvamAiClient.normalizeMayuraTargetLanguage(targetLanguageCode);
        String effectiveMode = (mode != null && !mode.isBlank()) ? mode : recommendedModeFor(targetLang);
        GuardrailSummary guardrail = courtService.toGuardrailSummary(courtService.getOrInitializeGuardrailState());

        String summary = String.format(
                "Total Saved Jar: ₹%d across %d impulse(s) beaten. Weekly Cheat Passes remaining: %d/%d (Week %s).",
                guardrail.totalSavedInr(),
                guardrail.impulsesBeatenCount(),
                guardrail.weeklyCheatPassesRemaining(),
                guardrail.weeklyCheatPassLimit(),
                guardrail.cheatPassWeekKey() != null ? guardrail.cheatPassWeekKey() : "current"
        );

        TranslationResult result = sarvamAiClient.translateWithMayura(
                null, summary, "en-IN", targetLang, effectiveMode, null, clientIp
        );

        return new LocalizedSavingsResponse(
                targetLang,
                languageNameFor(targetLang),
                result.mode(),
                summary,
                result.translatedText(),
                result,
                guardrail,
                Instant.now()
        );
    }

    private static String buildSavingsSummaryText(int caseSavedInr, GuardrailSummary guardrail) {
        if (caseSavedInr > 0) {
            return String.format(
                    "You saved ₹%d on this checkout trial. Total Saved Jar: ₹%d (%d impulses beaten). Weekly Cheat Passes remaining: %d/%d.",
                    caseSavedInr,
                    guardrail.totalSavedInr(),
                    guardrail.impulsesBeatenCount(),
                    guardrail.weeklyCheatPassesRemaining(),
                    guardrail.weeklyCheatPassLimit()
            );
        }
        return String.format(
                "Checkout decision recorded. Total Saved Jar: ₹%d (%d impulses beaten). Weekly Cheat Passes remaining: %d/%d.",
                guardrail.totalSavedInr(),
                guardrail.impulsesBeatenCount(),
                guardrail.weeklyCheatPassesRemaining(),
                guardrail.weeklyCheatPassLimit()
        );
    }

    private static String languageNameFor(String code) {
        return SUPPORTED_LANGUAGES.stream()
                .filter(lang -> lang.code().equalsIgnoreCase(code))
                .map(SupportedLanguage::name)
                .findFirst()
                .orElse(code);
    }

    private static String recommendedModeFor(String code) {
        return SUPPORTED_LANGUAGES.stream()
                .filter(lang -> lang.code().equalsIgnoreCase(code))
                .map(SupportedLanguage::recommendedMode)
                .findFirst()
                .orElse("modern-colloquial");
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return "";
    }
}
