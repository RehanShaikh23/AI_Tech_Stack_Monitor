package com.techmonitor.config;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import static java.nio.charset.StandardCharsets.UTF_8;

public final class ApiKeyAuthFilter extends OncePerRequestFilter {
    private final byte[] key;

    public ApiKeyAuthFilter(AppProperties properties) {
        key = properties.apiKey().getBytes(UTF_8);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        var values = Collections.list(request.getHeaders("X-Agent-Api-Key"));
        if (values.size() == 1 && MessageDigest.isEqual(key, values.getFirst().getBytes(UTF_8))) {
            var auth = UsernamePasswordAuthenticationToken.authenticated(
                    "agent", null, List.of(new SimpleGrantedAuthority("ROLE_AGENT")));
            SecurityContextHolder.getContext().setAuthentication(auth);
        }
        chain.doFilter(request, response);
    }
}
