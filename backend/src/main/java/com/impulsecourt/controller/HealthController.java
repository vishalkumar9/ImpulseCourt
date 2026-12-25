package com.impulsecourt.controller;

import com.impulsecourt.sarvam.SarvamAiClient;
import com.impulsecourt.sarvam.SarvamModels.CacheStats;
import com.impulsecourt.sarvam.SarvamModels.ProductSpec;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/api")
public class HealthController {

    private final SarvamAiClient sarvamAiClient;

    public HealthController(SarvamAiClient sarvamAiClient) {
        this.sarvamAiClient = sarvamAiClient;
    }

    public record HealthResponse(
            String status,
            String service,
            String javaVersion,
            boolean virtualThreadsActive,
            String sarvamMode,
            int sarvamProductsCount,
            List<ProductSpec> sarvamProducts,
            CacheStats creditShield,
            Instant timestamp
    ) {}

    @GetMapping("/health")
    public HealthResponse health() {
        List<ProductSpec> products = sarvamAiClient.getIntegratedProducts();
        return new HealthResponse(
                "UP",
                "impulsecourt-backend",
                System.getProperty("java.version"),
                Thread.currentThread().isVirtual(),
                sarvamAiClient.isLiveEnabled() ? "LIVE" : "OFFLINE_FALLBACK",
                products.size(),
                products,
                sarvamAiClient.getCreditShieldStats(),
                Instant.now()
        );
    }
}
