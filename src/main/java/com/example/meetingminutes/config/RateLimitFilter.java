package com.example.meetingminutes.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Lightweight in-memory sliding-window rate limiter per client IP and endpoint bucket.
 */
public class RateLimitFilter extends OncePerRequestFilter {

    private final AppProperties.RateLimit limits;
    private final Map<String, Deque<Long>> buckets = new ConcurrentHashMap<>();
    private volatile long lastCleanup = System.currentTimeMillis();

    public RateLimitFilter(AppProperties.RateLimit limits) {
        this.limits = limits;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String uri = req.getRequestURI();
        if (!uri.startsWith("/api/") || uri.equals("/api/health")) {
            chain.doFilter(req, res);
            return;
        }

        String method = req.getMethod();
        String bucketName;
        int maxRequests;
        long windowMs;

        if (uri.startsWith("/api/auth/") && !"GET".equals(method)) {
            bucketName = "auth";
            maxRequests = limits.getAuthPer15Min();
            windowMs = 15 * 60_000L;
        } else if (uri.endsWith("/audio") && "POST".equals(method)) {
            bucketName = "upload";
            maxRequests = limits.getUploadPer15Min();
            windowMs = 15 * 60_000L;
        } else if ("POST".equals(method) && (uri.endsWith("/generate") || uri.endsWith("/pipeline/run"))) {
            bucketName = "ai";
            maxRequests = limits.getAiPer15Min();
            windowMs = 15 * 60_000L;
        } else if (uri.contains("/export/")) {
            bucketName = "export";
            maxRequests = limits.getExportPer15Min();
            windowMs = 15 * 60_000L;
        } else {
            bucketName = "api";
            maxRequests = limits.getApiPerMin();
            windowMs = 60_000L;
        }

        String clientIp = req.getRemoteAddr() != null ? req.getRemoteAddr() : "unknown";
        String key = bucketName + ":" + clientIp;
        long now = System.currentTimeMillis();

        Deque<Long> hits = buckets.computeIfAbsent(key, k -> new ConcurrentLinkedDeque<>());
        synchronized (hits) {
            while (!hits.isEmpty() && now - hits.peekFirst() > windowMs) {
                hits.pollFirst();
            }
            if (hits.size() >= maxRequests) {
                res.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
                res.setContentType(MediaType.APPLICATION_JSON_VALUE);
                res.getWriter().write("{\"error\":\"Too many requests. Please wait before retrying.\",\"code\":\"RATE_LIMITED\"}");
                return;
            }
            hits.addLast(now);
        }

        if (now - lastCleanup > 5 * 60_000L) {
            lastCleanup = now;
            buckets.entrySet().removeIf(e -> {
                Deque<Long> d = e.getValue();
                Long last = d.peekLast();
                return last == null || now - last > 20 * 60_000L;
            });
        }

        chain.doFilter(req, res);
    }
}
