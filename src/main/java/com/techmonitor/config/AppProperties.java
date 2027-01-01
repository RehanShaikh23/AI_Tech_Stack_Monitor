package com.techmonitor.config;

import jakarta.validation.constraints.*;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@ConfigurationProperties("monitor")
@Validated
public record AppProperties(
        @NotBlank @Size(min = 32, max = 256) String apiKey,
        @NotBlank String githubToken,
        @NotBlank @Size(min = 32) String signingKey,
        @Min(1) @Max(30) int connectSeconds,
        @Min(1) @Max(60) int readSeconds,
        @Min(1) @Max(4) int attempts,
        @Min(1) @Max(200) int maxManifests) {

    @Override public String toString() {
        return "AppProperties[credentials redacted]";
    }
}
