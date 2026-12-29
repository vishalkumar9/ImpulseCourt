package com.impulsecourt.controller;

import com.impulsecourt.sarvam.SarvamAiClient;
import com.impulsecourt.sarvam.SarvamModels.SttResult;
import com.impulsecourt.sarvam.SarvamModels.TranslationResult;
import com.impulsecourt.service.CourtService;
import com.impulsecourt.service.CourtService.PersonaSpec;
import com.impulsecourt.service.CourtService.TelemetrySummary;
import com.impulsecourt.service.CourtService.VoiceLanguageSpec;
import com.impulsecourt.service.MayuraTranslationService;
import com.impulsecourt.service.MayuraTranslationService.SupportedLanguage;
import com.impulsecourt.service.MayuraTranslationService.TranslateTextRequest;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;

@RestController
@RequestMapping("/api")
public class SarvamController {

    private final SarvamAiClient sarvamAiClient;
    private final CourtService courtService;
    private final MayuraTranslationService mayuraTranslationService;

    public SarvamController(
            SarvamAiClient sarvamAiClient,
            CourtService courtService,
            MayuraTranslationService mayuraTranslationService
    ) {
        this.sarvamAiClient = sarvamAiClient;
        this.courtService = courtService;
        this.mayuraTranslationService = mayuraTranslationService;
    }

    /**
     * Direct voice transcription endpoint backed by Saaras v4 ({@code mode="codemix"}).
     */
    @PostMapping(value = "/sarvam/transcribe", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public SttResult transcribeVoice(
            @RequestParam("file") MultipartFile audioFile,
            @RequestParam(value = "languageCode", defaultValue = "unknown") String languageCode,
            @RequestParam(value = "caseId", required = false) String caseId,
            HttpServletRequest servletRequest
    ) throws IOException {
        if (audioFile == null || audioFile.isEmpty()) {
            throw new IllegalArgumentException("Audio file must not be empty");
        }
        String clientIp = CourtController.extractClientIp(servletRequest);
        return sarvamAiClient.transcribeSpeech(
                caseId,
                audioFile.getBytes(),
                audioFile.getOriginalFilename(),
                languageCode,
                clientIp
        );
    }

    /**
     * Direct vernacular translation endpoint backed by Mayura v1 ({@code POST /translate}).
     */
    @PostMapping("/sarvam/translate")
    public TranslationResult translateText(
            @RequestBody TranslateTextRequest request,
            HttpServletRequest servletRequest
    ) {
        String clientIp = CourtController.extractClientIp(servletRequest);
        return mayuraTranslationService.translateText(request, clientIp);
    }

    @GetMapping("/sarvam/languages")
    public List<SupportedLanguage> listSupportedLanguages() {
        return mayuraTranslationService.listSupportedLanguages();
    }

    @GetMapping("/sarvam/personas")
    public List<PersonaSpec> listPersonas() {
        return courtService.listPersonas();
    }

    @GetMapping("/sarvam/voice-languages")
    public List<VoiceLanguageSpec> listVoiceLanguages() {
        return courtService.listVoiceLanguages();
    }

    @GetMapping("/telemetry")
    public TelemetrySummary getTelemetry() {
        return courtService.getTelemetrySummary();
    }
}
