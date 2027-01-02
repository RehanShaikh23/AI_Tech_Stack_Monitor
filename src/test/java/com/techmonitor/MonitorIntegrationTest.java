package com.techmonitor;

import com.fasterxml.jackson.databind.*;
import com.techmonitor.domain.MonitoredProject;
import com.techmonitor.repository.ReportLogRepository;
import com.techmonitor.service.GitHubService;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.*;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"monitor.api-key=" + MonitorIntegrationTest.KEY, "monitor.github-token=test",
        "monitor.signing-key=unit-test-only-evidence-key-long-enough"})
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class MonitorIntegrationTest {
    static final String KEY = "test-only-12345678901234567890123456789";
    private static final String HEADER = "X-Agent-Api-Key";
    private static final String PROJECTS = "/api/v1/projects";
    private static final String FILTER = "/api/v1/updates/filter-new";
    private static final String UPDATE = """
            {"technology":"react","releaseVersion":"19.0.0","releaseNotes":"Fix a bug in rendering.",
             "sourceUrl":"https://github.com/facebook/react/releases/tag/v19.0.0","publishedAt":"2024-12-05T00:00:00Z"}""";
    @Container static final MySQLContainer<?> DB = new MySQLContainer<>("mysql:8.4")
            .withEnv("MYSQL_INITDB_SKIP_TZINFO", "1")
            .withTmpFs(Map.of("/var/lib/mysql", "rw"))
            .withStartupTimeoutSeconds(360)
            .withConnectTimeoutSeconds(30);

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DB::getJdbcUrl);
        registry.add("spring.datasource.username", DB::getUsername);
        registry.add("spring.datasource.password", DB::getPassword);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired ReportLogRepository logs;
    @MockitoBean GitHubService github;

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsByteArray());
    }

    private ResultActions send(String path, String data) throws Exception {
        return mvc.perform(post(path).header(HEADER, KEY).contentType(MediaType.APPLICATION_JSON).content(data));
    }

    @Test void securityAndValidation() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get(PROJECTS)).andExpect(status().isUnauthorized());
        mvc.perform(get(PROJECTS).header(HEADER, "wrong")).andExpect(status().isUnauthorized());
        send(FILTER, "[" + UPDATE.replace("https://", "javascript:") + "]").andExpect(status().isBadRequest());
        send(FILTER, "[{}]").andExpect(status().isBadRequest());
        send(PROJECTS, "{}").andExpect(status().isBadRequest());
    }

    @Test void realSchemaSignedEvidenceReplayAndConcurrentDailyRuns() throws Exception {
        String project = """
                {"name":"Demo","githubOwner":"org","githubRepo":"ui","defaultBranch":"main"}""";
        var saved = body(send(PROJECTS, project).andExpect(status().isCreated()));
        String base = PROJECTS + "/" + saved.get("id").asLong();
        send(PROJECTS, project).andExpect(status().isConflict());
        mvc.perform(get(PROJECTS).header(HEADER, KEY)).andExpect(jsonPath("$[0].name").value("Demo"));
        var snapshot = new GitHubService.Snapshot("abc", Map.of("package.json", """
                {"dependencies":{"react":"18.3.1"}}"""));
        when(github.manifests(any(MonitoredProject.class))).thenReturn(snapshot);
        mvc.perform(get(base + "/inventory").header(HEADER, KEY)).andExpect(jsonPath("$[0].version").value("18.3.1"));
        send(FILTER, "[" + UPDATE + "," + UPDATE + "]").andExpect(jsonPath("$.length()").value(1));
        send(base + "/prepare-context", UPDATE.replace("19.0.0", "17.0.0")).andExpect(jsonPath("$.relevant").value(false));
        JsonNode match = body(send(base + "/prepare-context", UPDATE).andExpect(status().isOk()))
                .at("/matchedFiles/0");
        assertThat(match.at("/geminiRequest/generationConfig/responseMimeType").asText()).isEqualTo("application/json");
        String input = """
                {"contextToken":"%s","analysis":{"focus":"FIX","evidenceQuote":"Fix a bug",
                "reasonSummary":"Check whether the documented fix addresses behavior this project relies on.",
                "reviewAction":"Compare the resolved package versions before and after the update."}}"""
                .formatted(match.get("contextToken").asText());
        String path = base + "/recommendations";
        send(path, input.replace("Fix a bug", "Fake fix")).andExpect(status().isUnprocessableEntity());
        send(path, input.replace("the resolved package versions", "unknown/path.java")).andExpect(status().isUnprocessableEntity());
        send(path, input.replace("the resolved package versions", "invented identifiers")).andExpect(status().isUnprocessableEntity());
        send(path, input.replace("contextToken\":\"", "contextToken\":\"x")).andExpect(status().isUnprocessableEntity());
        send(path, input.replace("FIX\"", "FIX\",\"filePath\":\"invented\"")).andExpect(status().isBadRequest());
        var first = body(send(path, input).andExpect(status().isOk()).andExpect(jsonPath("$.created").value(true)));
        send(path, input).andExpect(jsonPath("$.created").value(false));
        send(FILTER, "[" + UPDATE + "]").andExpect(content().json("[]"));
        send(base + "/prepare-context", UPDATE).andExpect(jsonPath("$.relevant").value(false));
        mvc.perform(patch("/api/v1/recommendations/" + first.get("id") + "/status").header(HEADER, KEY)
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACKNOWLEDGED\"}"))
                .andExpect(jsonPath("$.status").value("ACKNOWLEDGED"));

        Callable<MvcResult> report = () -> mvc.perform(get(base + "/daily-report").header(HEADER, KEY))
                .andExpect(status().isOk()).andReturn();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var futures = pool.invokeAll(List.of(report, report));
            int sent = 0;
            for (var future : futures) {
                var response = future.get().getResponse();
                var digest = json.readTree(response.getContentAsByteArray());
                if (!digest.get("shouldSendEmail").asBoolean()) continue;
                sent++;
                assertThat(digest.get("htmlBody").asText()).contains("18.3.1", "19.0.0", "2 updates checked",
                        "AI recommendation", "Compare the resolved package versions before and after the update.");
                long logId = Long.parseLong(response.getHeader("X-Report-Id"));
                assertThat(logs.findById(logId).orElseThrow().isEmailSent()).isFalse();
                mvc.perform(post(base + "/reports/" + logId + "/delivered").header(HEADER, KEY))
                        .andExpect(status().isNoContent());
                assertThat(logs.findById(logId).orElseThrow().isEmailSent()).isTrue();
            }
            assertThat(sent).isOne();
        }
    }
}
