package com.impulsecourt.sarvam;

import java.util.List;
import java.util.Map;

public final class SarvamModels {

    private SarvamModels() {
    }

    public enum ExecutionMode {
        LIVE,
        CACHE,
        FALLBACK
    }

    public record SttResult(
            String transcript,
            String languageCode,
            double languageProbability,
            long latencyMs,
            ExecutionMode executionMode,
            String model,
            String endpoint,
            String requestId
    ) {}

    public record PrismResult(
            String impulseCategory,
            double categoryConfidence,
            Map<String, Double> categoryProbabilities,
            double urgeSeverityScore,
            double urgeSeverityConfidence,
            Map<String, Double> urgeSeverityProbabilities,
            Map<String, String> urgeSeverityLegend,
            double emotionalImpulseProbability,
            long latencyMs,
            ExecutionMode executionMode,
            String model,
            String endpoint
    ) {}

    public record ChatResult(
            String content,
            long latencyMs,
            ExecutionMode executionMode,
            String model,
            String endpoint,
            String requestId
    ) {}

    public record TtsResult(
            String audioBase64,
            String mimeType,
            String languageCode,
            String speaker,
            long latencyMs,
            ExecutionMode executionMode,
            String model,
            String endpoint,
            String cacheKey,
            String requestId
    ) {}

    public record VisionParseResult(
            String jobId,
            String jobStatus,
            String extractedText,
            int pagesProcessed,
            int pollAttempts,
            long latencyMs,
            ExecutionMode executionMode,
            String model,
            String endpoint
    ) {}

    public record TranslationResult(
            String sourceText,
            String translatedText,
            String sourceLanguageCode,
            String targetLanguageCode,
            String mode,
            long latencyMs,
            ExecutionMode executionMode,
            String model,
            String endpoint,
            String cacheKey
    ) {}

    public record ProductSpec(
            String name,
            String category,
            String model,
            String endpoint,
            String authHeader,
            String purpose
    ) {}

    public record CacheStats(
            boolean openingAudioCacheEnabled,
            int cachedOpeningAudioEntries,
            List<String> cachedKeys,
            int rateLimitPerMinute,
            int cachedTranslationEntries
    ) {}
}
