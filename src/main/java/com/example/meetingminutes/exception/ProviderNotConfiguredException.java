package com.example.meetingminutes.exception;

import org.springframework.http.HttpStatus;

public class ProviderNotConfiguredException extends ApiException {

    public ProviderNotConfiguredException(String message) {
        super(HttpStatus.SERVICE_UNAVAILABLE, "AI_PROVIDER_NOT_CONFIGURED", message);
    }
}
