package com.impulsecourt.sarvam;

import com.impulsecourt.config.SarvamProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sliding-window per-IP rate limiter acting as a Credit Shield for live Sarvam API calls.
 */
@Component
public class IpRateLimiter {

    private static final Duration WINDOW = Duration.ofMinutes(1);

    private final int maxRequestsPerMinute;
    private final ConcurrentHashMap<String, Deque<Instant>> requestTimestampsByIp = new ConcurrentHashMap<>();

    @Autowired
    public IpRateLimiter(SarvamProperties properties) {
        this(properties.creditShield() != null ? properties.creditShield().rateLimitPerMinute() : 30);
    }

    public IpRateLimiter(int maxRequestsPerMinute) {
        this.maxRequestsPerMinute = Math.max(1, maxRequestsPerMinute);
    }

    public void checkAndConsume(String rawClientIp) {
        String ip = (rawClientIp == null || rawClientIp.isBlank()) ? "127.0.0.1" : rawClientIp.trim();
        Instant now = Instant.now();
        Instant cutoff = now.minus(WINDOW);

        Deque<Instant> timestamps = requestTimestampsByIp.computeIfAbsent(ip, k -> new ArrayDeque<>());
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && timestamps.peekFirst().isBefore(cutoff)) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= maxRequestsPerMinute) {
                throw new RateLimitExceededException(ip, maxRequestsPerMinute);
            }
            timestamps.addLast(now);
        }
    }

    public int getMaxRequestsPerMinute() {
        return maxRequestsPerMinute;
    }

    public int getRemainingQuota(String rawClientIp) {
        String ip = (rawClientIp == null || rawClientIp.isBlank()) ? "127.0.0.1" : rawClientIp.trim();
        Deque<Instant> timestamps = requestTimestampsByIp.get(ip);
        if (timestamps == null) {
            return maxRequestsPerMinute;
        }
        Instant cutoff = Instant.now().minus(WINDOW);
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && timestamps.peekFirst().isBefore(cutoff)) {
                timestamps.pollFirst();
            }
            return Math.max(0, maxRequestsPerMinute - timestamps.size());
        }
    }

    public void reset() {
        requestTimestampsByIp.clear();
    }
}
