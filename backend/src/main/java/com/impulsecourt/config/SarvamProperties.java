package com.impulsecourt.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "sarvam")
public record SarvamProperties(
        String baseUrl,
        String apiKey,
        boolean liveMode,
        int connectTimeoutMs,
        int readTimeoutMs,
        Models models,
        Tts tts,
        CreditShield creditShield
) {
    public boolean isLiveEnabled() {
        return liveMode && apiKey != null && !apiKey.isBlank();
    }

    public record Models(
            String saaras,
            String prism,
            String chat,
            String bulbul
    ) {}

    public record Tts(
            String defaultLanguageCode,
            String defaultSpeaker,
            double pace,
            int sampleRate
    ) {}

    public record CreditShield(
            int rateLimitPerMinute,
            boolean enableOpeningAudioCache
    ) {}
}
