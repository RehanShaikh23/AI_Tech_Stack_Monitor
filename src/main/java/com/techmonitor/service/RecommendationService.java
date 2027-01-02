package com.techmonitor.service;

import com.techmonitor.domain.*;
import com.techmonitor.dto.Api.*;
import com.techmonitor.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class RecommendationService {
    private final ProjectService projects;
    private final UpdateRepository updates;
    private final RecommendationRepository recommendations;
    private final GeminiPromptService prompts;

    @Transactional
    public Result save(long id, Submission input) {
        var evidence = prompts.verify(id, input);
        var project = projects.lock(id);
        var update = evidence.update();
        var d = evidence.dependency();
        var answer = input.analysis();
        String hash = UpdateFilterService.hash(update);
        updates.ensureRelease(update.technology().trim(), update.releaseVersion().trim(), update.type().name(),
                update.sourceUrl(), update.releaseNotes(), hash, update.publishedAt());
        var release = updates.findByDedupHash(hash).orElseThrow();
        var existing = recommendations.findByProjectIdAndReleaseIdAndFilePath(id, release.getId(), d.filePath());
        if (existing.isPresent()) return new Result(existing.get().getId(), existing.get().getStatus(), false);
        if (!release.getSourceUrl().equals(update.sourceUrl()) || !release.getReleaseNotes().equals(update.releaseNotes()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Release evidence differs from recorded source");

        Priority priority = update.type() == UpdateType.SECURITY ? Priority.CRITICAL : switch (answer.focus()) {
            case SECURITY, MIGRATION -> Priority.HIGH;
            case FIX -> Priority.MEDIUM;
            case MAINTENANCE -> Priority.LOW;
        };
        String benefit = switch (answer.focus()) {
            case SECURITY -> "Reviewing exposure can help prevent a known issue from reaching production.";
            case MIGRATION -> "Testing the change early can reveal integration work before rollout.";
            case FIX -> "A regression test can confirm whether this fix helps the project.";
            case MAINTENANCE -> "Keeping the version current can reduce the size of later upgrades.";
        };
        String step = switch (d.ecosystem()) {
            case "npm" -> "Update the owning package constraint and regenerate the lockfile with npm. Review the resolved diff.";
            case "Docker" -> "Verify that the proposed tag exists and preserves the required image variant. Rebuild the image.";
            default -> "Review shared Maven properties and parent overrides. Test the proposed edit and inspect the dependency tree.";
        };
        String reason = (answer.reviewAction() == null ? answer.reasonSummary() : "AI recommendation — " + answer.reviewAction())
                + (answer.evidenceQuote().isBlank() ? ""
                : "\nRelease note excerpt — “" + answer.evidenceQuote() + "”");
        var row = Recommendation.builder().project(project).release(release).priority(priority)
                .status(RecommendationStatus.NEW).currentVersion(d.currentVersion())
                .recommendedVersion(update.releaseVersion().trim()).filePath(d.filePath())
                .codeLocation(d.codeLocation() + " @ " + evidence.commit()).existingSnippet(d.snippet())
                .suggestedSnippet(d.suggestedSnippet()).reasonSummary(reason).expectedBenefits(benefit)
                .risksAndBreakingChanges("Compatibility is unverified. Check the official notes for changes to defaults, APIs and runtime requirements.")
                .migrationSteps("Review " + d.packageName() + " at the cited commit and read the source notes.\n"
                        + step + "\nRun unit and integration tests in isolation. Stage the rollout with a rollback plan.")
                .build();
        recommendations.save(row);
        return new Result(row.getId(), row.getStatus(), true);
    }

    @Transactional
    public Result change(long id, StatusChange input) {
        if (input.status() == RecommendationStatus.NEW)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "NEW is reserved for creation");
        var row = recommendations.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Recommendation not found"));
        row.changeStatus(input.status());
        return new Result(id, row.getStatus(), false);
    }
}
