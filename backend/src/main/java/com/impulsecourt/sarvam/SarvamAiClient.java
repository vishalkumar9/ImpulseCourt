package com.impulsecourt.sarvam;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.impulsecourt.config.SarvamProperties;
import com.impulsecourt.entity.TelemetryEvent;
import com.impulsecourt.repository.TelemetryEventRepository;
import com.impulsecourt.sarvam.SarvamModels.CacheStats;
import com.impulsecourt.sarvam.SarvamModels.ChatResult;
import com.impulsecourt.sarvam.SarvamModels.ExecutionMode;
import com.impulsecourt.sarvam.SarvamModels.PrismResult;
import com.impulsecourt.sarvam.SarvamModels.ProductSpec;
import com.impulsecourt.sarvam.SarvamModels.SttResult;
import com.impulsecourt.sarvam.SarvamModels.TranslationResult;
import com.impulsecourt.sarvam.SarvamModels.TtsResult;
import com.impulsecourt.sarvam.SarvamModels.VisionParseResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Central Sarvam AI integration client powering ImpulseCourt across all 6 Sarvam products:
 * <ol>
 *   <li>Saaras v4 ({@value #SAARAS_STT_URL}, {@code mode="codemix"}) — Hinglish voice STT</li>
 *   <li>Sarvam Prism ({@value #PRISM_DECISIONS_URL}) — ~44 ms System-1 probability scoring</li>
 *   <li>Sarvam 105B Conversations ({@value #SARVAM_105B_CHAT_URL}) — Hinglish courtroom dialogue</li>
 *   <li>Bulbul v4 Flash ({@value #BULBUL_TTS_URL}) — expressive Indian prosecutor TTS</li>
 *   <li>Sarvam Vision ({@value #SARVAM_VISION_PARSE_URL}) — real cart screenshot OCR &amp; parsing</li>
 *   <li>Mayura v1 ({@value #MAYURA_TRANSLATE_URL}) — vernacular verdict &amp; savings localization</li>
 * </ol>
 * Includes built-in Credit Shields: opening-audio &amp; translation {@link ConcurrentHashMap} caches,
 * per-IP rate limiting, and deterministic offline dev fallback when {@code SARVAM_API_KEY} is unset.
 */
@Service
public class SarvamAiClient {

    private static final Logger log = LoggerFactory.getLogger(SarvamAiClient.class);

    // Explicit canonical Sarvam AI API endpoints
    public static final String SAARAS_STT_URL = "https://api.sarvam.ai/speech-to-text";
    public static final String PRISM_DECISIONS_URL = "https://api.sarvam.ai/v2/systemone";
    public static final String SARVAM_105B_CHAT_URL = "https://api.sarvam.ai/v2/chat/completions";
    public static final String BULBUL_TTS_URL = "https://api.sarvam.ai/text-to-speech";
    public static final String SARVAM_VISION_PARSE_URL = "https://api.sarvam.ai/doc-ai/v1/job/parse";
    public static final String SARVAM_VISION_STATUS_URL = "https://api.sarvam.ai/doc-ai/v1/job/{job_id}/status";
    public static final String SARVAM_VISION_RESULTS_URL = "https://api.sarvam.ai/doc-ai/v1/job/{job_id}/results";
    public static final String SARVAM_VISION_DOWNLOAD_URL = "https://api.sarvam.ai/doc-ai/v1/job/{job_id}/download-url";
    public static final String MAYURA_TRANSLATE_URL = "https://api.sarvam.ai/translate";

    private static final String SAARAS_STT_PATH = "/speech-to-text";
    private static final String PRISM_DECISIONS_PATH = "/v2/systemone";
    private static final String SARVAM_105B_CHAT_PATH = "/v2/chat/completions";
    private static final String BULBUL_TTS_PATH = "/text-to-speech";
    private static final String SARVAM_VISION_PARSE_PATH = "/doc-ai/v1/job/parse";
    private static final String SARVAM_VISION_STATUS_PATH = "/doc-ai/v1/job/{jobId}/status";
    private static final String SARVAM_VISION_RESULTS_PATH = "/doc-ai/v1/job/{jobId}/results";
    private static final String SARVAM_VISION_DOWNLOAD_PATH = "/doc-ai/v1/job/{jobId}/download-url";
    private static final String MAYURA_TRANSLATE_PATH = "/translate";

    private static final int MAX_ZIP_UNCOMPRESSED_BYTES = 20 * 1024 * 1024;

    private static final int MAYURA_MAX_CHUNK_CHARS = 950;

    private static final String FALLBACK_CHIME_WAV_BASE64 = generateCourtGavelWavBase64();

    // Bulbul v4 Flash natively supports these 11 BCP-47 language codes; Maithili (mai-IN) Devanagari
    // routes through hi-IN phonology so Maithili speech synthesizes smoothly without 400 errors.
    private static final Set<String> BULBUL_V4_SUPPORTED_LANGUAGES = Set.of(
            "hi-IN", "en-IN", "mr-IN", "bn-IN", "gu-IN", "kn-IN",
            "ml-IN", "od-IN", "pa-IN", "ta-IN", "te-IN"
    );

    private static final Set<String> MAYURA_SUPPORTED_LANGUAGES = Set.of(
            "hi-IN", "en-IN", "ta-IN", "mr-IN", "kn-IN", "bn-IN",
            "te-IN", "gu-IN", "ml-IN", "pa-IN", "od-IN"
    );

    private static final Set<String> MAYURA_VALID_MODES = Set.of(
            "formal", "modern-colloquial", "classic-colloquial", "code-mixed"
    );

    private final SarvamProperties properties;
    private final IpRateLimiter rateLimiter;
    private final TelemetryEventRepository telemetryRepository;
    private final HttpClient rawHttpClient;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final RestClient restClient;

    // Credit Shield #1: Opening prosecutor audio cache keyed by scenario/text hash
    private final ConcurrentHashMap<String, TtsResult> openingAudioCache = new ConcurrentHashMap<>();
    // Credit Shield #2: Vernacular translation cache keyed by source/target/mode/input
    private final ConcurrentHashMap<String, TranslationResult> translationCache = new ConcurrentHashMap<>();

    public SarvamAiClient(
            SarvamProperties properties,
            IpRateLimiter rateLimiter,
            TelemetryEventRepository telemetryRepository
    ) {
        this.properties = properties;
        this.rateLimiter = rateLimiter;
        this.telemetryRepository = telemetryRepository;

        this.rawHttpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(1000, properties.connectTimeoutMs())))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(this.rawHttpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(Math.max(2000, properties.readTimeoutMs())));

        String baseUrl = (properties.baseUrl() == null || properties.baseUrl().isBlank())
                ? "https://api.sarvam.ai"
                : properties.baseUrl().replaceAll("/+$", "");

        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .build();
    }

    /**
     * 1. Saaras v4 — Speech-to-Text with {@code mode="codemix"} for Hinglish voice defenses.
     */
    public SttResult transcribeSpeech(
            String caseId,
            byte[] audioBytes,
            String filename,
            String languageCode,
            String clientIp
    ) {
        String model = properties.models().saaras();
        String effectiveFilename = (filename == null || filename.isBlank()) ? "defense.webm" : filename;
        long startNanos = System.nanoTime();

        if (!properties.isLiveEnabled()) {
            long latencyMs = elapsedMs(startNanos);
            SttResult fallback = buildFallbackStt(audioBytes, languageCode, latencyMs, model);
            recordTelemetry(caseId, "Saaras v4", model, SAARAS_STT_URL, latencyMs, ExecutionMode.FALLBACK, true,
                    "Offline dev fallback (SARVAM_API_KEY not configured)");
            return fallback;
        }

        rateLimiter.checkAndConsume(clientIp);

        try {
            String requestedLang = (languageCode == null || languageCode.isBlank()) ? "unknown" : languageCode;
            JsonNode response;
            try {
                response = callSaarasStt(audioBytes, effectiveFilename, model, requestedLang);
            } catch (HttpStatusCodeException ex) {
                if (ex.getStatusCode().value() == 400 && !"unknown".equalsIgnoreCase(requestedLang)) {
                    log.warn("Saaras v4 rejected language_code='{}' (HTTP 400: {}); retrying with language_code='unknown'",
                            requestedLang, truncate(ex.getResponseBodyAsString(), 200));
                    response = callSaarasStt(audioBytes, effectiveFilename, model, "unknown");
                } else {
                    throw ex;
                }
            }

            long latencyMs = elapsedMs(startNanos);
            String transcript = response != null ? response.path("transcript").asText("").trim() : "";
            String detectedLang = response != null ? response.path("language_code").asText("hi-IN") : "hi-IN";
            double probability = response != null ? response.path("language_probability").asDouble(0.95) : 0.95;
            String requestId = response != null ? response.path("request_id").asText(UUID.randomUUID().toString()) : UUID.randomUUID().toString();

            if (transcript.isBlank()) {
                throw new IllegalStateException("Saaras v4 returned empty transcript");
            }

            recordTelemetry(caseId, "Saaras v4", model, SAARAS_STT_URL, latencyMs, ExecutionMode.LIVE, true,
                    "mode=codemix, lang=" + detectedLang + ", chars=" + transcript.length());
            return new SttResult(transcript, detectedLang, probability, latencyMs, ExecutionMode.LIVE, model, SAARAS_STT_URL, requestId);
        } catch (Exception ex) {
            long latencyMs = elapsedMs(startNanos);
            String errDetail = ex instanceof HttpStatusCodeException httpEx
                    ? "HTTP " + httpEx.getStatusCode().value() + ": " + httpEx.getResponseBodyAsString()
                    : ex.getMessage();
            log.warn("Saaras v4 live call failed ({})", truncate(errDetail, 260));
            recordTelemetry(caseId, "Saaras v4", model, SAARAS_STT_URL, latencyMs, ExecutionMode.FALLBACK, false,
                    "Live STT error: " + truncate(errDetail, 180));
            throw new IllegalArgumentException(
                    "Could not transcribe your voice clearly via Saaras v4 (" + truncate(errDetail, 120)
                            + "). Please speak clearly for 2-3 seconds or type your defense."
            );
        }
    }

    private JsonNode callSaarasStt(byte[] audioBytes, String effectiveFilename, String model, String languageCode) {
        MultiValueMap<String, Object> multipartBody = new LinkedMultiValueMap<>();
        ByteArrayResource fileResource = new ByteArrayResource(audioBytes) {
            @Override
            public String getFilename() {
                return effectiveFilename;
            }
        };
        HttpHeaders partHeaders = new HttpHeaders();
        partHeaders.setContentType(resolveAudioMediaType(effectiveFilename));
        multipartBody.add("file", new HttpEntity<>(fileResource, partHeaders));
        multipartBody.add("model", model);
        multipartBody.add("mode", "codemix");
        multipartBody.add("language_code", languageCode);

        return restClient.post()
                .uri(SAARAS_STT_PATH)
                .header("api-subscription-key", properties.apiKey())
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(multipartBody)
                .retrieve()
                .body(JsonNode.class);
    }

    /**
     * 2. Sarvam Prism — System-1 calibrated probability scoring ({@code choice}, {@code score}, {@code noul}).
     */
    public PrismResult evaluateImpulseState(String caseId, String stateContext, String clientIp) {
        String model = properties.models().prism();
        long startNanos = System.nanoTime();

        if (!properties.isLiveEnabled()) {
            long latencyMs = elapsedMs(startNanos);
            PrismResult fallback = buildFallbackPrism(stateContext, latencyMs, model);
            recordTelemetry(caseId, "Sarvam Prism", model, PRISM_DECISIONS_URL, latencyMs, ExecutionMode.FALLBACK, true,
                    "Offline dev fallback (category=" + fallback.impulseCategory() + ")");
            return fallback;
        }

        rateLimiter.checkAndConsume(clientIp);

        try {
            Map<String, Object> impulseCategoryQuestion = new LinkedHashMap<>();
            impulseCategoryQuestion.put("type", "choice");
            impulseCategoryQuestion.put("instructions", "Classify the primary behavioral trigger behind this checkout cart.");
            Map<String, String> categoryCriteria = new LinkedHashMap<>();
            categoryCriteria.put("late_night_craving", "Late-night dopamine craving or indulgent snacks/desserts despite recent meals or home groceries");
            categoryCriteria.put("stress_eating", "High Fitbit HRV stress or sleep debt driving impulsive comfort food ordering");
            categoryCriteria.put("genuine_hunger", "Normal meal window, balanced low-cost meal, no recent meals or quick home options");
            categoryCriteria.put("social_occasion", "Multi-person friends/family gathering or planned celebration with healthy sleep and low stress");
            impulseCategoryQuestion.put("criteria", categoryCriteria);

            Map<String, Object> urgeSeverityQuestion = new LinkedHashMap<>();
            urgeSeverityQuestion.put("type", "score");
            urgeSeverityQuestion.put("instructions", "Rate the impulse-spending severity of this checkout from lowest to highest.");
            urgeSeverityQuestion.put("criteria", List.of(
                    "Planned necessity",
                    "Mild mindful treat",
                    "Moderate avoidable splurge",
                    "High emotional impulse risk",
                    "Critical midnight regret binge"
            ));

            Map<String, Object> emotionalQuestion = new LinkedHashMap<>();
            emotionalQuestion.put("type", "noul");
            emotionalQuestion.put("instructions", "Is this checkout driven more by stress, fatigue, or dopamine craving than genuine nutritional need?");

            Map<String, Object> questions = new LinkedHashMap<>();
            questions.put("impulse_category", impulseCategoryQuestion);
            questions.put("urge_severity", urgeSeverityQuestion);
            questions.put("is_emotional_impulse", emotionalQuestion);

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", model);
            payload.put("state", stateContext);
            payload.put("questions", questions);

            JsonNode response = restClient.post()
                    .uri(PRISM_DECISIONS_PATH)
                    .header("Authorization", "Bearer " + properties.apiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(JsonNode.class);

            long latencyMs = elapsedMs(startNanos);
            JsonNode answers = response != null ? response.path("answers") : null;
            if (answers == null || answers.isMissingNode()) {
                throw new IllegalStateException("Missing answers object in Sarvam Prism response");
            }

            JsonNode catNode = answers.path("impulse_category");
            String category = catNode.path("choice").asText("late_night_craving");
            double catConfidence = catNode.path("confidence").asDouble(0.8);
            Map<String, Double> catProbs = parseDoubleMap(catNode.path("probabilities"));

            JsonNode scoreNode = answers.path("urge_severity");
            double urgeScore = scoreNode.path("score").asDouble(3.0);
            double scoreConfidence = scoreNode.path("confidence").asDouble(0.75);
            Map<String, Double> scoreProbs = parseDoubleMap(scoreNode.path("probabilities"));
            Map<String, String> scoreLegend = parseStringMap(scoreNode.path("legend"));

            JsonNode noulNode = answers.path("is_emotional_impulse");
            double emotionalProb = noulNode.path("noul").asDouble(0.8);

            recordTelemetry(caseId, "Sarvam Prism", model, PRISM_DECISIONS_URL, latencyMs, ExecutionMode.LIVE, true,
                    "choice=" + category + ", score=" + round2(urgeScore) + ", noul=" + round2(emotionalProb));

            return new PrismResult(
                    category,
                    catConfidence,
                    catProbs,
                    urgeScore,
                    scoreConfidence,
                    scoreProbs,
                    scoreLegend,
                    emotionalProb,
                    latencyMs,
                    ExecutionMode.LIVE,
                    model,
                    PRISM_DECISIONS_URL
            );
        } catch (Exception ex) {
            long latencyMs = elapsedMs(startNanos);
            String errDetail = ex instanceof HttpStatusCodeException httpEx
                    ? "HTTP " + httpEx.getStatusCode().value() + ": " + httpEx.getResponseBodyAsString()
                    : ex.getMessage();
            log.warn("Sarvam Prism live call failed ({}); using offline fallback", truncate(errDetail, 240));
            PrismResult fallback = buildFallbackPrism(stateContext, latencyMs, model);
            recordTelemetry(caseId, "Sarvam Prism", model, PRISM_DECISIONS_URL, latencyMs, ExecutionMode.FALLBACK, false,
                    "Upstream fallback: " + truncate(errDetail, 180));
            return fallback;
        }
    }

    /**
     * 3. Sarvam 105B Conversations — Hinglish AI Prosecutor opening indictment & courtroom dialogue.
     */
    public ChatResult generateJudgeDialogue(
            String caseId,
            String systemPrompt,
            String userPrompt,
            String fallbackDialogue,
            String clientIp
    ) {
        return generateJudgeDialogue(caseId, systemPrompt, List.of(), userPrompt, fallbackDialogue, clientIp);
    }

    public ChatResult generateJudgeDialogue(
            String caseId,
            String systemPrompt,
            List<Map<String, String>> priorTurns,
            String userPrompt,
            String fallbackDialogue,
            String clientIp
    ) {
        String model = properties.models().chat();
        long startNanos = System.nanoTime();

        if (!properties.isLiveEnabled()) {
            long latencyMs = elapsedMs(startNanos);
            recordTelemetry(caseId, "Sarvam 105B Conversations", model, SARVAM_105B_CHAT_URL, latencyMs,
                    ExecutionMode.FALLBACK, true, "Offline dev fallback prosecutor line");
            return new ChatResult(
                    fallbackDialogue,
                    latencyMs,
                    ExecutionMode.FALLBACK,
                    model,
                    SARVAM_105B_CHAT_URL,
                    "fallback-" + UUID.randomUUID().toString().substring(0, 8)
            );
        }

        rateLimiter.checkAndConsume(clientIp);

        try {
            List<Map<String, String>> messages = normalizeChatMessages(systemPrompt, priorTurns, userPrompt);
            JsonNode response;
            try {
                response = callSarvamChat(SARVAM_105B_CHAT_PATH, model, messages);
            } catch (HttpStatusCodeException ex) {
                int code = ex.getStatusCode().value();
                if (code == 400 && messages.size() > 2) {
                    log.warn("Sarvam 105B rejected multi-turn history (HTTP 400: {}); retrying compact single-turn prompt",
                            truncate(ex.getResponseBodyAsString(), 200));
                    List<Map<String, String>> compact = List.of(
                            Map.of("role", "system", "content", systemPrompt),
                            Map.of("role", "user", "content", userPrompt)
                    );
                    response = callSarvamChat(SARVAM_105B_CHAT_PATH, model, compact);
                } else if (code == 404 || code == 422) {
                    log.warn("Sarvam 105B /v2 returned HTTP {} ({}); retrying /v1/chat/completions",
                            code, truncate(ex.getResponseBodyAsString(), 200));
                    response = callSarvamChat("/v1/chat/completions", model, messages);
                } else {
                    throw ex;
                }
            }

            long latencyMs = elapsedMs(startNanos);
            String content = "";
            if (response != null && response.path("choices").isArray() && !response.path("choices").isEmpty()) {
                content = response.path("choices").get(0).path("message").path("content").asText("").trim();
            }
            if (content.isBlank()) {
                throw new IllegalStateException("Empty completion content returned by Sarvam 105B Conversations");
            }
            String requestId = response.path("id").asText(UUID.randomUUID().toString());

            recordTelemetry(caseId, "Sarvam 105B Conversations", model, SARVAM_105B_CHAT_URL, latencyMs,
                    ExecutionMode.LIVE, true, "chars=" + content.length() + ", turns=" + messages.size());
            return new ChatResult(content, latencyMs, ExecutionMode.LIVE, model, SARVAM_105B_CHAT_URL, requestId);
        } catch (Exception ex) {
            long latencyMs = elapsedMs(startNanos);
            String errDetail = ex instanceof HttpStatusCodeException httpEx
                    ? "HTTP " + httpEx.getStatusCode().value() + ": " + httpEx.getResponseBodyAsString()
                    : ex.getMessage();
            log.warn("Sarvam 105B Conversations live call failed ({}); using offline fallback", truncate(errDetail, 240));
            recordTelemetry(caseId, "Sarvam 105B Conversations", model, SARVAM_105B_CHAT_URL, latencyMs,
                    ExecutionMode.FALLBACK, false, "Upstream fallback: " + truncate(errDetail, 180));
            return new ChatResult(
                    fallbackDialogue,
                    latencyMs,
                    ExecutionMode.FALLBACK,
                    model,
                    SARVAM_105B_CHAT_URL,
                    "fallback-" + UUID.randomUUID().toString().substring(0, 8)
            );
        }
    }

    /**
     * Low-temperature structured JSON extraction helper backed by Sarvam 105B Conversations.
     * Returns {@link Optional#empty()} when live mode is disabled or if the call fails.
     */
    public Optional<String> extractStructuredJson(
            String caseId,
            String systemPrompt,
            String userPrompt,
            String clientIp
    ) {
        if (!properties.isLiveEnabled()) {
            return Optional.empty();
        }
        String model = properties.models().chat();
        long startNanos = System.nanoTime();
        rateLimiter.checkAndConsume(clientIp);

        try {
            List<Map<String, String>> messages = List.of(
                    Map.of("role", "system", "content", systemPrompt),
                    Map.of("role", "user", "content", userPrompt)
            );
            JsonNode response;
            try {
                response = callSarvamChat(SARVAM_105B_CHAT_PATH, model, messages, 0.1, 1024);
            } catch (HttpStatusCodeException ex) {
                int code = ex.getStatusCode().value();
                if (code == 404 || code == 422) {
                    log.warn("Sarvam 105B /v2 returned HTTP {} for structured JSON ({}); retrying /v1/chat/completions",
                            code, truncate(ex.getResponseBodyAsString(), 200));
                    response = callSarvamChat("/v1/chat/completions", model, messages, 0.1, 1024);
                } else {
                    throw ex;
                }
            }

            long latencyMs = elapsedMs(startNanos);
            String content = "";
            if (response != null && response.path("choices").isArray() && !response.path("choices").isEmpty()) {
                content = response.path("choices").get(0).path("message").path("content").asText("").trim();
            }
            if (content.isBlank()) {
                throw new IllegalStateException("Empty JSON extraction content returned by Sarvam 105B");
            }
            recordTelemetry(caseId, "Sarvam 105B Conversations", model, SARVAM_105B_CHAT_URL, latencyMs,
                    ExecutionMode.LIVE, true, "structured_json chars=" + content.length());
            return Optional.of(content);
        } catch (Exception ex) {
            long latencyMs = elapsedMs(startNanos);
            String errDetail = ex instanceof HttpStatusCodeException httpEx
                    ? "HTTP " + httpEx.getStatusCode().value() + ": " + httpEx.getResponseBodyAsString()
                    : ex.getMessage();
            log.warn("Sarvam 105B structured JSON extraction failed ({})", truncate(errDetail, 240));
            recordTelemetry(caseId, "Sarvam 105B Conversations", model, SARVAM_105B_CHAT_URL, latencyMs,
                    ExecutionMode.FALLBACK, false, "Structured JSON error: " + truncate(errDetail, 180));
            return Optional.empty();
        }
    }

    private JsonNode callSarvamChat(String path, String model, List<Map<String, String>> messages) {
        return callSarvamChat(path, model, messages, 0.6, 1024);
    }

    private JsonNode callSarvamChat(
            String path,
            String model,
            List<Map<String, String>> messages,
            double temperature,
            int maxTokens
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        payload.put("temperature", temperature);
        payload.put("max_tokens", maxTokens);
        payload.put("messages", messages);

        return restClient.post()
                .uri(path)
                .header("Authorization", "Bearer " + properties.apiKey())
                .header("api-subscription-key", properties.apiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .retrieve()
                .body(JsonNode.class);
    }

    /**
     * Ensures strict OpenAI / Sarvam chat message ordering: {@code system}, followed by strictly
     * alternating {@code user -> assistant -> user ... -> user} turns (never {@code system -> assistant}).
     */
    static List<Map<String, String>> normalizeChatMessages(
            String systemPrompt,
            List<Map<String, String>> priorTurns,
            String latestUserPrompt
    ) {
        List<Map<String, String>> normalized = new ArrayList<>();
        normalized.add(Map.of("role", "system", "content", systemPrompt));

        List<Map<String, String>> turns = new ArrayList<>();
        if (priorTurns != null) {
            for (Map<String, String> turn : priorTurns) {
                if (turn == null) continue;
                String role = turn.get("role");
                String content = turn.get("content");
                if (role == null || content == null || content.isBlank()) continue;
                if (!"user".equals(role) && !"assistant".equals(role)) continue;

                // First turn after system MUST be user
                if (turns.isEmpty() && "assistant".equals(role)) {
                    turns.add(Map.of("role", "user", "content", "Checkout intercepted — please open the courtroom challenge."));
                }

                if (!turns.isEmpty() && turns.get(turns.size() - 1).get("role").equals(role)) {
                    Map<String, String> prev = turns.remove(turns.size() - 1);
                    turns.add(Map.of("role", role, "content", prev.get("content") + "\n" + content.trim()));
                } else {
                    turns.add(Map.of("role", role, "content", content.trim()));
                }
            }
        }

        // Append latest user prompt while preserving strict alternation
        if (!turns.isEmpty() && "user".equals(turns.get(turns.size() - 1).get("role"))) {
            Map<String, String> prev = turns.remove(turns.size() - 1);
            turns.add(Map.of("role", "user", "content", prev.get("content") + "\n\n" + latestUserPrompt));
        } else {
            turns.add(Map.of("role", "user", "content", latestUserPrompt));
        }

        normalized.addAll(turns);
        return normalized;
    }

    /**
     * 4. Bulbul v4 Flash — Expressive Indian TTS with opening-audio {@link ConcurrentHashMap} Credit Shield.
     */
    public TtsResult synthesizeJudgeVoice(
            String caseId,
            String text,
            String languageCode,
            String speaker,
            String cacheKey,
            String clientIp
    ) {
        return synthesizeJudgeVoice(caseId, text, languageCode, speaker, null, cacheKey, clientIp);
    }

    /**
     * 4b. Bulbul v4 Flash — Persona-aware TTS that selects a distinct Indian voice per persona
     * ({@code didi}, {@code dadaji}, {@code coach}, {@code maa}, {@code gymbro}, {@code bestie})
     * with automatic speaker fallback if Bulbul rejects a candidate ID.
     */
    public TtsResult synthesizeJudgeVoice(
            String caseId,
            String text,
            String languageCode,
            String explicitSpeaker,
            String persona,
            String cacheKey,
            String clientIp
    ) {
        String model = properties.models().bulbul();
        String effectiveLang = (languageCode == null || languageCode.isBlank())
                ? properties.tts().defaultLanguageCode()
                : languageCode;
        List<String> speakerCandidates = resolveSpeakerCandidates(explicitSpeaker, persona);
        String primarySpeaker = speakerCandidates.get(0);

        boolean cacheEnabled = properties.creditShield() != null && properties.creditShield().enableOpeningAudioCache();
        if (cacheEnabled && cacheKey != null && !cacheKey.isBlank()) {
            TtsResult cached = openingAudioCache.get(cacheKey);
            if (cached != null) {
                TtsResult cacheHit = new TtsResult(
                        cached.audioBase64(),
                        cached.mimeType(),
                        cached.languageCode(),
                        cached.speaker(),
                        0L,
                        ExecutionMode.CACHE,
                        cached.model(),
                        cached.endpoint(),
                        cacheKey,
                        cached.requestId()
                );
                recordTelemetry(caseId, "Bulbul v4 Flash", model, BULBUL_TTS_URL, 0L,
                        ExecutionMode.CACHE, true,
                        "Credit Shield cache hit (key=" + cacheKey + ", speaker=" + cached.speaker() + ")");
                return cacheHit;
            }
        }

        long startNanos = System.nanoTime();

        if (!properties.isLiveEnabled()) {
            long latencyMs = elapsedMs(startNanos);
            TtsResult fallback = new TtsResult(
                    FALLBACK_CHIME_WAV_BASE64,
                    "audio/wav",
                    effectiveLang,
                    primarySpeaker,
                    latencyMs,
                    ExecutionMode.FALLBACK,
                    model,
                    BULBUL_TTS_URL,
                    cacheKey,
                    "fallback-tts-" + UUID.randomUUID().toString().substring(0, 8)
            );
            if (cacheEnabled && cacheKey != null && !cacheKey.isBlank()) {
                openingAudioCache.put(cacheKey, fallback);
            }
            recordTelemetry(caseId, "Bulbul v4 Flash", model, BULBUL_TTS_URL, latencyMs,
                    ExecutionMode.FALLBACK, true, "Offline dev fallback chime WAV (speaker=" + primarySpeaker + ")");
            return fallback;
        }

        rateLimiter.checkAndConsume(clientIp);

        String bulbulLanguageCode = resolveBulbulLanguageCode(effectiveLang);
        String ttsText = normalizeTextForTts(truncate(text, 2400), effectiveLang);
        Exception lastException = null;

        for (String candidateSpeaker : speakerCandidates) {
            try {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("text", ttsText);
                payload.put("language_code", bulbulLanguageCode);
                payload.put("model", model);
                payload.put("speaker", candidateSpeaker);
                payload.put("pace", properties.tts().pace());
                payload.put("speech_sample_rate", properties.tts().sampleRate());
                payload.put("output_audio_codec", "wav");

                JsonNode response = restClient.post()
                        .uri(BULBUL_TTS_PATH)
                        .header("api-subscription-key", properties.apiKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(payload)
                        .retrieve()
                        .body(JsonNode.class);

                long latencyMs = elapsedMs(startNanos);
                String audioBase64 = "";
                if (response != null && response.path("audios").isArray() && !response.path("audios").isEmpty()) {
                    audioBase64 = response.path("audios").get(0).asText("");
                }
                if (audioBase64.isBlank()) {
                    throw new IllegalStateException("Empty audios[] returned by Bulbul v4 Flash");
                }
                String requestId = response.path("request_id").asText(UUID.randomUUID().toString());

                TtsResult result = new TtsResult(
                        audioBase64,
                        "audio/wav",
                        effectiveLang,
                        candidateSpeaker,
                        latencyMs,
                        ExecutionMode.LIVE,
                        model,
                        BULBUL_TTS_URL,
                        cacheKey,
                        requestId
                );
                if (cacheEnabled && cacheKey != null && !cacheKey.isBlank()) {
                    openingAudioCache.put(cacheKey, result);
                }

                String langNote = effectiveLang.equals(bulbulLanguageCode)
                        ? "lang=" + effectiveLang
                        : "requested=" + effectiveLang + ", ttsLang=" + bulbulLanguageCode;
                recordTelemetry(caseId, "Bulbul v4 Flash", model, BULBUL_TTS_URL, latencyMs,
                        ExecutionMode.LIVE, true,
                        "persona=" + (persona == null ? "default" : persona) + ", speaker=" + candidateSpeaker + ", " + langNote);
                return result;
            } catch (HttpStatusCodeException ex) {
                lastException = ex;
                int statusCode = ex.getStatusCode().value();
                if (statusCode == 400 || statusCode == 422) {
                    log.warn("Bulbul v4 Flash rejected speaker '{}' (HTTP {}: {}); trying next persona speaker candidate",
                            candidateSpeaker, statusCode, truncate(ex.getResponseBodyAsString(), 220));
                    continue;
                }
                break;
            } catch (Exception ex) {
                lastException = ex;
                break;
            }
        }

        long latencyMs = elapsedMs(startNanos);
        String errMsg = lastException != null ? lastException.getMessage() : "unknown error";
        log.warn("Bulbul v4 Flash live call failed ({}); using offline fallback audio", errMsg);
        recordTelemetry(caseId, "Bulbul v4 Flash", model, BULBUL_TTS_URL, latencyMs,
                ExecutionMode.FALLBACK, false, "Upstream fallback: " + truncate(errMsg, 180));
        return new TtsResult(
                FALLBACK_CHIME_WAV_BASE64,
                "audio/wav",
                effectiveLang,
                primarySpeaker,
                latencyMs,
                ExecutionMode.FALLBACK,
                model,
                BULBUL_TTS_URL,
                cacheKey,
                "fallback-tts-" + UUID.randomUUID().toString().substring(0, 8)
        );
    }

    public String resolvePrimarySpeakerForPersona(String explicitSpeaker, String persona) {
        return resolveSpeakerCandidates(explicitSpeaker, persona).get(0);
    }

    public List<String> resolveSpeakerCandidates(String explicitSpeaker, String persona) {
        List<String> candidates = new ArrayList<>();
        if (explicitSpeaker != null && !explicitSpeaker.isBlank()) {
            candidates.add(explicitSpeaker.trim());
        }
        String normalizedPersona = persona == null ? "didi" : persona.trim().toLowerCase(Locale.ROOT);
        SarvamProperties.Tts tts = properties.tts();

        if (normalizedPersona.contains("maa") || normalizedPersona.contains("mom")
                || normalizedPersona.contains("mummy") || normalizedPersona.contains("mother")
                || normalizedPersona.contains("amma") || normalizedPersona.contains("ammi")) {
            // Indian Mom (Maa): Warm dramatic female voice candidates
            addUnique(candidates, tts != null ? tts.effectiveMaaSpeaker() : "ishita_hi_devotional");
            addUnique(candidates, "ishita_hi_devotional");
            addUnique(candidates, "aparna_hi_customer");
            addUnique(candidates, "roopa_hi_companion");
            addUnique(candidates, "shalini_enhi_companion");
            addUnique(candidates, "simran_en_customer");
        } else if (normalizedPersona.contains("gymbro") || normalizedPersona.contains("gym")
                || normalizedPersona.contains("fitness") || normalizedPersona.contains("macro")
                || normalizedPersona.contains("nutrition")) {
            // Gym & Macro Coach: Energetic male coach candidates
            addUnique(candidates, tts != null ? tts.effectiveGymbroSpeaker() : "rohan_en_recovery");
            addUnique(candidates, "rohan_en_recovery");
            addUnique(candidates, "shubh_enhi_ads");
            addUnique(candidates, "sunny_en_social");
            addUnique(candidates, "shubh_hi_ecomm");
        } else if (normalizedPersona.contains("bestie") || normalizedPersona.contains("friend")
                || normalizedPersona.contains("sarcastic") || normalizedPersona.contains("yaar")
                || normalizedPersona.contains("bro")) {
            // Sarcastic Bestie: Upbeat peer voice candidates
            addUnique(candidates, tts != null ? tts.effectiveBestieSpeaker() : "sunny_en_social");
            addUnique(candidates, "sunny_en_social");
            addUnique(candidates, "shubh_enhi_ads");
            addUnique(candidates, "rohan_en_recovery");
            addUnique(candidates, "shalini_enhi_companion");
        } else if (normalizedPersona.contains("dadaji") || normalizedPersona.contains("strict")
                || normalizedPersona.contains("grandpa") || normalizedPersona.contains("dada")) {
            // Strict Dadaji: Stern male voice candidates
            addUnique(candidates, tts != null ? tts.effectiveDadajiSpeaker() : "shubh_enhi_ads");
            addUnique(candidates, "shubh_enhi_ads");
            addUnique(candidates, "rohan_en_recovery");
            addUnique(candidates, "shubh_hi_ecomm");
            addUnique(candidates, "sunny_en_social");
        } else if (normalizedPersona.contains("coach") || normalizedPersona.contains("walk")) {
            // Walk-Out Coach: Calm companion voice candidates
            addUnique(candidates, tts != null ? tts.effectiveCoachSpeaker() : "roopa_hi_companion");
            addUnique(candidates, "roopa_hi_companion");
            addUnique(candidates, "simran_en_customer");
            addUnique(candidates, "shalini_enhi_companion");
            addUnique(candidates, "aparna_hi_customer");
            addUnique(candidates, "shubh_enhi_ads");
        } else {
            // Default / CA Didi: Female voice candidates first
            addUnique(candidates, tts != null ? tts.effectiveDidiSpeaker() : "aparna_hi_customer");
            addUnique(candidates, "aparna_hi_customer");
            addUnique(candidates, "shalini_enhi_companion");
            addUnique(candidates, "simran_en_customer");
            addUnique(candidates, "roopa_hi_companion");
            addUnique(candidates, "ishita_hi_devotional");
            addUnique(candidates, "sanchita_en_recovery");
            addUnique(candidates, tts != null && tts.defaultSpeaker() != null && !tts.defaultSpeaker().isBlank()
                    ? tts.defaultSpeaker().trim()
                    : "shubh_enhi_ads");
        }
        return List.copyOf(candidates);
    }

    private static void addUnique(List<String> list, String value) {
        if (value != null && !value.isBlank() && !list.contains(value)) {
            list.add(value);
        }
    }

    /**
     * 5. Sarvam Vision (Document AI) — Asynchronous cart screenshot OCR pipeline:
     * {@code POST /doc-ai/v1/job/parse} -> poll {@code GET /doc-ai/v1/job/{job_id}/status}
     * -> fetch {@code GET /doc-ai/v1/job/{job_id}/results}.
     */
    public VisionParseResult parseDocumentWithVision(
            String caseId,
            byte[] fileBytes,
            String filename,
            String languageCode,
            String hintText,
            String clientIp
    ) {
        String model = properties.effectiveVisionModel();
        SarvamProperties.Vision visionCfg = properties.effectiveVision();
        String effectiveFilename = (filename == null || filename.isBlank()) ? "cart-screenshot.png" : filename;
        String effectiveLanguage = (languageCode == null || languageCode.isBlank())
                ? visionCfg.defaultLanguage()
                : languageCode.trim();
        String outputFormat = (visionCfg.outputFormat() == null || visionCfg.outputFormat().isBlank())
                ? "json"
                : visionCfg.outputFormat().trim();
        long startNanos = System.nanoTime();

        if (!properties.isLiveEnabled()) {
            long latencyMs = elapsedMs(startNanos);
            VisionParseResult fallback = buildFallbackVision(effectiveFilename, hintText, latencyMs, model, "completed");
            recordTelemetry(caseId, "Sarvam Vision", model, SARVAM_VISION_PARSE_URL, latencyMs,
                    ExecutionMode.FALLBACK, true, "Offline dev fallback OCR (file=" + effectiveFilename + ")");
            return fallback;
        }

        rateLimiter.checkAndConsume(clientIp);

        try {
            JsonNode submitResponse;
            try {
                submitResponse = submitVisionParseJob(fileBytes, effectiveFilename, effectiveLanguage, outputFormat);
            } catch (HttpStatusCodeException ex) {
                int code = ex.getStatusCode().value();
                if (code == 400 || code == 422) {
                    log.warn("Sarvam Vision parse rejected output_format='{}' (HTTP {}: {}); retrying without output_format",
                            outputFormat, code, truncate(ex.getResponseBodyAsString(), 220));
                    submitResponse = submitVisionParseJob(fileBytes, effectiveFilename, effectiveLanguage, null);
                } else {
                    throw ex;
                }
            }

            String jobId = submitResponse != null ? submitResponse.path("job_id").asText("") : "";
            if (jobId.isBlank()) {
                throw new IllegalStateException("Missing job_id in Sarvam Vision parse response");
            }

            int maxAttempts = Math.max(1, visionCfg.maxPollAttempts());
            long pollIntervalMs = Math.max(100, visionCfg.pollIntervalMs());
            String initialStatus = submitResponse.path("status").asText("");
            if (initialStatus.isBlank()) {
                initialStatus = submitResponse.path("job_state").asText("pending");
            }
            String jobStatus = initialStatus.toLowerCase(Locale.ROOT);
            int pagesProcessed = 1;
            int pollAttempts = 0;

            while (pollAttempts < maxAttempts
                    && !"completed".equals(jobStatus)
                    && !"partially_completed".equals(jobStatus)) {
                pollAttempts++;
                if (pollAttempts > 1) {
                    Thread.sleep(pollIntervalMs);
                }
                ResponseEntity<byte[]> statusEntity = restClient.get()
                        .uri(SARVAM_VISION_STATUS_PATH, jobId)
                        .header("api-subscription-key", properties.apiKey())
                        .header(HttpHeaders.ACCEPT_ENCODING, "identity")
                        .retrieve()
                        .toEntity(byte[].class);
                JsonNode statusResponse = parseJsonResponseBytes("GET /doc-ai/v1/job/" + jobId + "/status", statusEntity);

                if (statusResponse != null) {
                    String nextStatus = statusResponse.path("status").asText("");
                    if (nextStatus.isBlank()) {
                        nextStatus = statusResponse.path("job_state").asText("running");
                    }
                    jobStatus = nextStatus.toLowerCase(Locale.ROOT);
                    pagesProcessed = Math.max(1, statusResponse.path("usage").path("pages_processed").asInt(1));

                    if ("failed".equals(jobStatus) || "rejected".equals(jobStatus)) {
                        String errMsg = statusResponse.path("error_message").asText("Document AI job " + jobStatus);
                        throw new SarvamUpstreamException("Sarvam Vision job " + jobId + " failed: " + errMsg);
                    }
                }
            }

            if (!"completed".equals(jobStatus) && !"partially_completed".equals(jobStatus)) {
                throw new SarvamUpstreamException("Sarvam Vision job " + jobId + " timed out in state: " + jobStatus);
            }

            String extractedText = "";
            String resultsErr = null;
            // Attempt 1: GET /doc-ai/v1/job/{job_id}/results (handles JSON, gzip, ZIP, Markdown, or HTML)
            try {
                ResponseEntity<byte[]> resultsEntity = restClient.get()
                        .uri(SARVAM_VISION_RESULTS_PATH, jobId)
                        .header("api-subscription-key", properties.apiKey())
                        .header(HttpHeaders.ACCEPT_ENCODING, "identity")
                        .retrieve()
                        .toEntity(byte[].class);
                String contentType = resultsEntity.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE);
                String contentEncoding = resultsEntity.getHeaders().getFirst(HttpHeaders.CONTENT_ENCODING);
                extractedText = extractTextFromVisionPayload(
                        "GET /results",
                        resultsEntity.getBody(),
                        contentType,
                        contentEncoding
                );
                if (extractedText.isBlank()) {
                    resultsErr = "GET /results returned empty text (status="
                            + resultsEntity.getStatusCode().value()
                            + ", contentType=" + contentType
                            + ", contentEncoding=" + contentEncoding
                            + ", bytes=" + (resultsEntity.getBody() == null ? 0 : resultsEntity.getBody().length) + ")";
                }
            } catch (Exception ex) {
                resultsErr = formatUpstreamError("GET /results", ex);
                log.warn("Sarvam Vision job {} /results extraction failed ({}); trying /download-url",
                        jobId, truncate(resultsErr, 300));
            }

            // Attempt 2: GET /doc-ai/v1/job/{job_id}/download-url -> download presigned ZIP/file
            String downloadErr = null;
            if (extractedText.isBlank()) {
                try {
                    extractedText = downloadPresignedVisionResult(jobId);
                    if (extractedText.isBlank()) {
                        downloadErr = "GET /download-url returned a file with no readable text";
                    }
                } catch (Exception ex) {
                    downloadErr = formatUpstreamError("GET /download-url", ex);
                    log.warn("Sarvam Vision job {} /download-url fallback failed ({})",
                            jobId, truncate(downloadErr, 300));
                }
            }

            if (extractedText.isBlank()) {
                throw new SarvamUpstreamException(
                        "Sarvam Vision job " + jobId + " completed but no OCR text could be extracted. "
                                + "results=[" + truncate(resultsErr, 220) + "] "
                                + "download-url=[" + truncate(downloadErr, 220) + "]"
                );
            }

            String cleanedText = stripVerboseImageCaptions(extractedText);
            if (!cleanedText.isBlank()) {
                extractedText = cleanedText;
            }

            long latencyMs = elapsedMs(startNanos);
            recordTelemetry(caseId, "Sarvam Vision", model, SARVAM_VISION_PARSE_URL, latencyMs,
                    ExecutionMode.LIVE, true,
                    "jobId=" + jobId + ", status=" + jobStatus + ", polls=" + pollAttempts + ", pages=" + pagesProcessed
                            + ", chars=" + extractedText.length());

            return new VisionParseResult(
                    jobId,
                    jobStatus,
                    extractedText,
                    pagesProcessed,
                    pollAttempts,
                    latencyMs,
                    ExecutionMode.LIVE,
                    model,
                    SARVAM_VISION_PARSE_URL
            );
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            long latencyMs = elapsedMs(startNanos);
            log.warn("Sarvam Vision polling interrupted");
            recordTelemetry(caseId, "Sarvam Vision", model, SARVAM_VISION_PARSE_URL, latencyMs,
                    ExecutionMode.LIVE, false, "Polling interrupted");
            throw new SarvamUpstreamException("Sarvam Vision OCR polling was interrupted. Please retry.", ex);
        } catch (SarvamUpstreamException ex) {
            long latencyMs = elapsedMs(startNanos);
            log.warn("Sarvam Vision live call failed ({})", truncate(ex.getMessage(), 420));
            recordTelemetry(caseId, "Sarvam Vision", model, SARVAM_VISION_PARSE_URL, latencyMs,
                    ExecutionMode.LIVE, false, "Live OCR error: " + truncate(ex.getMessage(), 320));
            throw ex;
        } catch (Exception ex) {
            long latencyMs = elapsedMs(startNanos);
            String errDetail = formatUpstreamError("Sarvam Vision", ex);
            log.warn("Sarvam Vision live call failed ({})", truncate(errDetail, 420));
            recordTelemetry(caseId, "Sarvam Vision", model, SARVAM_VISION_PARSE_URL, latencyMs,
                    ExecutionMode.LIVE, false, "Live OCR error: " + truncate(errDetail, 320));
            throw new SarvamUpstreamException("Sarvam Vision OCR failed: " + truncate(errDetail, 360), ex);
        }
    }

    private JsonNode submitVisionParseJob(
            byte[] fileBytes,
            String effectiveFilename,
            String effectiveLanguage,
            String outputFormat
    ) {
        MultiValueMap<String, Object> multipartBody = new LinkedMultiValueMap<>();
        ByteArrayResource fileResource = new ByteArrayResource(fileBytes) {
            @Override
            public String getFilename() {
                return effectiveFilename;
            }
        };
        HttpHeaders partHeaders = new HttpHeaders();
        partHeaders.setContentType(resolveDocumentMediaType(effectiveFilename));
        multipartBody.add("file", new HttpEntity<>(fileResource, partHeaders));
        multipartBody.add("language", effectiveLanguage);
        if (outputFormat != null && !outputFormat.isBlank()) {
            multipartBody.add("output_format", outputFormat);
        }

        ResponseEntity<byte[]> entity = restClient.post()
                .uri(SARVAM_VISION_PARSE_PATH)
                .header("api-subscription-key", properties.apiKey())
                .header(HttpHeaders.ACCEPT_ENCODING, "identity")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(multipartBody)
                .retrieve()
                .toEntity(byte[].class);
        return parseJsonResponseBytes("POST /doc-ai/v1/job/parse", entity);
    }

    private String downloadPresignedVisionResult(String jobId) throws IOException, InterruptedException {
        ResponseEntity<byte[]> urlEntity = restClient.get()
                .uri(SARVAM_VISION_DOWNLOAD_PATH, jobId)
                .header("api-subscription-key", properties.apiKey())
                .header(HttpHeaders.ACCEPT_ENCODING, "identity")
                .retrieve()
                .toEntity(byte[].class);
        JsonNode urlJson = parseJsonResponseBytes("GET /doc-ai/v1/job/" + jobId + "/download-url", urlEntity);
        String presignedUrl = urlJson.path("url").asText("").trim();
        if (presignedUrl.isBlank()) {
            throw new SarvamUpstreamException("GET /download-url did not return a presigned url (keys="
                    + summarizeJsonKeys(urlJson) + ")");
        }

        HttpRequest.Builder reqBuilder = HttpRequest.newBuilder(URI.create(presignedUrl))
                .timeout(Duration.ofMillis(Math.max(2000, properties.readTimeoutMs())))
                .GET();
        JsonNode headersNode = urlJson.path("headers");
        if (headersNode.isObject()) {
            headersNode.fields().forEachRemaining(entry -> {
                String k = entry.getKey();
                if (k != null && !k.equalsIgnoreCase("api-subscription-key")
                        && !k.equalsIgnoreCase("host")
                        && !k.equalsIgnoreCase("content-length")) {
                    reqBuilder.header(k, entry.getValue().asText(""));
                }
            });
        }

        HttpResponse<byte[]> downloadResponse = rawHttpClient.send(
                reqBuilder.build(),
                HttpResponse.BodyHandlers.ofByteArray()
        );
        if (downloadResponse.statusCode() < 200 || downloadResponse.statusCode() >= 300) {
            String bodyPreview = previewPayload(downloadResponse.body());
            throw new SarvamUpstreamException("Presigned download returned HTTP "
                    + downloadResponse.statusCode() + ": " + bodyPreview);
        }

        String contentType = downloadResponse.headers().firstValue("content-type").orElse("");
        String contentEncoding = downloadResponse.headers().firstValue("content-encoding").orElse("");
        return extractTextFromVisionPayload(
                "presigned download",
                downloadResponse.body(),
                contentType,
                contentEncoding
        );
    }

    private JsonNode parseJsonResponseBytes(String stepLabel, ResponseEntity<byte[]> entity) {
        byte[] raw = entity.getBody() == null ? new byte[0] : entity.getBody();
        String contentType = entity.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE);
        String contentEncoding = entity.getHeaders().getFirst(HttpHeaders.CONTENT_ENCODING);
        try {
            byte[] decoded = decompressIfGzip(raw, contentEncoding);
            if (decoded.length == 0) {
                throw new IOException("empty response body");
            }
            return objectMapper.readTree(new String(decoded, StandardCharsets.UTF_8));
        } catch (Exception ex) {
            throw new SarvamUpstreamException(
                    stepLabel + " returned non-JSON/unreadable body (HTTP "
                            + entity.getStatusCode().value()
                            + ", contentType=" + contentType
                            + ", contentEncoding=" + contentEncoding
                            + ", bytes=" + raw.length
                            + ", preview=" + previewPayload(raw) + "): " + ex.getMessage(),
                    ex
            );
        }
    }

    private String extractTextFromVisionPayload(
            String stepLabel,
            byte[] rawBytes,
            String contentType,
            String contentEncoding
    ) throws IOException {
        if (rawBytes == null || rawBytes.length == 0) {
            return "";
        }
        byte[] decoded = decompressIfGzip(rawBytes, contentEncoding);
        if (decoded.length == 0) {
            return "";
        }
        if (isZipBytes(decoded)) {
            return extractTextFromZip(decoded, objectMapper);
        }

        String text = new String(decoded, StandardCharsets.UTF_8).trim();
        if (text.isEmpty()) {
            return "";
        }

        String lowerCt = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (text.startsWith("{") || text.startsWith("[") || lowerCt.contains("json")) {
            try {
                JsonNode json = objectMapper.readTree(text);
                String extracted = extractVisionTextFromResults(json);
                if (!extracted.isBlank()) {
                    return extracted;
                }
                if (json.hasNonNull("url") || json.hasNonNull("download_url")) {
                    return "";
                }
                log.warn("Sarvam Vision {} returned JSON with no extracted text (keys={})",
                        stepLabel, summarizeJsonKeys(json));
                return "";
            } catch (Exception ex) {
                log.warn("Sarvam Vision {} claimed JSON ({}) but failed to parse ({}); preview={}",
                        stepLabel, contentType, ex.getMessage(), previewPayload(decoded));
                if (text.startsWith("<")) {
                    return stripHtmlToLines(text);
                }
                if (!looksBinary(decoded)) {
                    return text;
                }
                throw new SarvamUpstreamException(stepLabel + " returned unreadable payload (contentType="
                        + contentType + ", bytes=" + decoded.length + ", preview=" + previewPayload(decoded) + ")", ex);
            }
        }

        if (text.startsWith("<") || lowerCt.contains("html")) {
            return stripHtmlToLines(text);
        }
        return text;
    }

    static byte[] decompressIfGzip(byte[] rawBytes, String contentEncoding) throws IOException {
        if (rawBytes == null || rawBytes.length == 0) {
            return new byte[0];
        }
        boolean headerSaysGzip = contentEncoding != null
                && contentEncoding.toLowerCase(Locale.ROOT).contains("gzip");
        boolean magicSaysGzip = rawBytes.length >= 2
                && (rawBytes[0] & 0xff) == 0x1f
                && (rawBytes[1] & 0xff) == 0x8b;
        if (!headerSaysGzip && !magicSaysGzip) {
            return rawBytes;
        }
        try (GZIPInputStream gis = new GZIPInputStream(new ByteArrayInputStream(rawBytes));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            gis.transferTo(out);
            return out.toByteArray();
        }
    }

    static boolean isZipBytes(byte[] bytes) {
        return bytes != null && bytes.length >= 4
                && bytes[0] == 0x50
                && bytes[1] == 0x4b
                && bytes[2] == 0x03
                && bytes[3] == 0x04;
    }

    static String extractTextFromZip(byte[] zipBytes, ObjectMapper mapper) throws IOException {
        Map<String, String> mdOrTxt = new TreeMap<>();
        Map<String, String> jsonEntries = new TreeMap<>();
        Map<String, String> htmlEntries = new TreeMap<>();
        int totalRead = 0;

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            byte[] buf = new byte[8192];
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                String entryName = entry.getName();
                String baseName = entryName.contains("/")
                        ? entryName.substring(entryName.lastIndexOf('/') + 1)
                        : entryName;
                String lowerBase = baseName.toLowerCase(Locale.ROOT);

                ByteArrayOutputStream out = new ByteArrayOutputStream();
                int len;
                while ((len = zis.read(buf)) > 0) {
                    totalRead += len;
                    if (totalRead > MAX_ZIP_UNCOMPRESSED_BYTES) {
                        throw new IOException("ZIP archive exceeds 20 MB uncompressed safety limit");
                    }
                    out.write(buf, 0, len);
                }
                String content = out.toString(StandardCharsets.UTF_8).trim();
                if (content.isEmpty()) {
                    continue;
                }

                if (lowerBase.endsWith(".md") || lowerBase.endsWith(".txt")) {
                    mdOrTxt.put(entryName, content);
                } else if (lowerBase.endsWith(".json") && !"manifest.json".equals(lowerBase)) {
                    jsonEntries.put(entryName, content);
                } else if (lowerBase.endsWith(".html") || lowerBase.endsWith(".htm")) {
                    htmlEntries.put(entryName, content);
                }
            }
        }

        if (!mdOrTxt.isEmpty()) {
            return String.join("\n", mdOrTxt.values()).trim();
        }
        if (!jsonEntries.isEmpty()) {
            List<String> extractedParts = new ArrayList<>();
            for (String jsonText : jsonEntries.values()) {
                try {
                    String part = extractVisionTextFromResults(mapper.readTree(jsonText));
                    if (!part.isBlank()) {
                        extractedParts.add(part);
                    }
                } catch (Exception ex) {
                    log.debug("Skipping non-parseable ZIP JSON entry: {}", ex.getMessage());
                }
            }
            if (!extractedParts.isEmpty()) {
                return String.join("\n", extractedParts).trim();
            }
        }
        if (!htmlEntries.isEmpty()) {
            List<String> htmlParts = new ArrayList<>();
            for (String html : htmlEntries.values()) {
                String stripped = stripHtmlToLines(html);
                if (!stripped.isBlank()) {
                    htmlParts.add(stripped);
                }
            }
            if (!htmlParts.isEmpty()) {
                return String.join("\n", htmlParts).trim();
            }
        }
        return "";
    }

    private static String formatUpstreamError(String step, Exception ex) {
        if (ex instanceof HttpStatusCodeException httpEx) {
            return step + " HTTP " + httpEx.getStatusCode().value() + ": "
                    + truncate(httpEx.getResponseBodyAsString(), 240);
        }
        return step + ": " + (ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
    }

    private static boolean looksBinary(byte[] bytes) {
        int inspect = Math.min(bytes.length, 64);
        int nonPrintable = 0;
        for (int i = 0; i < inspect; i++) {
            int b = bytes[i] & 0xff;
            if (b == 0 || (b < 0x09) || (b > 0x0d && b < 0x20)) {
                nonPrintable++;
            }
        }
        return inspect > 0 && nonPrintable > (inspect / 4);
    }

    private static String previewPayload(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return "<empty>";
        }
        if (looksBinary(bytes)) {
            int len = Math.min(bytes.length, 16);
            StringBuilder hex = new StringBuilder("hex:");
            for (int i = 0; i < len; i++) {
                hex.append(String.format("%02x", bytes[i] & 0xff));
            }
            return hex.toString();
        }
        String text = new String(bytes, StandardCharsets.UTF_8)
                .replace('\r', ' ')
                .replace('\n', ' ')
                .trim();
        return truncate(text, 160);
    }

    /**
     * 6. Mayura v1 — Vernacular text localization ({@code POST /translate}) across Indian languages
     * with a {@link ConcurrentHashMap} translation cache Credit Shield and safe 1,000-char chunking.
     */
    public TranslationResult translateWithMayura(
            String caseId,
            String inputText,
            String sourceLanguageCode,
            String targetLanguageCode,
            String mode,
            String speakerGender,
            String clientIp
    ) {
        if (inputText == null || inputText.isBlank()) {
            throw new IllegalArgumentException("inputText must not be blank");
        }
        String model = properties.effectiveMayuraModel();
        String trimmedInput = inputText.trim();
        String effectiveSource = normalizeMayuraSourceLanguage(sourceLanguageCode);
        String effectiveTarget = normalizeMayuraTargetLanguage(targetLanguageCode);
        String effectiveMode = normalizeMayuraMode(mode, properties.effectiveTranslation().defaultMode());
        String cacheKey = "mayura:" + effectiveSource + "->" + effectiveTarget + ":" + effectiveMode + ":" + trimmedInput.hashCode() + ":" + trimmedInput.length();

        boolean cacheEnabled = properties.effectiveTranslation().enableTranslationCache();
        if (cacheEnabled) {
            TranslationResult cached = translationCache.get(cacheKey);
            if (cached != null && trimmedInput.equals(cached.sourceText())) {
                TranslationResult cacheHit = new TranslationResult(
                        cached.sourceText(),
                        cached.translatedText(),
                        cached.sourceLanguageCode(),
                        cached.targetLanguageCode(),
                        cached.mode(),
                        0L,
                        ExecutionMode.CACHE,
                        cached.model(),
                        cached.endpoint(),
                        cacheKey
                );
                recordTelemetry(caseId, "Mayura v1", model, MAYURA_TRANSLATE_URL, 0L,
                        ExecutionMode.CACHE, true, "Credit Shield cache hit (" + effectiveSource + "->" + effectiveTarget + ")");
                return cacheHit;
            }
        }

        long startNanos = System.nanoTime();

        if (!properties.isLiveEnabled()) {
            long latencyMs = elapsedMs(startNanos);
            TranslationResult fallback = buildFallbackTranslation(
                    trimmedInput, effectiveSource, effectiveTarget, effectiveMode, cacheKey, latencyMs, model
            );
            if (cacheEnabled) {
                translationCache.put(cacheKey, fallback);
            }
            recordTelemetry(caseId, "Mayura v1", model, MAYURA_TRANSLATE_URL, latencyMs,
                    ExecutionMode.FALLBACK, true, "Offline dev fallback (" + effectiveSource + "->" + effectiveTarget + ")");
            return fallback;
        }

        rateLimiter.checkAndConsume(clientIp);

        try {
            List<String> chunks = splitForMayuraLimit(trimmedInput, MAYURA_MAX_CHUNK_CHARS);
            List<String> translatedChunks = new ArrayList<>(chunks.size());
            String detectedSource = effectiveSource;

            for (String chunk : chunks) {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("input", chunk);
                payload.put("source_language_code", effectiveSource);
                payload.put("target_language_code", effectiveTarget);
                payload.put("model", model);
                payload.put("mode", effectiveMode);
                if (speakerGender != null && ("Male".equalsIgnoreCase(speakerGender.trim()) || "Female".equalsIgnoreCase(speakerGender.trim()))) {
                    payload.put("speaker_gender",
                            "Male".equalsIgnoreCase(speakerGender.trim()) ? "Male" : "Female");
                }

                JsonNode response = restClient.post()
                        .uri(MAYURA_TRANSLATE_PATH)
                        .header("api-subscription-key", properties.apiKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(payload)
                        .retrieve()
                        .body(JsonNode.class);

                String translatedChunk = response != null ? response.path("translated_text").asText("").trim() : "";
                if (translatedChunk.isBlank()) {
                    throw new IllegalStateException("Empty translated_text returned by Mayura v1");
                }
                if (response.hasNonNull("source_language_code") && !response.path("source_language_code").asText("").isBlank()) {
                    detectedSource = response.path("source_language_code").asText(detectedSource);
                }
                translatedChunks.add(translatedChunk);
            }

            String fullTranslation = String.join(" ", translatedChunks).trim();
            long latencyMs = elapsedMs(startNanos);
            TranslationResult result = new TranslationResult(
                    trimmedInput,
                    fullTranslation,
                    detectedSource,
                    effectiveTarget,
                    effectiveMode,
                    latencyMs,
                    ExecutionMode.LIVE,
                    model,
                    MAYURA_TRANSLATE_URL,
                    cacheKey
            );
            if (cacheEnabled) {
                translationCache.put(cacheKey, result);
            }
            recordTelemetry(caseId, "Mayura v1", model, MAYURA_TRANSLATE_URL, latencyMs,
                    ExecutionMode.LIVE, true,
                    detectedSource + "->" + effectiveTarget + ", mode=" + effectiveMode + ", chunks=" + chunks.size());
            return result;
        } catch (Exception ex) {
            long latencyMs = elapsedMs(startNanos);
            log.warn("Mayura v1 live call failed ({}); using offline fallback translation", ex.getMessage());
            recordTelemetry(caseId, "Mayura v1", model, MAYURA_TRANSLATE_URL, latencyMs,
                    ExecutionMode.FALLBACK, false, "Upstream fallback: " + truncate(ex.getMessage(), 180));
            return buildFallbackTranslation(
                    trimmedInput, effectiveSource, effectiveTarget, effectiveMode, cacheKey, latencyMs, model
            );
        }
    }

    public List<ProductSpec> getIntegratedProducts() {
        return List.of(
                new ProductSpec(
                        "Saaras v4",
                        "Speech-to-Text (Code-Mix)",
                        properties.models().saaras(),
                        SAARAS_STT_URL,
                        "api-subscription-key",
                        "Transcribes voice defenses across 12 Indian languages with mode=codemix"
                ),
                new ProductSpec(
                        "Sarvam Prism",
                        "System-1 Decision Model",
                        properties.models().prism(),
                        PRISM_DECISIONS_URL,
                        "Authorization: Bearer",
                        "Returns calibrated choice, score, and noul impulse probabilities in ~44 ms"
                ),
                new ProductSpec(
                        "Sarvam 105B Conversations",
                        "Conversational Reasoning LLM",
                        properties.models().chat(),
                        SARVAM_105B_CHAT_URL,
                        "Authorization: Bearer",
                        "Powers 6 distinct courtroom personas across 12 Indian languages citing cart, Fitbit, and cross-app history"
                ),
                new ProductSpec(
                        "Bulbul v4 Flash",
                        "Expressive Indian TTS",
                        properties.models().bulbul(),
                        BULBUL_TTS_URL,
                        "api-subscription-key",
                        "Synthesizes low-latency voice playback for 6 courtroom personas across 12 Indian languages with opening-audio caching"
                ),
                new ProductSpec(
                        "Sarvam Vision",
                        "Document AI / Cart OCR",
                        properties.effectiveVisionModel(),
                        SARVAM_VISION_PARSE_URL,
                        "api-subscription-key",
                        "Parses real Swiggy, Zomato, Zepto, and Amazon cart screenshots into structured items and fees"
                ),
                new ProductSpec(
                        "Mayura v1",
                        "Vernacular Translation",
                        properties.effectiveMayuraModel(),
                        MAYURA_TRANSLATE_URL,
                        "api-subscription-key",
                        "Localizes verdicts and savings summaries across 11 Indian languages (Hindi, Gujarati, Tamil, Kannada, Telugu, Bengali, Punjabi, Marathi, Malayalam, Odia, English)"
                )
        );
    }

    public CacheStats getCreditShieldStats() {
        boolean cacheEnabled = properties.creditShield() != null && properties.creditShield().enableOpeningAudioCache();
        return new CacheStats(
                cacheEnabled,
                openingAudioCache.size(),
                List.copyOf(openingAudioCache.keySet()),
                rateLimiter.getMaxRequestsPerMinute(),
                translationCache.size()
        );
    }

    public void clearOpeningAudioCache() {
        openingAudioCache.clear();
    }

    public void clearTranslationCache() {
        translationCache.clear();
    }

    public void clearAllCaches() {
        openingAudioCache.clear();
        translationCache.clear();
    }

    public boolean isLiveEnabled() {
        return properties.isLiveEnabled();
    }

    private SttResult buildFallbackStt(byte[] audioBytes, String languageCode, long latencyMs, String model) {
        String lang = (languageCode == null || languageCode.isBlank() || "unknown".equalsIgnoreCase(languageCode))
                ? "hi-IN"
                : languageCode;
        int byteLen = audioBytes == null ? 0 : audioBytes.length;
        String transcript = switch (lang) {
            case "mr-IN" -> "घरी फ्रिज अगदी रिकामा आहे आणि आज खूप stress होता, फक्त साधं dinner मागवतोय.";
            case "mai-IN" -> "घर मे फ्रिज एकदम खाली अछि आ आज बहुत stress छल, बस साधारण dinner मंगबा रहल छी।";
            case "gu-IN" -> "ઘરમાં ફ્રિજ બિલકુલ ખાલી છે અને આજે ખૂબ stress હતો, બસ સાદું જમવાનું મંગાવું છું.";
            case "ta-IN" -> "வீட்டில் ஃபிரிட்ஜ் முற்றிலும் காலியாக உள்ளது, இன்று அதிக stress இருந்தது, சாதாரண சாப்பாடு தான் ஆர்டர் செய்கிறேன்.";
            case "kn-IN" -> "ಮನೆಯಲ್ಲಿ ಫ್ರಿಡ್ಜ್ ಪೂರ್ತಿ ಖಾಲಿ ಇದೆ ಮತ್ತು ಇಂದು ತುಂಬಾ stress ಇತ್ತು, ಸುಮ್ಮನೆ ಸರಳ ಊಟ ಆರ್ಡರ್ ಮಾಡ್ತಿದ್ದೇನೆ.";
            case "te-IN" -> "ఇంట్లో ఫ్రిజ్ పూర్తిగా ఖాళీగా ఉంది మరియు ఈరోజు చాలా stress ఉండింది, సింపుల్ భోజనం మాత్రమే ఆర్డర్ చేస్తున్నాను.";
            case "bn-IN" -> "বাড়িতে ফ্রিজ একদম খালি আর আজ খুব stress ছিল, শুধু সাধারণ খাবার অর্ডার করছি।";
            case "pa-IN" -> "ਘਰ ਵਿੱਚ ਫਰਿੱਜ ਬਿਲਕੁਲ ਖਾਲੀ ਹੈ ਤੇ ਅੱਜ ਬਹੁਤ stress ਸੀ, ਬਸ ਸਾਦਾ ਖਾਣਾ ਮੰਗਵਾ ਰਿਹਾ ਹਾਂ।";
            case "ml-IN" -> "വീട്ടിൽ ഫ്രിഡ്ജ് പൂർണമായും കാലിയാണ്, ഇന്ന് ഭയങ്കര stress ആയിരുന്നു, സാധാരണ ഭക്ഷണം മാത്രം ഓർഡർ ചെയ്യുകയാണ്.";
            case "od-IN", "or-IN" -> "ଘରେ ଫ୍ରିଜ୍ ପୂରା ଖାଲି ଅଛି ଆଉ ଆଜି ବହୁତ stress ଥିଲା, ଖାଲି ସାଧା ଖାଦ୍ୟ ଅର୍ଡର କରୁଛି।";
            case "en-IN" -> "My fridge is genuinely empty and it was a really stressful day, just ordering a simple dinner.";
            default -> "Yaar fridge bilkul khaali hai aur bahut stressful din tha, bas simple dinner mangwa raha hoon.";
        };
        return new SttResult(
                transcript,
                lang,
                0.96,
                latencyMs,
                ExecutionMode.FALLBACK,
                model,
                SAARAS_STT_URL,
                "fallback-stt-" + byteLen + "-" + UUID.randomUUID().toString().substring(0, 6)
        );
    }

    public static String resolveBulbulLanguageCode(String requestedLanguageCode) {
        if (requestedLanguageCode == null || requestedLanguageCode.isBlank()) {
            return "hi-IN";
        }
        String trimmed = requestedLanguageCode.trim();
        if ("or-in".equalsIgnoreCase(trimmed) || "or".equalsIgnoreCase(trimmed)) {
            return "od-IN";
        }
        if (BULBUL_V4_SUPPORTED_LANGUAGES.contains(trimmed)) {
            return trimmed;
        }
        // Maithili (mai-IN) uses Devanagari script and synthesizes naturally via hi-IN phonology
        return "hi-IN";
    }

    static String normalizeTextForTts(String text, String languageCode) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String code = languageCode == null ? "hi-IN" : languageCode.trim();
        String currencyWord = switch (code) {
            case "gu-IN" -> "રૂપિયા ";
            case "ta-IN" -> "ரூபாய் ";
            case "kn-IN" -> "ರೂಪಾಯಿ ";
            case "te-IN" -> "రూపాయలు ";
            case "bn-IN" -> "টাকা ";
            case "pa-IN" -> "ਰੁਪਏ ";
            case "mr-IN" -> "रुपये ";
            case "ml-IN" -> "രൂപ ";
            case "od-IN", "or-IN" -> "ଟଙ୍କା ";
            case "mai-IN" -> "टका ";
            case "en-IN" -> "rupees ";
            default -> "rupaye ";
        };
        return text.replace("₹", currencyWord).replace("—", ", ").trim();
    }

    private static MediaType resolveAudioMediaType(String filename) {
        String lower = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".wav")) {
            return MediaType.parseMediaType("audio/wav");
        }
        if (lower.endsWith(".ogg") || lower.endsWith(".opus")) {
            return MediaType.parseMediaType("audio/ogg");
        }
        if (lower.endsWith(".m4a") || lower.endsWith(".mp4")) {
            return MediaType.parseMediaType("audio/mp4");
        }
        if (lower.endsWith(".mp3")) {
            return MediaType.parseMediaType("audio/mpeg");
        }
        return MediaType.parseMediaType("audio/webm");
    }

    private static MediaType resolveDocumentMediaType(String filename) {
        String lower = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".pdf")) {
            return MediaType.APPLICATION_PDF;
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return MediaType.IMAGE_JPEG;
        }
        if (lower.endsWith(".webp")) {
            return MediaType.parseMediaType("image/webp");
        }
        return MediaType.IMAGE_PNG;
    }

    private static final List<String> VISION_DIRECT_TEXT_KEYS = List.of(
            "markdown", "text", "content", "extracted_text",
            "markdown_content", "plain_text", "raw_text", "value"
    );

    private static final List<String> VISION_CONTAINER_KEYS = List.of(
            "documents", "pages", "text_blocks", "blocks", "lines", "elements", "items",
            "result", "results", "data", "outputs", "output", "paragraphs", "sections",
            "tables", "rows", "cells", "spans", "words", "chunks", "content_blocks"
    );

    private static final Set<String> VISION_METADATA_SKIP_KEYS = Set.of(
            "job_id", "run_id", "status", "job_state", "type", "layout", "language", "language_code",
            "bounding_box", "bbox", "coordinates", "usage", "error", "error_message",
            "created_at", "updated_at", "page_number", "reading_order", "confidence",
            "id", "file_name", "filename", "mime_type", "format", "url", "download_url", "request_id"
    );

    static String extractVisionTextFromResults(JsonNode resultsResponse) {
        if (resultsResponse == null || resultsResponse.isNull() || resultsResponse.isMissingNode()) {
            return "";
        }
        List<String> collected = new ArrayList<>();
        collectVisionTextLines(resultsResponse, collected);
        if (collected.isEmpty()) {
            collectFallbackVisionStrings(resultsResponse, collected);
        }
        return String.join("\n", collected).trim();
    }

    private static final Set<String> VISION_IMAGE_LAYOUT_TYPES = Set.of(
            "image", "figure", "picture", "graphic", "logo", "icon", "illustration", "image_description"
    );

    private static final Pattern VLM_CAPTION_START_PATTERN = Pattern.compile(
            "^(?i)(?:the|this)\\s+image\\s+(?:depicts|contains|features|displays|shows|presents|illustrates)\\b"
    );

    private static final Pattern VLM_CAPTION_LIST_PATTERN = Pattern.compile("^\\s*(?:\\d+\\.|[-*•])\\s+");

    private static final Pattern VLM_CAPTION_CONTINUATION_PATTERN = Pattern.compile(
            "^(?i)(?:in summary|in the |to the |by providing|this detailed|overall)"
    );

    private static final Pattern VLM_STEPPER_DESCRIPTION_PATTERN = Pattern.compile(
            "(?i)(?:minus sign.{0,60}?(?:number\\s+)?([1-9][0-9]?).{0,60}?plus sign|[\"']\\s*[-–—−]\\s*([1-9][0-9]?)\\s*\\+\\s*[\"'])"
    );

    /**
     * Strips verbose Sarvam Vision VLM image/icon descriptions while preserving compact
     * quantity-stepper tokens such as {@code - 4 +} inferred from stepper icon captions.
     */
    public static String stripVerboseImageCaptions(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return "";
        }
        List<String> output = new ArrayList<>();
        StringBuilder captionBuf = new StringBuilder();
        boolean inCaption = false;

        for (String rawLine : rawText.lines().toList()) {
            String trimmed = rawLine.trim();
            if (!inCaption) {
                if (VLM_CAPTION_START_PATTERN.matcher(trimmed).find()) {
                    inCaption = true;
                    captionBuf.setLength(0);
                    captionBuf.append(trimmed);
                } else if (!trimmed.isEmpty()) {
                    output.add(trimmed);
                }
                continue;
            }

            if (isCaptionContinuationLine(trimmed)) {
                if (!trimmed.isEmpty()) {
                    captionBuf.append('\n').append(trimmed);
                }
                continue;
            }

            flushStepperFromCaption(captionBuf.toString(), output);
            captionBuf.setLength(0);
            inCaption = false;

            if (VLM_CAPTION_START_PATTERN.matcher(trimmed).find()) {
                inCaption = true;
                captionBuf.append(trimmed);
            } else if (!trimmed.isEmpty()) {
                output.add(trimmed);
            }
        }

        if (inCaption) {
            flushStepperFromCaption(captionBuf.toString(), output);
        }

        return String.join("\n", output).trim();
    }

    private static boolean isCaptionContinuationLine(String trimmed) {
        return trimmed.isEmpty()
                || trimmed.startsWith("#")
                || trimmed.contains("**")
                || trimmed.length() >= 65
                || VLM_CAPTION_LIST_PATTERN.matcher(trimmed).find()
                || VLM_CAPTION_CONTINUATION_PATTERN.matcher(trimmed).find();
    }

    private static void flushStepperFromCaption(String captionText, List<String> output) {
        Matcher matcher = VLM_STEPPER_DESCRIPTION_PATTERN.matcher(captionText);
        if (matcher.find()) {
            String qty = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
            if (qty != null && !qty.isBlank()) {
                output.add("- " + qty + " +");
            }
        }
    }

    private static String extractStepperFromBlockIfPresent(JsonNode node) {
        for (String key : VISION_DIRECT_TEXT_KEYS) {
            JsonNode field = node.get(key);
            if (field != null && field.isTextual()) {
                String value = field.asText("");
                Matcher m = VLM_STEPPER_DESCRIPTION_PATTERN.matcher(value);
                if (m.find()) {
                    String qty = m.group(1) != null ? m.group(1) : m.group(2);
                    if (qty != null && !qty.isBlank()) {
                        return "- " + qty + " +";
                    }
                }
            }
        }
        return null;
    }

    private static void collectVisionTextLines(JsonNode node, List<String> out) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return;
        }
        if (node.isArray()) {
            for (JsonNode item : node) {
                collectVisionTextLines(item, out);
            }
            return;
        }
        if (!node.isObject()) {
            return;
        }
        String layoutType = node.path("layout").asText("").trim().toLowerCase(Locale.ROOT);
        if (VISION_IMAGE_LAYOUT_TYPES.contains(layoutType)) {
            String stepper = extractStepperFromBlockIfPresent(node);
            if (stepper != null) {
                out.add(stepper);
            }
            return;
        }
        // Prefer direct markdown / text / content leaf fields if present on a block or page
        boolean matchedDirectLeaf = false;
        for (String key : VISION_DIRECT_TEXT_KEYS) {
            JsonNode field = node.get(key);
            if (field != null && field.isTextual()) {
                String value = field.asText("").trim();
                if (!value.isEmpty()) {
                    out.add(value);
                    matchedDirectLeaf = true;
                }
            }
        }
        // Fall back to HTML fields only when no plain/markdown text leaf was found on this node
        if (!matchedDirectLeaf) {
            for (String htmlKey : List.of("html", "html_content")) {
                JsonNode htmlField = node.get(htmlKey);
                if (htmlField != null && htmlField.isTextual()) {
                    String stripped = stripHtmlToLines(htmlField.asText(""));
                    if (!stripped.isEmpty()) {
                        out.add(stripped);
                        matchedDirectLeaf = true;
                    }
                }
            }
        }
        // Recurse into structured containers (documents -> pages -> text_blocks / blocks / lines / elements)
        for (String containerKey : VISION_CONTAINER_KEYS) {
            JsonNode child = node.get(containerKey);
            if (child != null && (child.isArray() || child.isObject())) {
                if (matchedDirectLeaf && ("blocks".equals(containerKey) || "text_blocks".equals(containerKey)
                        || "lines".equals(containerKey))) {
                    continue;
                }
                if (child.isArray() && ("text_blocks".equals(containerKey) || "blocks".equals(containerKey))) {
                    for (JsonNode block : sortBlocksByReadingOrder(child)) {
                        collectVisionTextLines(block, out);
                    }
                } else {
                    collectVisionTextLines(child, out);
                }
            }
        }
    }

    private static List<JsonNode> sortBlocksByReadingOrder(JsonNode arrayNode) {
        List<JsonNode> elements = new ArrayList<>(arrayNode.size());
        boolean hasNumericOrder = false;
        for (JsonNode element : arrayNode) {
            elements.add(element);
            if (element != null && element.isObject() && element.has("reading_order")
                    && element.get("reading_order").isNumber()) {
                hasNumericOrder = true;
            }
        }
        if (hasNumericOrder) {
            elements.sort(Comparator.comparingInt(el ->
                    (el != null && el.isObject() && el.has("reading_order") && el.get("reading_order").isNumber())
                            ? el.get("reading_order").asInt()
                            : Integer.MAX_VALUE
            ));
        }
        return elements;
    }

    private static void collectFallbackVisionStrings(JsonNode node, List<String> out) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return;
        }
        if (node.isArray()) {
            for (JsonNode item : node) {
                collectFallbackVisionStrings(item, out);
            }
            return;
        }
        if (!node.isObject()) {
            return;
        }
        node.fields().forEachRemaining(entry -> {
            String key = entry.getKey().toLowerCase(Locale.ROOT);
            if (VISION_METADATA_SKIP_KEYS.contains(key)) {
                return;
            }
            JsonNode value = entry.getValue();
            if (value.isTextual()) {
                String text = ("html".equals(key) || "html_content".equals(key))
                        ? stripHtmlToLines(value.asText(""))
                        : value.asText("").trim();
                if (!text.isEmpty()) {
                    out.add(text);
                }
            } else if (value.isArray() || value.isObject()) {
                collectFallbackVisionStrings(value, out);
            }
        });
    }

    private static String stripHtmlToLines(String html) {
        if (html == null || html.isBlank()) {
            return "";
        }
        String text = html
                .replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("(?i)</(?:p|div|tr|li|h[1-6])>", "\n")
                .replaceAll("(?i)</td>\\s*<td[^>]*>", " ")
                .replaceAll("<[^>]+>", "")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&nbsp;", " ")
                .replace("&#8377;", "₹")
                .replace("&quot;", "\"");
        List<String> lines = text.lines()
                .map(String::trim)
                .filter(l -> !l.isEmpty())
                .toList();
        return String.join("\n", lines);
    }

    private static String summarizeJsonKeys(JsonNode node) {
        if (node == null || !node.isObject()) {
            return node == null ? "null" : node.getNodeType().name();
        }
        List<String> keys = new ArrayList<>();
        node.fieldNames().forEachRemaining(keys::add);
        return keys.toString();
    }

    private VisionParseResult buildFallbackVision(
            String filename,
            String hintText,
            long latencyMs,
            String model,
            String statusLabel
    ) {
        String lower = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        String ocrText;
        if (hintText != null && !hintText.isBlank()) {
            ocrText = hintText.trim();
        } else if (lower.contains("zepto") || lower.contains("blinkit") || lower.contains("instamart")) {
            ocrText = """
                    Zepto Superstore - 9 Mins Delivery
                    Checkout Time: 11:48 PM
                    Amul Taaza Milk 500ml x1 ₹35
                    Farm Fresh Eggs (6 pcs) x1 ₹55
                    Belgian Dark Chocolate Ice Cream Tub x1 ₹210
                    Lay's Magic Masala Party Pack x1 ₹55
                    Item Total ₹355
                    Handling Charge ₹15
                    Delivery Fee ₹25
                    To Pay ₹395
                    """.trim();
        } else if (lower.contains("zomato")) {
            ocrText = """
                    Zomato
                    La Pino'z Pizza - Indiranagar
                    Checkout Time: 4:40 PM
                    Cheesy 7 Medium Pizza x1 ₹495
                    Hazelnut Cold Coffee x1 ₹185
                    Item Total ₹680
                    Delivery Partner Fee ₹42
                    Platform Fee ₹10
                    GST & Restaurant Charges ₹38
                    Grand Total ₹770
                    """.trim();
        } else if (lower.contains("amazon")) {
            ocrText = """
                    Amazon Fresh Cart
                    Checkout Time: 10:25 PM
                    Pringles Sour Cream & Onion x2 ₹240
                    Ferrero Rocher Chocolates (16 pcs) x1 ₹549
                    Coca-Cola Zero Sugar (6 Pack) x1 ₹240
                    Subtotal ₹1029
                    Delivery Fee ₹49
                    Order Total ₹1078
                    """.trim();
        } else {
            ocrText = """
                    Swiggy
                    Behrouz Biryani & Oven Story
                    Checkout Time: 12:38 AM
                    Royal Dum Chicken Biryani x1 ₹465
                    Molten Choco Lava Cake x1 ₹89
                    Item Total ₹554
                    Delivery Fee ₹39
                    Platform Fee ₹10
                    Late Night Surge & GST ₹28
                    To Pay ₹631
                    """.trim();
        }
        return new VisionParseResult(
                "fallback-vision-" + UUID.randomUUID().toString().substring(0, 8),
                (statusLabel == null || statusLabel.isBlank()) ? "completed" : statusLabel,
                ocrText,
                1,
                1,
                latencyMs,
                ExecutionMode.FALLBACK,
                model,
                SARVAM_VISION_PARSE_URL
        );
    }

    public static String normalizeMayuraSourceLanguage(String rawCode) {
        if (rawCode == null || rawCode.isBlank()) {
            return "auto";
        }
        String trimmed = rawCode.trim();
        if ("auto".equalsIgnoreCase(trimmed) || "unknown".equalsIgnoreCase(trimmed)) {
            return "auto";
        }
        return normalizeMayuraTargetLanguage(trimmed);
    }

    public static String normalizeMayuraTargetLanguage(String rawCode) {
        if (rawCode == null || rawCode.isBlank()) {
            return "hi-IN";
        }
        String lower = rawCode.trim().toLowerCase(Locale.ROOT);
        return switch (lower) {
            case "hi-in", "hi", "hindi", "hinglish" -> "hi-IN";
            case "ta-in", "ta", "tamil" -> "ta-IN";
            case "mr-in", "mr", "marathi" -> "mr-IN";
            case "kn-in", "kn", "kannada" -> "kn-IN";
            case "bn-in", "bn", "bengali" -> "bn-IN";
            case "te-in", "te", "telugu" -> "te-IN";
            case "gu-in", "gu", "gujarati" -> "gu-IN";
            case "ml-in", "ml", "malayalam" -> "ml-IN";
            case "pa-in", "pa", "punjabi" -> "pa-IN";
            case "od-in", "od", "or", "odia", "oriya" -> "od-IN";
            case "en-in", "en", "english" -> "en-IN";
            default -> MAYURA_SUPPORTED_LANGUAGES.contains(rawCode.trim()) ? rawCode.trim() : "hi-IN";
        };
    }

    private static String normalizeMayuraMode(String requestedMode, String defaultMode) {
        String candidate = (requestedMode == null || requestedMode.isBlank()) ? defaultMode : requestedMode.trim().toLowerCase(Locale.ROOT);
        if (candidate != null && MAYURA_VALID_MODES.contains(candidate)) {
            return candidate;
        }
        return "modern-colloquial";
    }

    static List<String> splitForMayuraLimit(String text, int maxLen) {
        if (text.length() <= maxLen) {
            return List.of(text);
        }
        List<String> chunks = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + maxLen);
            if (end < text.length()) {
                int splitAt = Math.max(text.lastIndexOf(". ", end), text.lastIndexOf('\n', end));
                if (splitAt <= start) {
                    splitAt = text.lastIndexOf(' ', end);
                }
                if (splitAt > start) {
                    end = splitAt + 1;
                }
            }
            String piece = text.substring(start, end).trim();
            if (!piece.isEmpty()) {
                chunks.add(piece);
            }
            start = end;
        }
        return chunks;
    }

    private TranslationResult buildFallbackTranslation(
            String inputText,
            String sourceLang,
            String targetLang,
            String mode,
            String cacheKey,
            long latencyMs,
            String model
    ) {
        String translated;
        if ("en-IN".equals(targetLang)) {
            translated = inputText;
        } else {
            String prefix = switch (targetLang) {
                case "hi-IN" -> "[हिन्दी / Hinglish] ";
                case "ta-IN" -> "[தமிழ்] ";
                case "mr-IN" -> "[मराठी] ";
                case "kn-IN" -> "[ಕನ್ನಡ] ";
                case "bn-IN" -> "[বাংলা] ";
                case "te-IN" -> "[తెలుగు] ";
                case "gu-IN" -> "[ગુજરાતી] ";
                case "ml-IN" -> "[മലയാളം] ";
                case "pa-IN" -> "[ਪੰਜਾਬੀ] ";
                case "od-IN" -> "[ଓଡ଼ିଆ] ";
                default -> "[" + targetLang + "] ";
            };
            String localizedCore = localizeCommonCourtroomPhrases(inputText, targetLang);
            translated = prefix + localizedCore;
        }

        return new TranslationResult(
                inputText,
                translated,
                "auto".equals(sourceLang) ? "en-IN" : sourceLang,
                targetLang,
                mode,
                latencyMs,
                ExecutionMode.FALLBACK,
                model,
                MAYURA_TRANSLATE_URL,
                cacheKey
        );
    }

    private static String localizeCommonCourtroomPhrases(String text, String targetLang) {
        return switch (targetLang) {
            case "hi-IN" -> text
                    .replace("PERJURY CAUGHT", "झूठ पकड़ा गया")
                    .replace("45-Minute Craving Lock", "45 मिनट का क्रेविंग लॉक")
                    .replace("Checkout Unlocked", "चेकआउट अनलॉक")
                    .replace("Plea Deal Accepted", "प्ली डील मंजूर")
                    .replace("Checkout decision recorded", "चेकआउट निर्णय दर्ज")
                    .replace("You saved", "आपने बचाए")
                    .replace("on this checkout trial", "इस चेकआउट ट्रायल में")
                    .replace("Total Saved Jar", "कुल बचत")
                    .replace("impulse(s) beaten", "इम्पल्स पर जीत")
                    .replace("impulses beaten", "इम्पल्स पर जीत")
                    .replace("across", "में कुल")
                    .replace("Weekly Cheat Passes remaining", "साप्ताहिक चीट पास शेष");
            case "ta-IN" -> text
                    .replace("PERJURY CAUGHT", "பொய் பிடிபட்டது")
                    .replace("45-Minute Craving Lock", "45 நிமிட ஆசை பூட்டு")
                    .replace("Checkout Unlocked", "செக்அவுட் திறக்கப்பட்டது")
                    .replace("Plea Deal Accepted", "சமரசம் ஏற்கப்பட்டது")
                    .replace("Checkout decision recorded", "செக்அவுட் முடிவு பதிவு செய்யப்பட்டது")
                    .replace("You saved", "நீங்கள் சேமித்தது")
                    .replace("on this checkout trial", "இந்த செக்அவுட் விசாரணையில்")
                    .replace("Total Saved Jar", "மொத்த சேமிப்பு")
                    .replace("impulse(s) beaten", "தூண்டுதல்கள் வெல்லப்பட்டன")
                    .replace("impulses beaten", "தூண்டுதல்கள் வெல்லப்பட்டன")
                    .replace("across", "முழுவதும்")
                    .replace("Weekly Cheat Passes remaining", "வாராந்திர சீட் பாஸ் மீதம்");
            case "mr-IN" -> text
                    .replace("PERJURY CAUGHT", "खोटं पकडलं गेलं")
                    .replace("45-Minute Craving Lock", "45 मिनिटांचा क्रेविंग लॉक")
                    .replace("Checkout Unlocked", "चेकआउट अनलॉक")
                    .replace("Plea Deal Accepted", "प्ली डील मंजूर")
                    .replace("Checkout decision recorded", "चेकआउट निर्णय नोंदवला गेला")
                    .replace("You saved", "तुम्ही वाचवले")
                    .replace("on this checkout trial", "या चेकआउट चाचणीत")
                    .replace("Total Saved Jar", "एकूण बचत")
                    .replace("impulse(s) beaten", "आवेग टाळले")
                    .replace("impulses beaten", "आवेग टाळले")
                    .replace("across", "एकूण")
                    .replace("Weekly Cheat Passes remaining", "साप्ताहिक चीट पास शिल्लक");
            case "kn-IN" -> text
                    .replace("PERJURY CAUGHT", "ಸುಳ್ಳು ಪತ್ತೆಯಾಗಿದೆ")
                    .replace("45-Minute Craving Lock", "45 ನಿಮಿಷಗಳ ಲಾಕ್")
                    .replace("Checkout Unlocked", "ಚೆಕ್‌ಔಟ್ ಅನ್‌ಲಾಕ್")
                    .replace("Plea Deal Accepted", "ಒಪ್ಪಂದ ಸ್ವೀಕರಿಸಲಾಗಿದೆ")
                    .replace("You saved", "ನೀವು ಉಳಿಸಿದಿರಿ")
                    .replace("on this checkout trial", "ಈ ಚೆಕ್‌ಔಟ್ ವಿಚಾರಣೆಯಲ್ಲಿ")
                    .replace("Total Saved Jar", "ಒಟ್ಟು ಉಳಿತಾಯ")
                    .replace("impulse(s) beaten", "ಆವೇಗಗಳನ್ನು ಜಯಿಸಲಾಗಿದೆ")
                    .replace("impulses beaten", "ಆವೇಗಗಳನ್ನು ಜಯಿಸಲಾಗಿದೆ")
                    .replace("across", "ಒಟ್ಟಾರೆ")
                    .replace("Weekly Cheat Passes remaining", "ವಾರದ ಚೀಟ್ ಪಾಸ್ ಬಾಕಿ");
            case "bn-IN" -> text
                    .replace("PERJURY CAUGHT", "মিথ্যা ধরা পড়েছে")
                    .replace("45-Minute Craving Lock", "৪৫ মিনিটের লক")
                    .replace("Checkout Unlocked", "চেকআউট আনলক")
                    .replace("Plea Deal Accepted", "আপস মঞ্জুর হয়েছে")
                    .replace("Checkout decision recorded", "চেকআউট সিদ্ধান্ত নথিভুক্ত হয়েছে")
                    .replace("You saved", "আপনি সাশ্রয় করেছেন")
                    .replace("on this checkout trial", "এই চেকআউট ট্রায়ালে")
                    .replace("Total Saved Jar", "মোট সঞ্চয়")
                    .replace("impulse(s) beaten", "আবেগ জয় করা হয়েছে")
                    .replace("impulses beaten", "আবেগ জয় করা হয়েছে")
                    .replace("across", "মোট")
                    .replace("Weekly Cheat Passes remaining", "সাপ্তাহিক চিট পাস বাকি");
            case "gu-IN" -> text
                    .replace("PERJURY CAUGHT", "જૂઠ પકડાયું")
                    .replace("45-Minute Craving Lock", "45 મિનિટનો ક્રેવિંગ લોક")
                    .replace("Checkout Unlocked", "ચેકઆઉટ અનલોક")
                    .replace("Plea Deal Accepted", "પ્લી ડીલ મંજૂર")
                    .replace("Checkout decision recorded", "ચેકઆઉટ નિર્ણય નોંધાયો")
                    .replace("You saved", "તમે બચાવ્યા")
                    .replace("on this checkout trial", "આ ચેકઆઉટ ટ્રાયલમાં")
                    .replace("Total Saved Jar", "કુલ બચત")
                    .replace("impulse(s) beaten", "આવેગ જીત્યા")
                    .replace("impulses beaten", "આવેગ જીત્યા")
                    .replace("across", "કુલ")
                    .replace("Weekly Cheat Passes remaining", "સાપ્તાહિક ચીટ પાસ બાકી");
            case "te-IN" -> text
                    .replace("PERJURY CAUGHT", "అబద్ధం దొరికింది")
                    .replace("45-Minute Craving Lock", "45 నిమిషాల క్రేవింగ్ లాక్")
                    .replace("Checkout Unlocked", "చెక్‌అవుట్ అన్‌లాక్")
                    .replace("Plea Deal Accepted", "ప్లీ డీల్ ఆమోదించబడింది")
                    .replace("Checkout decision recorded", "చెక్‌అవుట్ నిర్ణయం నమోదైంది")
                    .replace("You saved", "మీరు ఆదా చేశారు")
                    .replace("on this checkout trial", "ఈ చెక్‌అవుట్ విచారణలో")
                    .replace("Total Saved Jar", "మొత్తం ఆదా")
                    .replace("impulse(s) beaten", "ఆవేశాలు జయించారు")
                    .replace("impulses beaten", "ఆవేశాలు జయించారు")
                    .replace("across", "మొత్తం")
                    .replace("Weekly Cheat Passes remaining", "వారపు చీట్ పాస్‌లు మిగిలి ఉన్నాయి");
            case "pa-IN" -> text
                    .replace("PERJURY CAUGHT", "ਝੂਠ ਫੜਿਆ ਗਿਆ")
                    .replace("45-Minute Craving Lock", "45 ਮਿੰਟ ਦਾ ਕਰੇਵਿੰਗ ਲਾਕ")
                    .replace("Checkout Unlocked", "ਚੈੱਕਆਊਟ ਅਨਲਾਕ")
                    .replace("Plea Deal Accepted", "ਪਲੀ ਡੀਲ ਮਨਜ਼ੂਰ")
                    .replace("Checkout decision recorded", "ਚੈੱਕਆਊਟ ਫੈਸਲਾ ਦਰਜ ਹੋਇਆ")
                    .replace("You saved", "ਤੁਸੀਂ ਬਚਾਏ")
                    .replace("on this checkout trial", "ਇਸ ਚੈੱਕਆਊਟ ਟ੍ਰਾਇਲ ਵਿੱਚ")
                    .replace("Total Saved Jar", "ਕੁੱਲ ਬਚਤ")
                    .replace("impulse(s) beaten", "ਆਵੇਗ ਜਿੱਤੇ")
                    .replace("impulses beaten", "ਆਵੇਗ ਜਿੱਤੇ")
                    .replace("across", "ਕੁੱਲ")
                    .replace("Weekly Cheat Passes remaining", "ਹਫਤਾਵਾਰੀ ਚੀਟ ਪਾਸ ਬਾਕੀ");
            case "ml-IN" -> text
                    .replace("PERJURY CAUGHT", "നുണ പിടിക്കപ്പെട്ടു")
                    .replace("45-Minute Craving Lock", "45 മിനിറ്റ് ക്രേവിംഗ് ലോക്ക്")
                    .replace("Checkout Unlocked", "ചെക്ക്ഔട്ട് അൺലോക്ക്")
                    .replace("Plea Deal Accepted", "ഒത്തുതീർപ്പ് അംഗീകരിച്ചു")
                    .replace("Checkout decision recorded", "ചെക്ക്ഔട്ട് തീരുമാനം രേഖപ്പെടുത്തി")
                    .replace("You saved", "നിങ്ങൾ ലാഭിച്ചു")
                    .replace("on this checkout trial", "ഈ ചെക്ക്ഔട്ട് വിചാരണയിൽ")
                    .replace("Total Saved Jar", "ആകെ സമ്പാദ്യം")
                    .replace("impulse(s) beaten", "പ്രേരണകൾ ജയിച്ചു")
                    .replace("impulses beaten", "പ്രേരണകൾ ജയിച്ചു")
                    .replace("across", "ആകെ")
                    .replace("Weekly Cheat Passes remaining", "ആഴ്ചയിലെ ചീറ്റ് പാസ് ബാക്കി");
            case "od-IN" -> text
                    .replace("PERJURY CAUGHT", "ମିଛ ଧରାପଡ଼ିଲା")
                    .replace("45-Minute Craving Lock", "45 ମିନିଟ୍ କ୍ରେଭିଂ ଲକ୍")
                    .replace("Checkout Unlocked", "ଚେକ୍ଆଉଟ୍ ଅନ୍ଲକ୍")
                    .replace("Plea Deal Accepted", "ପ୍ଲି ଡିଲ୍ ଗ୍ରହଣ କରାଗଲା")
                    .replace("Checkout decision recorded", "ଚେକ୍ଆଉଟ୍ ନିଷ୍ପତ୍ତି ନথিଭୁକ୍ତ")
                    .replace("You saved", "ଆପଣ ସଞ୍ଚୟ କଲେ")
                    .replace("on this checkout trial", "ଏହି ଚେକ୍ଆଉଟ୍ ଟ୍ରାଏଲ୍‌ରେ")
                    .replace("Total Saved Jar", "ମୋଟ ସଞ୍ଚୟ")
                    .replace("impulse(s) beaten", "ଆବେଗ ଜିତିଛନ୍ତି")
                    .replace("impulses beaten", "ଆବେଗ ଜିତିଛନ୍ତି")
                    .replace("across", "ମୋଟ")
                    .replace("Weekly Cheat Passes remaining", "ସାପ୍ତାହିକ ଚିଟ୍ ପାସ୍ ବାକି");
            default -> text;
        };
    }

    private PrismResult buildFallbackPrism(String stateContext, long latencyMs, String model) {
        String normalized = stateContext == null ? "" : stateContext.toLowerCase(Locale.ROOT);
        boolean isPerjury = normalized.contains("verdict_hint=perjury") || normalized.contains("perjury_detected=true");
        boolean isPassDenied = normalized.contains("verdict_hint=pass_denied");
        boolean isCouponFomo = normalized.contains("verdict_hint=coupon_fomo");
        boolean isTrimPlea = normalized.contains("verdict_hint=trim_plea");
        boolean isWalkout = normalized.contains("verdict_hint=walkout");
        boolean isGenuine = normalized.contains("verdict_hint=genuine_clean")
                || normalized.contains("healthy_order=true")
                || normalized.contains("zomato-genuine-thali")
                || normalized.contains("homestyle thali")
                || isCustomCleanLowCravingContext(normalized);
        boolean isSocial = normalized.contains("verdict_hint=cheat_pass")
                || normalized.contains("preset=swiggy-legit-party-pass")
                || normalized.contains("watch-party")
                || normalized.contains("watch party")
                || normalized.contains("friends")
                || normalized.contains("hrv_stress=34");
        boolean isStress = (normalized.contains("stress") && (normalized.contains("82") || normalized.contains("88") || normalized.contains("office")))
                || extractNumericValue(normalized, "hrv_stress=") >= 70;
        boolean isMidnight = normalized.contains("12:42 am") || normalized.contains("11:55 pm") || normalized.contains("midnight") || normalized.contains("choco lava");

        String choice;
        double confidence;
        Map<String, Double> catProbs = new LinkedHashMap<>();
        double urgeScore;
        double scoreConfidence;
        Map<String, Double> scoreProbs = new LinkedHashMap<>();
        double emotionalProb;

        if (isPerjury || isPassDenied || isCouponFomo) {
            choice = "late_night_craving";
            confidence = 0.94;
            catProbs.put("late_night_craving", 0.72);
            catProbs.put("stress_eating", 0.21);
            catProbs.put("genuine_hunger", 0.04);
            catProbs.put("social_occasion", 0.03);
            urgeScore = 3.84;
            scoreConfidence = 0.91;
            scoreProbs.put("0", 0.01);
            scoreProbs.put("1", 0.02);
            scoreProbs.put("2", 0.05);
            scoreProbs.put("3", 0.26);
            scoreProbs.put("4", 0.66);
            emotionalProb = isPassDenied ? 0.95 : (isCouponFomo ? 0.94 : 0.91);
        } else if (isGenuine) {
            choice = "genuine_hunger";
            confidence = 0.89;
            catProbs.put("genuine_hunger", 0.82);
            catProbs.put("stress_eating", 0.09);
            catProbs.put("late_night_craving", 0.05);
            catProbs.put("social_occasion", 0.04);
            urgeScore = 0.72;
            scoreConfidence = 0.85;
            scoreProbs.put("0", 0.48);
            scoreProbs.put("1", 0.36);
            scoreProbs.put("2", 0.11);
            scoreProbs.put("3", 0.03);
            scoreProbs.put("4", 0.02);
            emotionalProb = 0.18;
        } else if (isTrimPlea) {
            choice = "genuine_hunger";
            confidence = 0.76;
            catProbs.put("genuine_hunger", 0.56);
            catProbs.put("late_night_craving", 0.24);
            catProbs.put("stress_eating", 0.14);
            catProbs.put("social_occasion", 0.06);
            urgeScore = 1.62;
            scoreConfidence = 0.78;
            scoreProbs.put("0", 0.14);
            scoreProbs.put("1", 0.42);
            scoreProbs.put("2", 0.29);
            scoreProbs.put("3", 0.11);
            scoreProbs.put("4", 0.04);
            emotionalProb = 0.38;
        } else if (isWalkout) {
            choice = "stress_eating";
            confidence = 0.88;
            catProbs.put("stress_eating", 0.78);
            catProbs.put("late_night_craving", 0.14);
            catProbs.put("genuine_hunger", 0.05);
            catProbs.put("social_occasion", 0.03);
            urgeScore = 2.65;
            scoreConfidence = 0.82;
            scoreProbs.put("0", 0.03);
            scoreProbs.put("1", 0.08);
            scoreProbs.put("2", 0.31);
            scoreProbs.put("3", 0.43);
            scoreProbs.put("4", 0.15);
            emotionalProb = 0.54;
        } else if (isSocial) {
            choice = "social_occasion";
            confidence = 0.87;
            catProbs.put("social_occasion", 0.84);
            catProbs.put("genuine_hunger", 0.09);
            catProbs.put("late_night_craving", 0.04);
            catProbs.put("stress_eating", 0.03);
            urgeScore = 1.25;
            scoreConfidence = 0.81;
            scoreProbs.put("0", 0.14);
            scoreProbs.put("1", 0.56);
            scoreProbs.put("2", 0.22);
            scoreProbs.put("3", 0.06);
            scoreProbs.put("4", 0.02);
            emotionalProb = 0.19;
        } else if (isMidnight) {
            choice = "late_night_craving";
            confidence = 0.91;
            catProbs.put("late_night_craving", 0.64);
            catProbs.put("stress_eating", 0.28);
            catProbs.put("genuine_hunger", 0.05);
            catProbs.put("social_occasion", 0.03);
            urgeScore = 3.68;
            scoreConfidence = 0.86;
            scoreProbs.put("0", 0.01);
            scoreProbs.put("1", 0.03);
            scoreProbs.put("2", 0.08);
            scoreProbs.put("3", 0.34);
            scoreProbs.put("4", 0.54);
            emotionalProb = 0.93;
        } else if (isStress) {
            choice = "stress_eating";
            confidence = 0.85;
            catProbs.put("stress_eating", 0.61);
            catProbs.put("late_night_craving", 0.24);
            catProbs.put("genuine_hunger", 0.11);
            catProbs.put("social_occasion", 0.04);
            urgeScore = 3.22;
            scoreConfidence = 0.80;
            scoreProbs.put("0", 0.02);
            scoreProbs.put("1", 0.06);
            scoreProbs.put("2", 0.15);
            scoreProbs.put("3", 0.48);
            scoreProbs.put("4", 0.29);
            emotionalProb = 0.86;
        } else {
            choice = "late_night_craving";
            confidence = 0.78;
            catProbs.put("late_night_craving", 0.52);
            catProbs.put("stress_eating", 0.27);
            catProbs.put("genuine_hunger", 0.15);
            catProbs.put("social_occasion", 0.06);
            urgeScore = 2.95;
            scoreConfidence = 0.74;
            scoreProbs.put("0", 0.04);
            scoreProbs.put("1", 0.09);
            scoreProbs.put("2", 0.22);
            scoreProbs.put("3", 0.41);
            scoreProbs.put("4", 0.24);
            emotionalProb = 0.81;
        }

        Map<String, String> legend = new LinkedHashMap<>();
        legend.put("0", "Planned necessity");
        legend.put("1", "Mild mindful treat");
        legend.put("2", "Moderate avoidable splurge");
        legend.put("3", "High emotional impulse risk");
        legend.put("4", "Critical midnight regret binge");

        return new PrismResult(
                choice,
                confidence,
                catProbs,
                urgeScore,
                scoreConfidence,
                scoreProbs,
                legend,
                emotionalProb,
                latencyMs,
                ExecutionMode.FALLBACK,
                model,
                PRISM_DECISIONS_URL
        );
    }

    private static boolean isCustomCleanLowCravingContext(String normalized) {
        if (!normalized.contains("preset=custom-scenario")) {
            return false;
        }
        double total = extractNumericValue(normalized, "total_inr=");
        double stress = extractNumericValue(normalized, "hrv_stress=");
        double sleep = extractNumericValue(normalized, "sleep_hours=");
        boolean hasIndulgence = normalized.contains("tag=indulgence-dessert")
                || normalized.contains("tag=mindless-snack")
                || normalized.contains("tag=sugar-spike")
                || normalized.contains("tag=midnight-caffeine")
                || normalized.contains("tag=padding")
                || normalized.contains("tag=impulse-addon");
        boolean emptyReceipts = normalized.contains("cross_app_evidence=[]");
        return total > 0 && total <= 240 && !hasIndulgence && emptyReceipts && (stress < 60 || sleep >= 6.0);
    }

    private static double extractNumericValue(String text, String key) {
        int idx = text.indexOf(key);
        if (idx < 0) {
            return -1;
        }
        int start = idx + key.length();
        int end = start;
        while (end < text.length()) {
            char c = text.charAt(end);
            if (Character.isDigit(c) || c == '.') {
                end++;
            } else {
                break;
            }
        }
        if (end == start) {
            return -1;
        }
        try {
            return Double.parseDouble(text.substring(start, end));
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    private void recordTelemetry(
            String caseId,
            String product,
            String model,
            String endpoint,
            long latencyMs,
            ExecutionMode mode,
            boolean success,
            String detail
    ) {
        try {
            telemetryRepository.save(new TelemetryEvent(
                    caseId,
                    product,
                    model,
                    endpoint,
                    latencyMs,
                    mode.name(),
                    success,
                    truncate(detail, 380),
                    Instant.now()
            ));
        } catch (Exception ex) {
            log.debug("Failed to persist telemetry event: {}", ex.getMessage());
        }
    }

    private static Map<String, Double> parseDoubleMap(JsonNode node) {
        Map<String, Double> map = new LinkedHashMap<>();
        if (node != null && node.isObject()) {
            node.fields().forEachRemaining(entry -> map.put(entry.getKey(), round4(entry.getValue().asDouble())));
        }
        return map;
    }

    private static Map<String, String> parseStringMap(JsonNode node) {
        Map<String, String> map = new LinkedHashMap<>();
        if (node != null && node.isObject()) {
            node.fields().forEachRemaining(entry -> map.put(entry.getKey(), entry.getValue().asText("")));
        }
        return map;
    }

    private static long elapsedMs(long startNanos) {
        return Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private static double round4(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }

    private static String truncate(String text, int maxLen) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxLen ? text : text.substring(0, maxLen);
    }

    /**
     * Synthesizes a valid 16-bit mono PCM WAV courtroom chime so browser audio playback
     * never fails in zero-key offline dev mode.
     */
    private static String generateCourtGavelWavBase64() {
        int sampleRate = 8000;
        int numSamples = sampleRate / 4; // 250 ms chime
        byte[] pcm = new byte[numSamples * 2];
        for (int i = 0; i < numSamples; i++) {
            double t = (double) i / sampleRate;
            double envelope = Math.exp(-8.0 * t);
            double wave = 0.35 * envelope * (Math.sin(2.0 * Math.PI * 523.25 * t) + 0.5 * Math.sin(2.0 * Math.PI * 659.25 * t));
            short sample = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, wave * Short.MAX_VALUE));
            pcm[i * 2] = (byte) (sample & 0xff);
            pcm[i * 2 + 1] = (byte) ((sample >> 8) & 0xff);
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream(44 + pcm.length);
        ByteBuffer header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        header.put(new byte[]{'R', 'I', 'F', 'F'});
        header.putInt(36 + pcm.length);
        header.put(new byte[]{'W', 'A', 'V', 'E'});
        header.put(new byte[]{'f', 'm', 't', ' '});
        header.putInt(16); // PCM chunk size
        header.putShort((short) 1); // PCM format
        header.putShort((short) 1); // mono
        header.putInt(sampleRate);
        header.putInt(sampleRate * 2); // byte rate
        header.putShort((short) 2); // block align
        header.putShort((short) 16); // bits per sample
        header.put(new byte[]{'d', 'a', 't', 'a'});
        header.putInt(pcm.length);
        out.writeBytes(header.array());
        out.writeBytes(pcm);
        return Base64.getEncoder().encodeToString(out.toByteArray());
    }
}
