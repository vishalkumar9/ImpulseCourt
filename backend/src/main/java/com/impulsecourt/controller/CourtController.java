package com.impulsecourt.controller;

import com.impulsecourt.entity.CourtCase;
import com.impulsecourt.service.CourtService;
import com.impulsecourt.service.CourtService.GuardrailSummary;
import com.impulsecourt.service.CourtService.InterceptRequest;
import com.impulsecourt.service.CourtService.InterceptResponse;
import com.impulsecourt.service.CourtroomService;
import com.impulsecourt.service.CourtroomService.CompletePaymentRequest;
import com.impulsecourt.service.CourtroomService.CompletePaymentResponse;
import com.impulsecourt.service.CourtroomService.DefendTextRequest;
import com.impulsecourt.service.CourtroomService.DefenseResponse;
import com.impulsecourt.service.CourtroomService.WalkOutRequest;
import com.impulsecourt.service.CourtroomService.WalkOutResponse;
import com.impulsecourt.service.MayuraTranslationService;
import com.impulsecourt.service.MayuraTranslationService.LocalizeVerdictRequest;
import com.impulsecourt.service.MayuraTranslationService.LocalizedSavingsResponse;
import com.impulsecourt.service.MayuraTranslationService.LocalizedVerdictResponse;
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
@RequestMapping("/api/court")
public class CourtController {

    private final CourtService courtService;
    private final CourtroomService courtroomService;
    private final MayuraTranslationService mayuraTranslationService;

    public CourtController(
            CourtService courtService,
            CourtroomService courtroomService,
            MayuraTranslationService mayuraTranslationService
    ) {
        this.courtService = courtService;
        this.courtroomService = courtroomService;
        this.mayuraTranslationService = mayuraTranslationService;
    }

    @PostMapping("/intercept")
    public InterceptResponse interceptCheckout(
            @RequestBody(required = false) InterceptRequest request,
            HttpServletRequest servletRequest
    ) {
        String clientIp = extractClientIp(servletRequest);
        return courtService.interceptCheckout(request, clientIp);
    }

    @PostMapping("/defend-text")
    public DefenseResponse defendWithText(
            @RequestBody DefendTextRequest request,
            HttpServletRequest servletRequest
    ) {
        String clientIp = extractClientIp(servletRequest);
        return courtroomService.defendWithText(request, clientIp);
    }

    @PostMapping(value = "/defend-voice", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public DefenseResponse defendWithVoice(
            @RequestParam("caseId") String caseId,
            @RequestParam("file") MultipartFile audioFile,
            @RequestParam(value = "languageCode", defaultValue = "unknown") String languageCode,
            @RequestParam(value = "speaker", required = false) String speaker,
            @RequestParam(value = "persona", defaultValue = "didi") String persona,
            @RequestParam(value = "useCheatPass", defaultValue = "false") boolean useCheatPass,
            @RequestParam(value = "fallbackTranscript", required = false) String fallbackTranscript,
            HttpServletRequest servletRequest
    ) throws IOException {
        if (audioFile == null || audioFile.isEmpty()) {
            throw new IllegalArgumentException("Audio file must not be empty");
        }
        String clientIp = extractClientIp(servletRequest);
        return courtroomService.defendWithVoice(
                caseId,
                audioFile.getBytes(),
                audioFile.getOriginalFilename(),
                languageCode,
                speaker,
                persona,
                useCheatPass,
                fallbackTranscript,
                clientIp
        );
    }

    @PostMapping("/walkout")
    public WalkOutResponse completeWalkout(
            @RequestBody WalkOutRequest request,
            HttpServletRequest servletRequest
    ) {
        String clientIp = extractClientIp(servletRequest);
        return courtroomService.completeWalkout(request, clientIp);
    }

    @PostMapping("/complete-payment")
    public CompletePaymentResponse completePayment(@RequestBody CompletePaymentRequest request) {
        return courtroomService.completePayment(request);
    }

    @GetMapping("/guardrail")
    public GuardrailSummary getGuardrailState() {
        return courtroomService.getGuardrailSummary();
    }

    @GetMapping("/guardrail/localized")
    public LocalizedSavingsResponse getLocalizedGuardrailState(
            @RequestParam(value = "targetLanguage", defaultValue = "hi-IN") String targetLanguage,
            @RequestParam(value = "mode", required = false) String mode,
            HttpServletRequest servletRequest
    ) {
        String clientIp = extractClientIp(servletRequest);
        return mayuraTranslationService.localizeGuardrailSummary(targetLanguage, mode, clientIp);
    }

    @PostMapping("/localize-verdict")
    public LocalizedVerdictResponse localizeVerdict(
            @RequestBody LocalizeVerdictRequest request,
            HttpServletRequest servletRequest
    ) {
        String clientIp = extractClientIp(servletRequest);
        return mayuraTranslationService.localizeVerdict(request, clientIp);
    }

    @PostMapping("/guardrail/reset")
    public GuardrailSummary resetGuardrailState() {
        return courtroomService.resetGuardrailState();
    }

    @GetMapping("/cases")
    public List<CourtCase> listRecentCases() {
        return courtService.listRecentCases();
    }

    static String extractClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
