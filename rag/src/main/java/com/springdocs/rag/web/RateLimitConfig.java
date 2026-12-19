package com.springdocs.rag.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.io.IOException;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Protects the Cohere trial quota: a per-client limit per minute and a total limit per day.
 * The minute counter lives in memory. The daily counter lives in PostgreSQL, so a restart does not reset it.
 */
@Configuration
public class RateLimitConfig implements WebMvcConfigurer, HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(RateLimitConfig.class);

    private final int perMinute;
    private final int perDay;

    private final Map<String, Integer> minuteCounts = new HashMap<>();
    private long currentMinute;
    private final JdbcClient jdbc;

    public RateLimitConfig(@Value("${rag.rate-limit.per-minute:5}") int perMinute,
                           @Value("${rag.rate-limit.per-day:10}") int perDay,
                           JdbcClient jdbc) {
        this.jdbc = jdbc;
        this.perMinute = perMinute;
        this.perDay = perDay;
        log.info("Rate limit: {}/min per client, {}/day total", perMinute, perDay);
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

        log.warn("Blocked {} from {}: {}", request.getRequestURI(), mask(client), problem);
        response.setStatus(429); // Too Many Requests
        response.setContentType("application/json");
        response.getWriter().write("{\"error\":\"" + problem + "\"}");
        return false; // the controller is never called, so no Cohere call is made
    }

    /** Returns null if allowed, otherwise the reason. */
    private String tryAcquire(String client) {
        if (!acquireMinute(client)) return "Too many requests. Wait a minute.";
        Optional<Integer> used = acquireDay();
        if (used.isEmpty()) return "Daily demo limit reached. Try again tomorrow.";
        log.info("Allowed {}: {}/{} used today", mask(client), used.get(), perDay);
        return null;
    }

    /** synchronized: many request threads share this map. */
    private synchronized boolean acquireMinute(String client) {
        long minute = System.currentTimeMillis() / 60_000;
        if (minute != currentMinute) {
            currentMinute = minute;
            minuteCounts.clear();
        }
        if (minuteCounts.getOrDefault(client, 0) >= perMinute) return false;
        minuteCounts.merge(client, 1, Integer::sum);
        return true;
    }

    /**
     * Check and increment in ONE statement (atomic), so two requests cannot both take the last slot.
     * At the limit, the WHERE blocks the update and no row comes back.
     */
    private Optional<Integer> acquireDay() {
        return jdbc.sql("""
                        INSERT INTO api_usage (usage_day, request_count) VALUES (:day, 1)
                        ON CONFLICT (usage_day) DO UPDATE
                            SET request_count = api_usage.request_count + 1
                            WHERE api_usage.request_count < :limit
                        RETURNING request_count
                        """)
                .param("day", LocalDate.now())
                .param("limit", perDay)
                .query(Integer.class)
                .optional();
    }

    /**
     * Hides the last part of the IP (privacy). Also removes unexpected characters,
     * because a header can be faked to write fake log lines.
     */
//    private static String mask(String ip) {
//        String safe = ip.replaceAll("[^0-9a-fA-F.:]", "");
//        int cut = Math.max(safe.lastIndexOf('.'), safe.lastIndexOf(':'));
//        return cut < 0 ? "unknown" : safe.substring(0, cut + 1) + "x";
//    }
    /**
     * enhanced mask method -
     * null now returns unknown instead of crashing.
     * A zone suffix like %en0 is dropped first.
     * Junk input never leaks through.*/
    private static String mask(String ip) {
        if (ip == null) {
            return "unknown";
        }
        String s = ip.trim();
        int zone = s.indexOf('%');            // drop IPv6 zone like %en0
        if (zone >= 0) {
            s = s.substring(0, zone);
        }
        s = s.replaceAll("[^0-9a-fA-F.:]", "");
        if (s.isEmpty()) {
            return "unknown";
        }
        if (s.contains(".")) {                 // IPv4, or IPv4-mapped IPv6 (::ffff:1.2.3.4)
            String v4 = s.substring(s.lastIndexOf(':') + 1);
            String[] p = v4.split("\\.");
            return p.length == 4 ? p[0] + "." + p[1] + ".x.x" : "unknown";
        }
        if (!s.contains(":")) {
            return "unknown";
        }
        int dbl = s.indexOf("::");             // IPv6: keep at most the first 3 groups
        String head = dbl >= 0 ? s.substring(0, dbl) : s;
        StringBuilder out = new StringBuilder();
        int kept = 0;
        for (String g : head.split(":")) {
            if (!g.isEmpty() && kept < 3) {
                out.append(g).append(':');
                kept++;
            }
        }
        return out + "x";
    }
}
