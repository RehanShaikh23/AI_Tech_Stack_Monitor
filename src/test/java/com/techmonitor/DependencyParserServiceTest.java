package com.techmonitor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.techmonitor.service.DependencyParserService;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;

class DependencyParserServiceTest {
    private final DependencyParserService parser = new DependencyParserService(new ObjectMapper());

    @Test void readsParentAndResolvesPropertiesAtTheirActualLocation() {
        String xml = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <parent><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-parent</artifactId><version>3.4.1</version></parent>
                  <!-- <security.version>6.2.2</security.version> -->
                  <properties><security.version>6.2.2</security.version></properties>
                  <dependencies><dependency><groupId>org.springframework.security</groupId><artifactId>spring-security-core</artifactId>
                  <version>${security.version}</version></dependency></dependencies>
                </project>""";
        var found = parser.parse("api/pom.xml", xml, "6.2.3");
        assertThat(found).hasSize(2);
        assertThat(found.getFirst().technology()).isEqualTo("spring boot");
        assertThat(found.getLast().snippet()).isEqualTo("<security.version>6.2.2</security.version>");
        assertThat(found.getLast().suggestedSnippet()).isEqualTo("<security.version>6.2.3</security.version>");
        assertThat(found.getLast().codeLocation()).isEqualTo("L4");
    }

    @Test void blocksDoctype() {
        assertThatThrownBy(() -> parser.parse("pom.xml", "<!DOCTYPE project><project/>", "1"))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test void ignoresRangesAndPreservesJsonSpelling() {
        var found = parser.parse("package.json", """
                {"dependencies": {"react":"^18.0.0"},
                 "devDependencies": {"@scope/example" : "1.0.0"}}""", "1.1.0");
        assertThat(found).hasSize(1);
        assertThat(found.getFirst().codeLocation()).isEqualTo("L2");
        assertThat(found.getFirst().snippet()).isEqualTo("\"@scope/example\" : \"1.0.0\"");
        assertThat(found.getFirst().suggestedSnippet()).isEqualTo("\"@scope/example\" : \"1.1.0\"");
    }

    @Test void readsModernAndLegacyLocks() {
        var modern = parser.parse("ui/package-lock.json", """
                {"packages":{"":{"version":"1"},"node_modules/react":{"version":"18.3.1"},
                "node_modules/x/node_modules/@a/b":{"version":"2.3.4"}}}""", "19");
        assertThat(modern).extracting("packageName").containsExactly("react", "@a/b");
        var legacy = parser.parse("package-lock.json", """
                {"dependencies":{"react":{"version":"17.0.2"}}}""", "19");
        assertThat(legacy.getFirst().currentVersion()).isEqualTo("17.0.2");
    }

    @Test void handlesStagesRegistryPortsAndFloatingTags() {
        var result = parser.parse("Dockerfile", """
                FROM --platform=linux/amd64 registry.local:5000/mysql:8.4.1 AS build
                FROM eclipse-temurin:21-jre
                FROM node:latest
                FROM mysql:8.0@sha256:abcdef
                """, "8.4.2");
        assertThat(result).extracting("technology").containsExactly("mysql", "openjdk");
        assertThat(result.getFirst().suggestedSnippet()).isEqualTo("registry.local:5000/mysql:8.4.2");
        assertThat(result.getLast().codeLocation()).isEqualTo("L2");
    }
}
