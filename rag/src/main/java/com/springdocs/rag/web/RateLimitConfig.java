package com.springdocs.rag.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.io.IOException;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

/**
 * Protects the Cohere trial quota: a per-client limit per minute and a total limit per day.
 * Counters live in memory, so they reset on restart (fine for a single on-demand instance).
 */
@Configuration
public class RateLimitConfig implements WebMvcConfigurer, HandlerInterceptor {

    private final int perMinute;
    private final int perDay;

    private final Map<String, Integer> minuteCounts = new HashMap<>();
    private long currentMinute;
    private LocalDate currentDay;
    private int dayCount;

    public RateLimitConfig(@Value("${rag.rate-limit.per-minute:5}") int perMinute,
                           @Value("${rag.rate-limit.per-day:10}") int perDay) {
        this.perMinute = perMinute;
        this.perDay = perDay;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/ask", "/api/search");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        // Cloudflare sends the visitor's IP in this header; without it, use the socket address.
        String client = request.getHeader("CF-Connecting-IP");
        if (client == null) client = request.getRemoteAddr();

        String problem = tryAcquire(client);
        if (problem == null) return true;

        response.setStatus(429); // Too Many Requests
        response.setContentType("application/json");
        response.getWriter().write("{\"error\":\"" + problem + "\"}");
        return false; // the controller is never called, so no Cohere call is made
    }

    /** Returns null if allowed, otherwise the reason. synchronized: many request threads share this. */
    private synchronized String tryAcquire(String client) {
        LocalDate today = LocalDate.now();
        if (!today.equals(currentDay)) {
            currentDay = today;
            dayCount = 0;
        }
        long minute = System.currentTimeMillis() / 60_000;
        if (minute != currentMinute) {
            currentMinute = minute;
            minuteCounts.clear();
        }
        if (dayCount >= perDay) return "Daily demo limit reached. Try again tomorrow.";
        if (minuteCounts.getOrDefault(client, 0) >= perMinute) return "Too many requests. Wait a minute.";
        minuteCounts.merge(client, 1, Integer::sum);
        dayCount++;
        return null;
    }
}
