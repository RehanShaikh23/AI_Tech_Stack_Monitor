package com.techmonitor.dto;

import com.fasterxml.jackson.annotation.*;
import com.techmonitor.domain.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.net.URI;
import java.time.Instant;
import java.util.*;

public final class Api {
    private Api() {}

    public record ProjectInput(
            @NotBlank @Size(max = 120) @Pattern(regexp = "[^\\p{Cntrl}]+") String name,
            @NotBlank @Pattern(regexp = "[a-zA-Z0-9][a-zA-Z0-9-]{0,38}") String githubOwner,
            @NotBlank @Pattern(regexp = "(?!\\.{1,2}$)[a-zA-Z0-9._-]{1,100}") String githubRepo,
            @NotBlank @Pattern(regexp = "(?!.*\\.\\.)[a-zA-Z0-9_][a-zA-Z0-9._/-]{0,199}") String defaultBranch) {}

    public record Project(long id, String name, String githubOwner, String githubRepo, String defaultBranch,
                          boolean active, Instant lastScannedAt) {
        public static Project of(MonitoredProject p) {
            return new Project(p.getId(), p.getName(), p.getGithubOwner(), p.getGithubRepo(),
                    p.getDefaultBranch(), p.isActive(), p.getLastScannedAt());
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Update(
            @NotBlank @Size(max = 180) @Pattern(regexp = "[a-zA-Z0-9 @._:/+-]+") String technology,
            @NotBlank @Size(max = 100) @Pattern(regexp = " *[vV]?[0-9][a-zA-Z0-9._+-]* *") String releaseVersion,
            @NotBlank @Size(max = 2048) String sourceUrl,
            @NotNull @Size(max = 32000) String releaseNotes,
            @NotNull Instant publishedAt,
            @Size(max = 100) String affectedVersion) {
        @AssertTrue @JsonIgnore
        public boolean isSafeSource() {
            try {
                URI uri = URI.create(sourceUrl);
                return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                        && uri.getUserInfo() == null && (affectedVersion == null ||
                        (!affectedVersion.isBlank() && "osv.dev".equalsIgnoreCase(uri.getHost())
                                && uri.getPath().startsWith("/vulnerability/")));
            } catch (RuntimeException ex) {
                return false;
            }
        }

        public UpdateType type() {
            return affectedVersion == null ? UpdateType.RELEASE : UpdateType.SECURITY;
        }
    }

    public record Dependency(String technology, String ecosystem, String packageName, String currentVersion,
                             String filePath, String codeLocation, String snippet, String suggestedSnippet) {}
    public record Snippet(String filePath, String codeLocation, String snippet) {}
    public record Evidence(long projectId, String commit, Update update, Dependency dependency) {}
    public record Match(String filePath, String codeLocation, String snippet, String currentVersion,
                        String contextToken, Map<String, Object> geminiRequest) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Context(boolean relevant, String reason, String technology, String currentVersion,
                          String releaseVersion, List<Match> matchedFiles, List<Snippet> sourceSnippets) {
        public static Context skip(String reason) {
            return new Context(false, reason, null, null, null, null, null);
        }
    }

    public enum Focus { SECURITY, MIGRATION, FIX, MAINTENANCE }
    public record Analysis(@NotNull Focus focus, @NotNull @Size(max = 350) String evidenceQuote,
                           @NotBlank @Size(max = 250) String reasonSummary,
                           @Size(min = 20, max = 220) String reviewAction) {}
    public record Submission(@NotBlank @Size(max = 350000) String contextToken,
                             @NotNull @Valid Analysis analysis) {}
    public record Result(long id, RecommendationStatus status, boolean created) {}
    public record StatusChange(@NotNull RecommendationStatus status) {}
    public record Report(boolean shouldSendEmail, String subject, String htmlBody, int relevantCount) {}
    public record ReportBatch(long id, Report report) {}
}
