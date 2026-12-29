package com.impulsecourt.sarvam;

public class SarvamUpstreamException extends RuntimeException {

    public SarvamUpstreamException(String message) {
        super(message);
    }

    public SarvamUpstreamException(String message, Throwable cause) {
        super(message, cause);
    }
}
