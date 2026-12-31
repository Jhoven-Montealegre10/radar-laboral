package com.radar;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Semaphore;
import org.springframework.web.filter.OncePerRequestFilter;

final class RequestProtection extends OncePerRequestFilter {
    static final int MAX_JSON_BYTES = 128 * 1024;
    private static final int MAX_KEYS = 12_000;
    private static final long WINDOW_NANOS = java.time.Duration.ofMinutes(1).toNanos();

    private final BurstLimits limits = new BurstLimits();
    private final Semaphore uploads = new Semaphore(4);

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain next)
            throws ServletException, IOException {
        String path = request.getServletPath();
        if (!path.startsWith("/api/")) {
            next.doFilter(request, response);
            return;
        }
        if (path.equals("/api/job-chat") || path.startsWith("/api/job-chat/")) {
            response.setHeader("Cache-Control", "no-store");
        }
        String type = request.getContentType();
        String media = type == null ? "" : type.toLowerCase(Locale.ROOT).split(";", 2)[0].trim();
        boolean multipart = media.equals("multipart/form-data");
        int limit = requestLimit(path, request.getMethod(), multipart);
        String key = request.getRemoteAddr() + ":" + limit;
        if (!limits.allow(key, limit, System.nanoTime())) {
            response.setHeader("Retry-After", "60");
            reject(response, 429, "Demasiadas solicitudes. Intenta de nuevo más tarde.");
            return;
        }

        if (multipart && !uploads.tryAcquire()) {
            response.setHeader("Retry-After", "10");
            reject(response, 429, "Hay demasiados archivos en proceso.");
            return;
        }
        try {
            if (media.equals("application/json") || media.endsWith("+json")) {
                if (request.getContentLengthLong() > MAX_JSON_BYTES) {
                    reject(response, 413, "La solicitud JSON es demasiado grande.");
                    return;
                }
                byte[] bytes = request.getInputStream().readNBytes(MAX_JSON_BYTES + 1);
                if (bytes.length > MAX_JSON_BYTES) {
                    reject(response, 413, "La solicitud JSON es demasiado grande.");
                    return;
                }
                next.doFilter(new BufferedJsonRequest(request, bytes), response);
            } else {
                next.doFilter(request, response);
            }
        } finally {
            if (multipart) uploads.release();
        }
    }

    static int requestLimit(String path, String method, boolean multipart) {
        if (multipart) return 8;
        if (path.equals("/api/job-chat") || path.startsWith("/api/job-chat/")) return 6;
        if (path.equals("/api/login") || path.equals("/api/register") || path.equals("/api/recovery/reset")
                || path.startsWith("/api/account/") || path.equals("/api/vacancies/refresh")) return 10;
        if (!method.equals("GET") && !method.equals("HEAD")) return 45;
        return 180;
    }

    private static void reject(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.setHeader("Cache-Control", "no-store");
        response.getWriter().write("{\"message\":\"" + message + "\"}");
    }

    static final class BurstLimits {
        private final Map<String, Integer> counts = new HashMap<>();
        private long window = Long.MIN_VALUE;

        synchronized boolean allow(String key, int limit, long now) {
            long current = Math.floorDiv(now, WINDOW_NANOS);
            if (current != window) {
                counts.clear();
                window = current;
            }
            Integer used = counts.get(key);
            if (used == null && counts.size() >= MAX_KEYS) return false;
            if (used != null && used >= limit) return false;
            counts.put(key, used == null ? 1 : used + 1);
            return true;
        }
    }

    private static final class BufferedJsonRequest extends HttpServletRequestWrapper {
        private final byte[] body;

        BufferedJsonRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            var source = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override public int read() { return source.read(); }
                @Override public int read(byte[] target, int offset, int length) {
                    return source.read(target, offset, length);
                }
                @Override public boolean isFinished() { return source.available() == 0; }
                @Override public boolean isReady() { return true; }
                @Override public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException("La API usa lectura síncrona.");
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }
    }
}
