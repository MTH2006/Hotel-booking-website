package com.hotelbooking.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Kênh SSE theo từng tài khoản khách hàng để đẩy thông báo mới theo thời gian thực.
 */
@Service
public class CustomerNotificationRealtimeService {

    private static final Logger log = LoggerFactory.getLogger(CustomerNotificationRealtimeService.class);
    private static final long EMITTER_TIMEOUT_MS = 30 * 60 * 1000L;

    private final Map<Long, List<SseEmitter>> userEmitters = new ConcurrentHashMap<>();

    public SseEmitter subscribe(Long userId) {
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        List<SseEmitter> list = userEmitters.computeIfAbsent(userId, k -> new CopyOnWriteArrayList<>());
        list.add(emitter);

        Runnable cleanup = () -> {
            List<SseEmitter> current = userEmitters.get(userId);
            if (current != null) {
                current.remove(emitter);
                if (current.isEmpty()) {
                    userEmitters.remove(userId);
                }
            }
        };

        emitter.onCompletion(cleanup);
        emitter.onTimeout(() -> {
            cleanup.run();
            emitter.complete();
        });
        emitter.onError(ex -> cleanup.run());

        try {
            emitter.send(SseEmitter.event()
                    .name("connected")
                    .data(Map.of("status", "connected", "userId", userId, "timestamp", Instant.now().toEpochMilli())));
        } catch (IOException ex) {
            cleanup.run();
        }
        return emitter;
    }

    public void pushToUser(Long userId, Map<String, Object> payload) {
        if (userId == null) return;
        List<SseEmitter> emitters = userEmitters.get(userId);
        if (emitters == null || emitters.isEmpty()) return;

        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name("notification-created").data(payload));
            } catch (Exception ex) {
                log.debug("Removing stale customer notification SSE emitter for user {}: {}", userId, ex.getMessage());
                emitters.remove(emitter);
            }
        }
    }
}
