package com.techmonitor;

import com.techmonitor.config.AppProperties;
import com.techmonitor.domain.MonitoredProject;
import com.techmonitor.service.GitHubService;
import org.junit.jupiter.api.Test;
import org.springframework.http.*;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class GitHubServiceTest {
    private final RestClient.Builder builder = RestClient.builder().baseUrl("https://api.github.com");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final GitHubService github = new GitHubService(builder.build(),
            new AppProperties("a".repeat(32), "test", "b".repeat(32), 3, 3, 2, 10));
    private final MonitoredProject project = MonitoredProject.builder().githubOwner("org")
            .githubRepo("repo").defaultBranch("main").build();

    @Test void retriesTransientErrorsAndReadsPinnedContents() {
        String base = "https://api.github.com/repos/org/repo/";
        server.expect(requestTo(base + "commits/main")).andExpect(method(HttpMethod.GET)).andRespond(withServerError());
        server.expect(requestTo(base + "commits/main")).andRespond(withSuccess("""
                {"sha":"abc","commit":{"tree":{"sha":"def"}}}""", MediaType.APPLICATION_JSON));
        server.expect(requestTo(base + "git/trees/def?recursive=1")).andRespond(withSuccess("""
                {"tree":[{"path":"app/pom.xml","type":"blob"},{"path":"x.java","type":"blob"}]}""", MediaType.APPLICATION_JSON));
        server.expect(request -> assertThat(request.getURI().getPath()).endsWith("/contents/app/pom.xml"))
                .andExpect(queryParam("ref", "abc")).andExpect(method(HttpMethod.GET)).andRespond(withSuccess("""
                {"type":"file","encoding":"base64","content":"PHByb2plY3QvPg=="}""", MediaType.APPLICATION_JSON));
        assertThat(github.manifests(project).files()).containsEntry("app/pom.xml", "<project/>");
        server.verify();
    }

    @Test void refusesToTreatDeniedAccessAsNoDependencies() {
        server.expect(anything()).andRespond(withStatus(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> github.manifests(project)).isInstanceOf(ResponseStatusException.class);
        server.verify();
    }
}
