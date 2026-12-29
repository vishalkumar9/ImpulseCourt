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
        Vision vision,
        Translation translation,
        CreditShield creditShield
) {
    public boolean isLiveEnabled() {
        return liveMode && apiKey != null && !apiKey.isBlank();
    }

    public String effectiveVisionModel() {
        return (models != null && models.vision() != null && !models.vision().isBlank())
                ? models.vision()
                : "sarvam-vision";
    }

    public String effectiveMayuraModel() {
        return (models != null && models.mayura() != null && !models.mayura().isBlank())
                ? models.mayura()
                : "mayura:v1";
    }

    public Vision effectiveVision() {
        return vision != null ? vision : new Vision("en-IN", "json", 1000, 25);
    }

    public Translation effectiveTranslation() {
        return translation != null ? translation : new Translation("modern-colloquial", true);
    }

    public record Models(
            String saaras,
            String prism,
            String chat,
            String bulbul,
            String vision,
            String mayura
    ) {}

    public record Tts(
            String defaultLanguageCode,
            String defaultSpeaker,
            String didiSpeaker,
            String dadajiSpeaker,
            String coachSpeaker,
            String maaSpeaker,
            String gymbroSpeaker,
            String bestieSpeaker,
            double pace,
            int sampleRate
    ) {
        public String effectiveDidiSpeaker() {
            return (didiSpeaker != null && !didiSpeaker.isBlank()) ? didiSpeaker.trim() : "aparna_hi_customer";
        }

        public String effectiveDadajiSpeaker() {
            return (dadajiSpeaker != null && !dadajiSpeaker.isBlank()) ? dadajiSpeaker.trim() : "shubh_enhi_ads";
        }

        public String effectiveCoachSpeaker() {
            return (coachSpeaker != null && !coachSpeaker.isBlank()) ? coachSpeaker.trim() : "roopa_hi_companion";
        }

        public String effectiveMaaSpeaker() {
            return (maaSpeaker != null && !maaSpeaker.isBlank()) ? maaSpeaker.trim() : "ishita_hi_devotional";
        }

        public String effectiveGymbroSpeaker() {
            return (gymbroSpeaker != null && !gymbroSpeaker.isBlank()) ? gymbroSpeaker.trim() : "rohan_en_recovery";
        }

        public String effectiveBestieSpeaker() {
            return (bestieSpeaker != null && !bestieSpeaker.isBlank()) ? bestieSpeaker.trim() : "sunny_en_social";
        }
    }

    public record Vision(
            String defaultLanguage,
            String outputFormat,
            int pollIntervalMs,
            int maxPollAttempts
    ) {}

    public record Translation(
            String defaultMode,
            boolean enableTranslationCache
    ) {}

    public record CreditShield(
            int rateLimitPerMinute,
            boolean enableOpeningAudioCache
    ) {}
}
