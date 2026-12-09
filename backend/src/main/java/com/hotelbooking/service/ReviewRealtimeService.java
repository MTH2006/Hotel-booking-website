package com.hotelbooking.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Kênh đồng bộ thời gian thực (SSE) cho trang Đánh giá khách sạn và Staff Workspace HESTORA.
 */
@Service
public class ReviewRealtimeService {

    private static final Logger log = LoggerFactory.getLogger(ReviewRealtimeService.class);
    private static final long EMITTER_TIMEOUT_MS = 30 * 60 * 1000L;

    private final List<SseEmitter> emitters = new CopyOnWriteArrayList<>();

    public SseEmitter subscribe() {
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        emitters.add(emitter);
        emitter.onCompletion(() -> emitters.remove(emitter));
        emitter.onTimeout(() -> {
            emitters.remove(emitter);
            emitter.complete();
        });
        emitter.onError(ex -> emitters.remove(emitter));

        try {
            emitter.send(SseEmitter.event()
                    .name("connected")
                    .data(Map.of("status", "connected", "timestamp", Instant.now().toEpochMilli())));
        } catch (IOException ex) {
            emitters.remove(emitter);
        }
        return emitter;
    }

    public void broadcastReviewUpdate(Long hotelId, String action) {
        broadcastReviewUpdate(hotelId, null, action);
    }

    public void broadcastReviewUpdate(Long hotelId, Long reviewId, String action) {
        if (emitters.isEmpty()) return;
        Map<String, Object> payload = Map.of(
                "hotelId", hotelId != null ? hotelId : 0L,
                "reviewId", reviewId != null ? reviewId : 0L,
                "action", action != null ? action : "UPDATED",
                "timestamp", Instant.now().toEpochMilli()
        );
        broadcastEvent("review-updated", payload);
    }

    public void broadcastEvent(String eventName, Map<String, Object> payload) {
        if (emitters.isEmpty()) return;
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name(eventName).data(payload));
            } catch (Exception ex) {
                log.debug("Removing stale review SSE emitter: {}", ex.getMessage());
                emitters.remove(emitter);
            }
        }
    }
}
