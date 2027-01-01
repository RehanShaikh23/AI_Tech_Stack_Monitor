package com.techmonitor.config;

import java.net.http.HttpClient;
import java.time.*;
import org.springframework.context.annotation.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class RestClientConfig {
    @Bean
    Clock clock() {
        return Clock.system(ZoneId.of("Asia/Kolkata"));
    }

    @Bean
    RestClient github(RestClient.Builder builder, AppProperties p) {
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(p.connectSeconds()))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(p.readSeconds()));
        return builder.baseUrl("https://api.github.com")
                .requestFactory(factory)
                .defaultHeader("Authorization", "Bearer " + p.githubToken())
                .defaultHeader("User-Agent", "tech-monitor")
                .defaultHeader("Accept", "application/vnd.github+json")
                .build();
    }
}
