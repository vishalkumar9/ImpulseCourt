package com.impulsecourt.sarvam;

public class RateLimitExceededException extends RuntimeException {

    private final String clientIp;
    private final int limitPerMinute;

    public RateLimitExceededException(String clientIp, int limitPerMinute) {
        super("Credit Shield rate limit exceeded for IP " + clientIp + " (" + limitPerMinute + " Sarvam calls/min)");
        this.clientIp = clientIp;
        this.limitPerMinute = limitPerMinute;
    }

    public String getClientIp() {
        return clientIp;
    }

    public int getLimitPerMinute() {
        return limitPerMinute;
    }
}
