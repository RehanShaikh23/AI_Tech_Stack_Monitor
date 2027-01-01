package com.techmonitor.service;

import com.techmonitor.dto.Api.*;
import com.techmonitor.repository.RecommendationRepository;
import java.math.BigInteger;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import static com.techmonitor.service.DependencyParserService.canonical;

@Service
@RequiredArgsConstructor
public class ContextPreparationService {
    private final ProjectService projects;
    private final GitHubService github;
    private final DependencyParserService parser;
    private final GeminiPromptService prompts;
    private final RecommendationRepository recommendations;

    public List<Map<String, Object>> inventory(long id) {
        var snapshot = github.manifests(projects.get(id));
        return snapshot.files().entrySet().stream()
                .flatMap(e -> parser.parse(e.getKey(), e.getValue(), "").stream())
                .filter(d -> !d.ecosystem().equals("Docker"))
                .map(d -> Map.<String, Object>of("package", Map.of("ecosystem", d.ecosystem(),
                        "name", d.packageName()), "version", d.currentVersion()))
                .distinct().toList();
    }

    public Context prepare(long id, Update update) {
        var project = projects.get(id);
        var snapshot = github.manifests(project);
        String tech = canonical(update.technology());
        String version = update.releaseVersion().trim().replaceFirst("^[vV]", "");
        var known = recommendations.reviewedPaths(id, UpdateFilterService.hash(update));
        var matches = new LinkedHashMap<String, Dependency>();
        for (var file : snapshot.files().entrySet()) {
            if (known.contains(file.getKey())) continue;
            for (var d : parser.parse(file.getKey(), file.getValue(), version)) {
                if (!canonical(d.technology()).equals(tech) && !d.packageName().equalsIgnoreCase(tech)) continue;
                if (update.affectedVersion() != null && !update.affectedVersion().equals(d.currentVersion())) continue;
                if (newer(version, d.currentVersion())) matches.putIfAbsent(d.filePath(), d);
            }
        }
        projects.checked(id, update);
        if (matches.isEmpty()) return Context.skip("No new impact with a verified older version in supported manifests");
        var sources = github.search(project, snapshot.commit(), switch (tech) {
            case "spring boot" -> "org.springframework.boot";
            case "spring security" -> "org.springframework.security";
            case "spring ai" -> "org.springframework.ai";
            case "hibernate" -> "org.hibernate";
            case "aws sdk java v2" -> "software.amazon.awssdk";
            case "react" -> "react";
            default -> null;
        });
        var files = matches.values().stream()
                .map(d -> prompts.prepare(new Evidence(id, snapshot.commit(), update, d), sources)).toList();
        return new Context(true, null, update.technology().trim(), files.getFirst().currentVersion(),
                update.releaseVersion().trim(), files, sources);
    }

    // Only order stable numeric releases. A range, mutable tag or pre-release is not proof of an upgrade.
    static boolean newer(String target, String installed) {
        String current = installed.replaceFirst("^[vV]", "").replaceFirst("(?i)\\.(Final|RELEASE)$", "")
                .replaceFirst("-(?:jre|jdk|alpine|slim|bookworm|jammy|noble)(?:-.*)?$", "");
        target = target.replaceFirst("(?i)\\.(Final|RELEASE)$", "");
        if (!current.matches("\\d+(\\.\\d+)*") || !target.matches("\\d+(\\.\\d+)*")) return false;
        var left = current.split("\\.");
        var right = target.split("\\.");
        for (int i = 0; i < Math.max(left.length, right.length); i++) {
            var a = i < left.length ? new BigInteger(left[i]) : BigInteger.ZERO;
            var b = i < right.length ? new BigInteger(right[i]) : BigInteger.ZERO;
            if (!a.equals(b)) return b.compareTo(a) > 0;
        }
        return false;
    }
}
