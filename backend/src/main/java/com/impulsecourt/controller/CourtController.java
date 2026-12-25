package com.impulsecourt.controller;

import com.impulsecourt.entity.CourtCase;
import com.impulsecourt.service.CourtService;
import com.impulsecourt.service.CourtService.InterceptRequest;
import com.impulsecourt.service.CourtService.InterceptResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/court")
public class CourtController {

    private final CourtService courtService;

    public CourtController(CourtService courtService) {
        this.courtService = courtService;
    }

    @PostMapping("/intercept")
    public InterceptResponse interceptCheckout(
            @RequestBody(required = false) InterceptRequest request,
            HttpServletRequest servletRequest
    ) {
        String clientIp = extractClientIp(servletRequest);
        return courtService.interceptCheckout(request, clientIp);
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
