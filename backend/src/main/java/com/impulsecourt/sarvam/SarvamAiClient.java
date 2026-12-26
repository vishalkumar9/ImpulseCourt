package com.impulsecourt.sarvam;

import com.fasterxml.jackson.databind.JsonNode;
import com.impulsecourt.config.SarvamProperties;
import com.impulsecourt.entity.TelemetryEvent;
import com.impulsecourt.repository.TelemetryEventRepository;
import com.impulsecourt.sarvam.SarvamModels.CacheStats;
import com.impulsecourt.sarvam.SarvamModels.ChatResult;
import com.impulsecourt.sarvam.SarvamModels.ExecutionMode;
import com.impulsecourt.sarvam.SarvamModels.PrismResult;
import com.impulsecourt.sarvam.SarvamModels.ProductSpec;
import com.impulsecourt.sarvam.SarvamModels.SttResult;
import com.impulsecourt.sarvam.SarvamModels.TtsResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpClient;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Central Sarvam AI integration client powering ImpulseCourt across 4 core Sarvam products:
 * <ol>
 *   <li>Saaras v4 ({@value #SAARAS_STT_URL}, {@code mode="codemix"}) — Hinglish voice STT</li>
 *   <li>Sarvam Prism ({@value #PRISM_DECISIONS_URL}) — ~44 ms System-1 probability scoring</li>
 *   <li>Sarvam 105B Conversations ({@value #SARVAM_105B_CHAT_URL}) — Hinglish courtroom dialogue</li>
 *   <li>Bulbul v4 Flash ({@value #BULBUL_TTS_URL}) — expressive Indian prosecutor TTS</li>
 * </ol>
 * Includes built-in Credit Shields: opening-audio {@link ConcurrentHashMap} cache, per-IP rate limiting,
 * and deterministic offline dev fallback when {@code SARVAM_API_KEY} is unset.
 */
@Service
public class SarvamAiClient {

    private static final Logger log = LoggerFactory.getLogger(SarvamAiClient.class);

    // Explicit canonical Sarvam AI API endpoints
    public static final String SAARAS_STT_URL = "https://api.sarvam.ai/speech-to-text";
    public static final String PRISM_DECISIONS_URL = "https://api.sarvam.ai/v2/systemone";
    public static final String SARVAM_105B_CHAT_URL = "https://api.sarvam.ai/v2/chat/completions";
    public static final String BULBUL_TTS_URL = "https://api.sarvam.ai/text-to-speech";

    private static final String SAARAS_STT_PATH = "/speech-to-text";
    private static final String PRISM_DECISIONS_PATH = "/v2/systemone";
    private static final String SARVAM_105B_CHAT_PATH = "/v2/chat/completions";
    private static final String BULBUL_TTS_PATH = "/text-to-speech";

    private static final String FALLBACK_CHIME_WAV_BASE64 = generateCourtGavelWavBase64();

    // Bulbul v4 Flash natively supports these 11 BCP-47 language codes; Maithili (mai-IN) Devanagari
    // routes through hi-IN phonology so Maithili speech synthesizes smoothly without 400 errors.
    private static final Set<String> BULBUL_V4_SUPPORTED_LANGUAGES = Set.of(
            "hi-IN", "en-IN", "mr-IN", "bn-IN", "gu-IN", "kn-IN",
            "ml-IN", "od-IN", "pa-IN", "ta-IN", "te-IN"
    );

    private final SarvamProperties properties;
    private final IpRateLimiter rateLimiter;
    private final TelemetryEventRepository telemetryRepository;
    private final RestClient restClient;

    // Credit Shield #1: Opening prosecutor audio cache keyed by scenario/text hash
    private final ConcurrentHashMap<String, TtsResult> openingAudioCache = new ConcurrentHashMap<>();

    public SarvamAiClient(
            SarvamProperties properties,
            IpRateLimiter rateLimiter,
            TelemetryEventRepository telemetryRepository
    ) {
        this.properties = properties;
        this.rateLimiter = rateLimiter;
        this.telemetryRepository = telemetryRepository;

        HttpClient jdkClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(1000, properties.connectTimeoutMs())))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(jdkClient);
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
        rateLimiter.checkAndConsume(clientIp);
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

        try {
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
            multipartBody.add("language_code", (languageCode == null || languageCode.isBlank()) ? "unknown" : languageCode);

            JsonNode response = restClient.post()
                    .uri(SAARAS_STT_PATH)
                    .header("api-subscription-key", properties.apiKey())
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(multipartBody)
                    .retrieve()
                    .body(JsonNode.class);

            long latencyMs = elapsedMs(startNanos);
            String transcript = response != null ? response.path("transcript").asText("") : "";
            String detectedLang = response != null ? response.path("language_code").asText("hi-IN") : "hi-IN";
            double probability = response != null ? response.path("language_probability").asDouble(0.95) : 0.95;
            String requestId = response != null ? response.path("request_id").asText(UUID.randomUUID().toString()) : UUID.randomUUID().toString();

            recordTelemetry(caseId, "Saaras v4", model, SAARAS_STT_URL, latencyMs, ExecutionMode.LIVE, true,
                    "mode=codemix, lang=" + detectedLang);
            return new SttResult(transcript, detectedLang, probability, latencyMs, ExecutionMode.LIVE, model, SAARAS_STT_URL, requestId);
        } catch (Exception ex) {
            long latencyMs = elapsedMs(startNanos);
            log.warn("Saaras v4 live call failed ({}); using offline fallback", ex.getMessage());
            recordTelemetry(caseId, "Saaras v4", model, SAARAS_STT_URL, latencyMs, ExecutionMode.FALLBACK, false,
                    "Upstream fallback: " + truncate(ex.getMessage(), 180));
            return buildFallbackStt(audioBytes, languageCode, latencyMs, model);
        }
    }

    /**
     * 2. Sarvam Prism — System-1 calibrated probability scoring ({@code choice}, {@code score}, {@code noul}).
     */
    public PrismResult evaluateImpulseState(String caseId, String stateContext, String clientIp) {
        rateLimiter.checkAndConsume(clientIp);
        String model = properties.models().prism();
        long startNanos = System.nanoTime();

        if (!properties.isLiveEnabled()) {
            long latencyMs = elapsedMs(startNanos);
            PrismResult fallback = buildFallbackPrism(stateContext, latencyMs, model);
            recordTelemetry(caseId, "Sarvam Prism", model, PRISM_DECISIONS_URL, latencyMs, ExecutionMode.FALLBACK, true,
                    "Offline dev fallback (category=" + fallback.impulseCategory() + ")");
            return fallback;
        }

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
            log.warn("Sarvam Prism live call failed ({}); using offline fallback", ex.getMessage());
            PrismResult fallback = buildFallbackPrism(stateContext, latencyMs, model);
            recordTelemetry(caseId, "Sarvam Prism", model, PRISM_DECISIONS_URL, latencyMs, ExecutionMode.FALLBACK, false,
                    "Upstream fallback: " + truncate(ex.getMessage(), 180));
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
        rateLimiter.checkAndConsume(clientIp);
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

        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", model);
            payload.put("temperature", 0.45);
            payload.put("max_tokens", 220);
            payload.put("messages", List.of(
                    Map.of("role", "system", "content", systemPrompt),
                    Map.of("role", "user", "content", userPrompt)
            ));

            JsonNode response = restClient.post()
                    .uri(SARVAM_105B_CHAT_PATH)
                    .header("Authorization", "Bearer " + properties.apiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(JsonNode.class);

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
                    ExecutionMode.LIVE, true, "chars=" + content.length());
            return new ChatResult(content, latencyMs, ExecutionMode.LIVE, model, SARVAM_105B_CHAT_URL, requestId);
        } catch (Exception ex) {
            long latencyMs = elapsedMs(startNanos);
            log.warn("Sarvam 105B Conversations live call failed ({}); using offline fallback", ex.getMessage());
            recordTelemetry(caseId, "Sarvam 105B Conversations", model, SARVAM_105B_CHAT_URL, latencyMs,
                    ExecutionMode.FALLBACK, false, "Upstream fallback: " + truncate(ex.getMessage(), 180));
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
        String model = properties.models().bulbul();
        String effectiveLang = (languageCode == null || languageCode.isBlank())
                ? properties.tts().defaultLanguageCode()
                : languageCode;
        String effectiveSpeaker = (speaker == null || speaker.isBlank())
                ? properties.tts().defaultSpeaker()
                : speaker;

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
                        ExecutionMode.CACHE, true, "Credit Shield cache hit (key=" + cacheKey + ")");
                return cacheHit;
            }
        }

        rateLimiter.checkAndConsume(clientIp);
        long startNanos = System.nanoTime();

        if (!properties.isLiveEnabled()) {
            long latencyMs = elapsedMs(startNanos);
            TtsResult fallback = new TtsResult(
                    FALLBACK_CHIME_WAV_BASE64,
                    "audio/wav",
                    effectiveLang,
                    effectiveSpeaker,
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
                    ExecutionMode.FALLBACK, true, "Offline dev fallback chime WAV (speaker=" + effectiveSpeaker + ")");
            return fallback;
        }

        try {
            String bulbulLanguageCode = resolveBulbulLanguageCode(effectiveLang);
            String ttsText = normalizeTextForTts(truncate(text, 2400), effectiveLang);

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("text", ttsText);
            payload.put("language_code", bulbulLanguageCode);
            payload.put("model", model);
            payload.put("speaker", effectiveSpeaker);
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
                    effectiveSpeaker,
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
                    ExecutionMode.LIVE, true, "speaker=" + effectiveSpeaker + ", " + langNote);
            return result;
        } catch (Exception ex) {
            long latencyMs = elapsedMs(startNanos);
            log.warn("Bulbul v4 Flash live call failed ({}); using offline fallback audio", ex.getMessage());
            recordTelemetry(caseId, "Bulbul v4 Flash", model, BULBUL_TTS_URL, latencyMs,
                    ExecutionMode.FALLBACK, false, "Upstream fallback: " + truncate(ex.getMessage(), 180));
            return new TtsResult(
                    FALLBACK_CHIME_WAV_BASE64,
                    "audio/wav",
                    effectiveLang,
                    effectiveSpeaker,
                    latencyMs,
                    ExecutionMode.FALLBACK,
                    model,
                    BULBUL_TTS_URL,
                    cacheKey,
                    "fallback-tts-" + UUID.randomUUID().toString().substring(0, 8)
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
                        "Transcribes Hinglish and Indian-English voice defenses with mode=codemix"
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
                        "Generates sharp Hinglish prosecutor indictments citing cart, Fitbit, and cross-app history"
                ),
                new ProductSpec(
                        "Bulbul v4 Flash",
                        "Expressive Indian TTS",
                        properties.models().bulbul(),
                        BULBUL_TTS_URL,
                        "api-subscription-key",
                        "Synthesizes low-latency courtroom voice playback with preset audio caching"
                )
        );
    }

    public CacheStats getCreditShieldStats() {
        boolean cacheEnabled = properties.creditShield() != null && properties.creditShield().enableOpeningAudioCache();
        return new CacheStats(
                cacheEnabled,
                openingAudioCache.size(),
                List.copyOf(openingAudioCache.keySet()),
                rateLimiter.getMaxRequestsPerMinute()
        );
    }

    public void clearOpeningAudioCache() {
        openingAudioCache.clear();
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
        if (BULBUL_V4_SUPPORTED_LANGUAGES.contains(trimmed)) {
            return trimmed;
        }
        // Maithili (mai-IN) uses Devanagari script and synthesizes naturally via hi-IN phonology
        return "hi-IN";
    }

    private static String normalizeTextForTts(String text, String languageCode) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String currencyWord = switch (languageCode == null ? "hi-IN" : languageCode.trim()) {
            case "mr-IN" -> "रुपये ";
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

    private PrismResult buildFallbackPrism(String stateContext, long latencyMs, String model) {
        String normalized = stateContext == null ? "" : stateContext.toLowerCase(Locale.ROOT);
        boolean isPerjury = normalized.contains("verdict_hint=perjury") || normalized.contains("perjury_detected=true");
        boolean isPassDenied = normalized.contains("verdict_hint=pass_denied");
        boolean isCouponFomo = normalized.contains("verdict_hint=coupon_fomo");
        boolean isTrimPlea = normalized.contains("verdict_hint=trim_plea");
        boolean isWalkout = normalized.contains("verdict_hint=walkout");
        boolean isGenuine = normalized.contains("verdict_hint=genuine_clean")
                || normalized.contains("zomato-genuine-thali")
                || normalized.contains("homestyle thali")
                || isCustomCleanLowCravingContext(normalized);
        boolean isSocial = normalized.contains("verdict_hint=cheat_pass") || normalized.contains("party") || normalized.contains("friends") || normalized.contains("hrv_stress=34");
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
