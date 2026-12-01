package com.tbdev.teaneckminyanim.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Makes a trailing slash irrelevant site-wide: {@code /foo/} is redirected to {@code /foo}, keeping the
 * query string. Spring MVC no longer matches trailing slashes by itself, so without this {@code /admin/x/}
 * is a 404.
 *
 * <p>This is a small filter rather than Spring's {@code UrlHandlerFilter}, because that filter drops the
 * query string when it redirects.
 *
 * <p>The redirect is 308 (permanent, and the method and body are preserved), so a form POST to a URL with a
 * trailing slash is replayed unchanged, CSRF token included. The filter runs before Spring Security, so the
 * redirect happens before any authentication or CSRF check. {@code /} itself is never touched.
 */
@Configuration
public class TrailingSlashConfig {

    static final class TrailingSlashRedirectFilter extends OncePerRequestFilter {
        @Override
        protected boolean shouldNotFilter(HttpServletRequest request) {
            String uri = request.getRequestURI();
            String contextPath = request.getContextPath();
            String path = uri.substring(contextPath.length());
            return path.length() <= 1 || !path.endsWith("/");
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            String uri = request.getRequestURI();
            int end = uri.length();
            String contextPath = request.getContextPath();
            while (end > contextPath.length() + 1 && uri.charAt(end - 1) == '/') {
                end--;
            }
            String location = uri.substring(0, end);
            // A request like //evil.example/ must not become a scheme-relative redirect to another host.
            while (location.startsWith("//")) {
                location = location.substring(1);
            }
            if (request.getQueryString() != null) {
                location += "?" + request.getQueryString();
            }
            response.setStatus(308);
            response.setHeader(HttpHeaders.LOCATION, location);
        }
    }

    @Bean
    public FilterRegistrationBean<TrailingSlashRedirectFilter> trailingSlashRedirectFilter() {
        FilterRegistrationBean<TrailingSlashRedirectFilter> registration =
                new FilterRegistrationBean<>(new TrailingSlashRedirectFilter());
        registration.setName("trailingSlashRedirectFilter");
        registration.addUrlPatterns("/*");
        // Ahead of Spring Security's filter chain (order -100), so no auth or CSRF check sees the slash URL.
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }
}
