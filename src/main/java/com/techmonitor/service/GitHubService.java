package com.techmonitor.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.techmonitor.config.AppProperties;
import com.techmonitor.domain.MonitoredProject;
import com.techmonitor.dto.Api.Snippet;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.*;
import org.springframework.web.server.ResponseStatusException;
import static java.nio.charset.StandardCharsets.UTF_8;

@Service
@RequiredArgsConstructor
public class GitHubService {
    private static final Set<String> MANIFESTS = Set.of("pom.xml", "package.json", "package-lock.json", "Dockerfile");
    private static final int MAX_BYTES = 4_000_000;
    private final RestClient github;
    private final AppProperties config;

    public record Snapshot(String commit, Map<String, String> files) {}

    private JsonNode get(String path, Object... parameters) {
        for (int attempt = 1; ; attempt++) {
            try {
                var response = github.get().uri(path, parameters).retrieve().toEntity(JsonNode.class);
                if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) throw unavailable();
                return response.getBody();
            } catch (RestClientResponseException ex) {
                if (ex.getStatusCode().value() != 429 && !ex.getStatusCode().is5xxServerError()) throw unavailable();
            } catch (ResourceAccessException ex) {
                // Only retry transport failures and transient HTTP responses.
            } catch (RestClientException ex) {
                throw unavailable();
            }
            if (attempt >= config.attempts()) throw unavailable();
            try {
                Thread.sleep(300L << (attempt - 1));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw unavailable();
            }
        }
    }

    private ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub read failed or snapshot incomplete");
    }

    private String root(MonitoredProject p) {
        return "/repos/" + p.getGithubOwner() + "/" + p.getGithubRepo();
    }

    public Snapshot manifests(MonitoredProject p) {
        String root = root(p);
        var head = get(root + "/commits/{ref}", p.getDefaultBranch());
        String commit = head.path("sha").asText();
        String tree = head.at("/commit/tree/sha").asText();
        if (commit.isBlank() || tree.isBlank()) throw unavailable();
        var response = get(root + "/git/trees/{tree}?recursive=1", tree);
        if (response.path("truncated").asBoolean() || !response.path("tree").isArray()) throw unavailable();
        Map<String, String> files = new LinkedHashMap<>();
        for (var entry : response.path("tree")) {
            String path = entry.path("path").asText();
            if (!entry.path("type").asText().equals("blob") || entry.path("mode").asText().equals("120000")
                    || !MANIFESTS.contains(path.substring(path.lastIndexOf('/') + 1))
                    || ("/" + path).matches(".*/(node_modules|vendor|target|\\.git)/.*")) continue;
            if (files.size() >= config.maxManifests() || path.length() > 1024 ||
                    entry.path("size").asLong() > MAX_BYTES) throw unavailable();
            files.put(path, content(root, path, commit));
        }
        return new Snapshot(commit, files);
    }

    private String content(String root, String path, String commit) {
        var file = get(root + "/contents/{path}?ref={ref}", path, commit);
        if (!"file".equals(file.path("type").asText()) || file.path("size").asLong() > MAX_BYTES)
            throw unavailable();
        if ("none".equals(file.path("encoding").asText())) {
            file = get(root + "/git/blobs/{sha}", file.path("sha").asText());
        }
        if (!"base64".equals(file.path("encoding").asText()) || !file.hasNonNull("content")) throw unavailable();
        try {
            byte[] bytes = Base64.getDecoder().decode(file.get("content").asText().replace("\n", "").replace("\r", ""));
            if (bytes.length > MAX_BYTES) throw unavailable();
            return new String(bytes, UTF_8);
        } catch (IllegalArgumentException ex) {
            throw unavailable();
        }
    }

    // Search is only a hint. Verify the actual line at the same commit as the manifest.
    public List<Snippet> search(MonitoredProject p, String commit, String term) {
        if (term == null) return List.of();
        List<Snippet> found = new ArrayList<>();
        try {
            String q = "\"" + term + "\" repo:" + p.getGithubOwner() + "/" + p.getGithubRepo() + " in:file";
            var items = get("/search/code?q={q}&per_page=5", q).path("items");
            for (var item : items) {
                String path = item.path("path").asText();
                if (!path.matches(".+\\.(java|kt|js|ts|jsx|tsx)") || path.contains("..")) continue;
                var lines = content(root(p), path, commit).lines().toList();
                for (int i = 0; i < lines.size(); i++) {
                    String line = lines.get(i);
                    if (line.contains(term) && line.stripLeading().startsWith("import ") && line.length() <= 240
                            && !line.contains("//") && !line.contains("/*")) {
                        found.add(new Snippet(path, "L" + (i + 1), line));
                        break;
                    }
                }
                if (found.size() >= 2) break;
            }
        } catch (ResponseStatusException ignored) {
            // Code search may be unavailable for a read-only token. Manifest evidence remains sufficient.
        }
        return found;
    }
}
