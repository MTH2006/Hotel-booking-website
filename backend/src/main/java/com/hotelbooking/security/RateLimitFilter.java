package com.hotelbooking.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * FR-TECH-09: Bộ lọc giới hạn tần suất (Rate Limiting) cho các endpoint nhạy cảm
 * (đăng nhập, đăng ký, quên/đặt lại mật khẩu, gửi hỗ trợ, chat AI).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RateLimitFilter extends OncePerRequestFilter {

    private static final long WINDOW_MILLIS = 60_000L;

    private final boolean enabled;
    private final int maxRequestsPerMinute;
    private final Map<String, Deque<Long>> requestLog = new ConcurrentHashMap<>();

    public RateLimitFilter(
            @Value("${app.rate-limit.enabled:true}") boolean enabled,
            @Value("${app.rate-limit.max-requests-per-minute:60}") int maxRequestsPerMinute) {
        this.enabled = enabled;
        this.maxRequestsPerMinute = Math.max(1, maxRequestsPerMinute);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        if (!enabled || !isRateLimitedEndpoint(request)) {
            filterChain.doFilter(request, response);
            return;
        }

        String clientKey = resolveClientIp(request) + ":" + resolveBucket(request);
        long now = System.currentTimeMillis();

        if (!tryAcquire(clientKey, now)) {
            response.setStatus(429);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType("application/json;charset=UTF-8");
            response.setHeader("Retry-After", "60");
            response.getWriter().write("{\"success\":false,\"message\":\"Bạn gửi yêu cầu quá nhanh. Vui lòng thử lại sau ít phút.\"}");
            return;
        }

        filterChain.doFilter(request, response);
    }

    boolean tryAcquire(String key, long nowMillis) {
        Deque<Long> timestamps = requestLog.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (timestamps) {
            long cutoff = nowMillis - WINDOW_MILLIS;
            while (!timestamps.isEmpty() && timestamps.peekFirst() < cutoff) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= maxRequestsPerMinute) {
                return false;
            }
            timestamps.addLast(nowMillis);
            return true;
        }
    }

    private boolean isRateLimitedEndpoint(HttpServletRequest request) {
        String path = request.getRequestURI();
        String method = request.getMethod();
        if (path == null) return false;

        if ("POST".equalsIgnoreCase(method) && path.startsWith("/api/auth/")
                && (path.endsWith("/login")
                    || path.endsWith("/register")
                    || path.endsWith("/verify-email-otp")
                    || path.endsWith("/resend-email-otp")
                    || path.endsWith("/forgot-password")
                    || path.endsWith("/reset-password"))) {
            return true;
        }
        if ("POST".equalsIgnoreCase(method) && "/api/support/requests".equals(path)) {
            return true;
        }
        return "POST".equalsIgnoreCase(method) && "/api/ai/chat".equals(path);
    }

    private String resolveBucket(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (path.startsWith("/api/auth/")) return "auth";
        if (path.startsWith("/api/support/")) return "support";
        return "ai";
    }

    private String resolveClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        String remote = request.getRemoteAddr();
        return remote != null ? remote : "unknown";
    }
}
