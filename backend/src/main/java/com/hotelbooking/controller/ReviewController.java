package com.hotelbooking.controller;

import com.hotelbooking.model.Review;
import com.hotelbooking.repository.BookingRepository;
import com.hotelbooking.repository.ReviewRepository;
import com.hotelbooking.repository.UserRepository;
import com.hotelbooking.service.AuthSessionService;
import com.hotelbooking.service.ReviewRealtimeService;
import com.hotelbooking.service.ReviewService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/reviews")
@CrossOrigin(origins = "*")
public class ReviewController {
    private final ReviewService service;
    private final AuthSessionService sessions;
    private final UserRepository users;
    private final BookingRepository bookings;
    private final ReviewRepository reviews;
    private final ReviewRealtimeService realtimeService;

    @Autowired
    public ReviewController(ReviewService service,
                            AuthSessionService sessions,
                            UserRepository users,
                            BookingRepository bookings,
                            ReviewRepository reviews,
                            ReviewRealtimeService realtimeService) {
        this.service = service;
        this.sessions = sessions;
        this.users = users;
        this.bookings = bookings;
        this.reviews = reviews;
        this.realtimeService = realtimeService;
    }

    @GetMapping
    public List<Review> published(@RequestParam Long hotelId) {
        return service.published(hotelId);
    }

    @GetMapping("/summary")
    public Map<String, Object> summary(@RequestParam(required = false) Long hotelId) {
        return service.getSummary(hotelId);
    }

    @GetMapping("/public")
    public Map<String, Object> publicReviews(
            @RequestParam(required = false) Long hotelId,
            @RequestParam(required = false) Integer rating,
            @RequestParam(defaultValue = "newest") String sort,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "6") int size) {
        return service.getPublicReviews(hotelId, rating, sort, page, size);
    }

    @GetMapping("/{id:\\d+}")
    public ResponseEntity<?> getSingleReview(
            @PathVariable Long id,
            @RequestHeader(value = "Authorization", required = false) String auth) {
        String uuid = sessions.userId(auth);
        boolean isStaffOrAdmin = false;
        if (uuid != null) {
            var user = users.findByUserUuid(uuid).orElse(null);
            if (user != null && user.isActive()) {
                String role = user.getRole() != null ? user.getRole().toUpperCase() : "";
                isStaffOrAdmin = Set.of("STAFF", "MANAGER", "ADMIN").contains(role);
            }
        }
        return service.getVisibleReview(id, uuid, isStaffOrAdmin)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(404).body(Map.of("message", "Không tìm thấy đánh giá.")));
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream() {
        return realtimeService.subscribe();
    }

    @GetMapping("/mine")
    public ResponseEntity<?> mine(@RequestHeader(value = "Authorization", required = false) String auth) {
        String uuid = sessions.userId(auth);
        if (uuid == null) return unauthorized();
        return ResponseEntity.ok(service.mine(uuid));
    }

    @GetMapping("/eligible-bookings")
    public ResponseEntity<?> eligible(@RequestHeader(value = "Authorization", required = false) String auth) {
        String uuid = sessions.userId(auth);
        if (uuid == null) return unauthorized();
        var user = users.findByUserUuid(uuid).orElse(null);
        if (user == null) return unauthorized();

        Set<Long> reviewedBookingIds = reviews.findByUserUuidOrderByCreatedAtDesc(uuid)
                .stream()
                .map(Review::getBookingId)
                .collect(Collectors.toSet());

        List<Map<String, Object>> eligible = bookings
                .findEligibleCompletedBookings(user.getId(), user.getEmail(), LocalDate.now())
                .stream()
                .filter(b -> !reviewedBookingIds.contains(b.getId()))
                .map(b -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", b.getId());
                    item.put("bookingId", b.getBookingId());
                    item.put("hotelId", b.getHotelId());
                    item.put("hotelName", b.getHotelName());
                    item.put("roomType", b.getRoomType());
                    item.put("checkIn", b.getCheckIn());
                    item.put("checkOut", b.getCheckOut());
                    return item;
                })
                .toList();
        return ResponseEntity.ok(eligible);
    }

    @PostMapping
    public ResponseEntity<?> create(@RequestHeader(value = "Authorization", required = false) String auth,
                                    @RequestBody ReviewRequest request) {
        String uuid = sessions.userId(auth);
        if (uuid == null) return unauthorized();
        try {
            return ResponseEntity.ok(service.create(uuid, toPayload(request)));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        }
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> edit(@RequestHeader(value = "Authorization", required = false) String auth,
                                  @PathVariable Long id,
                                  @RequestBody ReviewRequest request) {
        String uuid = sessions.userId(auth);
        if (uuid == null) return unauthorized();
        try {
            return ResponseEntity.ok(service.edit(uuid, id, toPayload(request)));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(@RequestHeader(value = "Authorization", required = false) String auth,
                                    @PathVariable Long id) {
        String uuid = sessions.userId(auth);
        if (uuid == null) return unauthorized();
        try {
            service.delete(uuid, id);
            return ResponseEntity.noContent().build();
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        }
    }

    @GetMapping("/admin/pending")
    public ResponseEntity<?> pending(@RequestHeader(value = "Authorization", required = false) String auth) {
        if (!sessions.isAdmin(auth)) return ResponseEntity.status(403).body(Map.of("message", "Chỉ Admin mới có quyền xem hàng chờ kiểm duyệt."));
        return ResponseEntity.ok(service.pending());
    }

    @PutMapping("/admin/{id}/moderation")
    public ResponseEntity<?> moderate(@RequestHeader(value = "Authorization", required = false) String auth,
                                      @PathVariable Long id,
                                      @RequestBody Map<String, String> body) {
        if (!sessions.isAdmin(auth)) return ResponseEntity.status(403).body(Map.of("message", "Chỉ Admin mới có quyền kiểm duyệt đánh giá."));
        try {
            return ResponseEntity.ok(service.moderate(id, body.get("status")));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        }
    }

    private ReviewService.ReviewPayload toPayload(ReviewRequest request) {
        if (request == null) {
            return new ReviewService.ReviewPayload(null, null, null, null, null, null, null, null, null, null);
        }
        return new ReviewService.ReviewPayload(
                request.bookingId(),
                request.rating(),
                request.title(),
                request.cleanlinessRating(),
                request.facilitiesRating(),
                request.locationRating(),
                request.serviceRating(),
                request.staffRating(),
                request.comment(),
                request.images()
        );
    }

    private ResponseEntity<Map<String, String>> unauthorized() {
        return ResponseEntity.status(401).body(Map.of("message", "Vui lòng đăng nhập để tiếp tục."));
    }

    public record ReviewRequest(
            Long bookingId,
            Integer rating,
            String title,
            Integer cleanlinessRating,
            Integer facilitiesRating,
            Integer locationRating,
            Integer serviceRating,
            Integer staffRating,
            String comment,
            List<String> images
    ) {}
}
