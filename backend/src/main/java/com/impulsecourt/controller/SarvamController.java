package com.impulsecourt.controller;

import com.impulsecourt.sarvam.SarvamAiClient;
import com.impulsecourt.sarvam.SarvamModels.SttResult;
import com.impulsecourt.service.CourtService;
import com.impulsecourt.service.CourtService.TelemetrySummary;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

@RestController
@RequestMapping("/api")
public class SarvamController {

    private final SarvamAiClient sarvamAiClient;
    private final CourtService courtService;

    public SarvamController(SarvamAiClient sarvamAiClient, CourtService courtService) {
        this.sarvamAiClient = sarvamAiClient;
        this.courtService = courtService;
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

    @GetMapping("/telemetry")
    public TelemetrySummary getTelemetry() {
        return courtService.getTelemetrySummary();
    }
}
