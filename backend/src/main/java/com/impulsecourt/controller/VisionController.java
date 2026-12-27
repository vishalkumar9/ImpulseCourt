package com.impulsecourt.controller;

import com.impulsecourt.service.SarvamVisionService;
import com.impulsecourt.service.SarvamVisionService.VisionCartParseResponse;
import com.impulsecourt.service.SarvamVisionService.VisionParseOptions;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

@RestController
@RequestMapping("/api")
public class VisionController {

    private final SarvamVisionService sarvamVisionService;

    public VisionController(SarvamVisionService sarvamVisionService) {
        this.sarvamVisionService = sarvamVisionService;
    }

    /**
     * Day 4 — Real Cart Screenshot OCR endpoint backed by Sarvam Vision ({@code POST /doc-ai/v1/job/parse}).
     * Parses any Swiggy, Zomato, Zepto, Blinkit, or Amazon screenshot into structured cart items, fees,
     * and a hydrated Virtual Phone scenario (with optional immediate checkout interception).
     */
    @PostMapping(
            value = {"/vision/parse-cart", "/court/vision-cart"},
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE
    )
    public VisionCartParseResponse parseCartScreenshot(
            @RequestParam("file") MultipartFile screenshotFile,
            @RequestParam(value = "language", defaultValue = "en-IN") String language,
            @RequestParam(value = "hintText", required = false) String hintText,
            @RequestParam(value = "autoIntercept", defaultValue = "false") boolean autoIntercept,
            @RequestParam(value = "sleepHours", required = false) Double sleepHours,
            @RequestParam(value = "hrvStressScore", required = false) Integer hrvStressScore,
            @RequestParam(value = "stepsToday", required = false) Integer stepsToday,
            @RequestParam(value = "persona", defaultValue = "didi") String persona,
            @RequestParam(value = "languageCode", defaultValue = "hi-IN") String languageCode,
            HttpServletRequest servletRequest
    ) throws IOException {
        if (screenshotFile == null || screenshotFile.isEmpty()) {
            throw new IllegalArgumentException("Screenshot file must not be empty");
        }
        String clientIp = CourtController.extractClientIp(servletRequest);
        VisionParseOptions options = new VisionParseOptions(
                language,
                hintText,
                autoIntercept,
                sleepHours,
                hrvStressScore,
                stepsToday,
                persona,
                languageCode
        );
        return sarvamVisionService.parseCartScreenshot(
                screenshotFile.getBytes(),
                screenshotFile.getOriginalFilename(),
                options,
                clientIp
        );
    }
}
