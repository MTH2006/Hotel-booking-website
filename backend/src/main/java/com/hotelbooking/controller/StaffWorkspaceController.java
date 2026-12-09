package com.hotelbooking.controller;

import com.hotelbooking.model.Booking;
import com.hotelbooking.model.Hotel;
import com.hotelbooking.model.Review;
import com.hotelbooking.model.ShiftNote;
import com.hotelbooking.model.StaffNotification;
import com.hotelbooking.model.User;
import com.hotelbooking.repository.BookingRepository;
import com.hotelbooking.repository.HotelRepository;
import com.hotelbooking.repository.ShiftNoteRepository;
import com.hotelbooking.repository.StaffNotificationRepository;
import com.hotelbooking.repository.UserRepository;
import com.hotelbooking.security.AccessControlService;
import com.hotelbooking.service.ReviewRealtimeService;
import com.hotelbooking.service.ReviewService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

@RestController
@RequestMapping("/api/staff")
@CrossOrigin(origins = "*")
public class StaffWorkspaceController {

    private static final Set<String> VALID_PRIORITIES = Set.of("NORMAL", "IMPORTANT", "URGENT");

    private final AccessControlService accessControl;
    private final HotelRepository hotels;
    private final BookingRepository bookings;
    private final UserRepository users;
    private final ShiftNoteRepository shiftNotes;
    private final StaffNotificationRepository staffNotifications;
    private final ReviewService reviewService;
    private final ReviewRealtimeService reviewRealtimeService;

    public StaffWorkspaceController(
            AccessControlService accessControl,
            HotelRepository hotels,
            BookingRepository bookings,
            UserRepository users,
            ShiftNoteRepository shiftNotes,
            StaffNotificationRepository staffNotifications,
            ReviewService reviewService,
            ReviewRealtimeService reviewRealtimeService) {
        this.accessControl = accessControl;
        this.hotels = hotels;
        this.bookings = bookings;
        this.users = users;
        this.shiftNotes = shiftNotes;
        this.staffNotifications = staffNotifications;
        this.reviewService = reviewService;
        this.reviewRealtimeService = reviewRealtimeService;
    }

    private Optional<User> authenticateStaff(String authorization, String tokenParam) {
        String effectiveAuth = (authorization != null && !authorization.isBlank())
                ? authorization
                : (tokenParam != null && !tokenParam.isBlank() ? "Bearer " + tokenParam.trim() : null);
        return accessControl.authenticate(effectiveAuth);
    }

    private ResponseEntity<?> checkStaffAccess(Optional<User> userOpt) {
        if (userOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "Vui lòng đăng nhập tài khoản nhân viên."));
        }
        User u = userOpt.get();
        if (!u.isActive()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("message", "Tài khoản nhân viên đã bị khóa."));
        }
        if (!accessControl.isStaffOrAdmin(u)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("message", "Chỉ nhân viên hoặc quản trị viên mới có quyền truy cập."));
        }
        return null;
    }

    // =========================================================================
    // 1. HOTELS LIST FOR STAFF WORKSPACE
    // =========================================================================

    @GetMapping("/hotels")
    public ResponseEntity<?> getStaffHotels(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> userOpt = authenticateStaff(authorization, null);
        ResponseEntity<?> denied = checkStaffAccess(userOpt);
        if (denied != null) return denied;

        List<Hotel> activeHotels = hotels.findAll().stream()
                .filter(h -> !Boolean.FALSE.equals(h.getActive()))
                .toList();
        return ResponseEntity.ok(activeHotels);
    }

    // =========================================================================
    // 2. CUSTOMER DIRECTORY & BOOKING HISTORY
    // =========================================================================

    @GetMapping("/customers")
    public ResponseEntity<?> searchCustomers(
            @RequestParam(required = false) String keyword,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> userOpt = authenticateStaff(authorization, null);
        ResponseEntity<?> denied = checkStaffAccess(userOpt);
        if (denied != null) return denied;

        List<Booking> allBookings = bookings.findAllByOrderByCreatedAtDesc();
        Map<String, CustomerAggregate> byKey = new LinkedHashMap<>();

        for (Booking b : allBookings) {
            String key = (b.getGuestEmail() != null && !b.getGuestEmail().isBlank())
                    ? b.getGuestEmail().trim().toLowerCase()
                    : (b.getGuestPhone() != null && !b.getGuestPhone().isBlank()
                        ? b.getGuestPhone().trim()
                        : ("booking-" + b.getId()));
            CustomerAggregate agg = byKey.computeIfAbsent(key, k -> new CustomerAggregate(
                    b.getGuestName(), b.getGuestEmail(), b.getGuestPhone()
            ));
            agg.addBooking(b);
        }

        // Also include registered customer users who may have zero bookings yet
        for (User u : users.findAll()) {
            String role = u.getRole() != null ? u.getRole().toUpperCase() : "USER";
            if (!"USER".equals(role) && !"CUSTOMER".equals(role)) continue;
            if (u.getEmail() == null || u.getEmail().isBlank()) continue;
            String key = u.getEmail().trim().toLowerCase();
            byKey.putIfAbsent(key, new CustomerAggregate(u.getName(), u.getEmail(), u.getPhone()));
        }

        String kw = keyword != null ? keyword.trim().toLowerCase() : "";
        List<Map<String, Object>> result = byKey.values().stream()
                .filter(c -> kw.isEmpty()
                        || safeLower(c.name).contains(kw)
                        || safeLower(c.email).contains(kw)
                        || safeLower(c.phone).contains(kw))
                .map(CustomerAggregate::toMap)
                .toList();
        return ResponseEntity.ok(result);
    }

    // =========================================================================
    // 3. SHIFT NOTES & HANDOVER LOG (PostgreSQL-backed)
    // =========================================================================

    @GetMapping("/shift-notes")
    public ResponseEntity<?> listShiftNotes(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> userOpt = authenticateStaff(authorization, null);
        ResponseEntity<?> denied = checkStaffAccess(userOpt);
        if (denied != null) return denied;
        return ResponseEntity.ok(shiftNotes.findAllByOrderByCreatedAtDesc());
    }

    @PostMapping("/shift-notes")
    public ResponseEntity<?> createShiftNote(
            @RequestBody Map<String, String> body,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> userOpt = authenticateStaff(authorization, null);
        ResponseEntity<?> denied = checkStaffAccess(userOpt);
        if (denied != null) return denied;

        String content = body != null && body.get("content") != null ? body.get("content").trim() : "";
        if (content.isEmpty() || content.length() > 3000) {
            return ResponseEntity.badRequest().body(Map.of("message", "Nội dung ghi chú ca làm cần từ 1 đến 3000 ký tự."));
        }
        String shiftName = body.get("shiftName") != null && !body.get("shiftName").isBlank()
                ? body.get("shiftName").trim() : "Ca làm việc";
        String priority = body.get("priority") != null ? body.get("priority").trim().toUpperCase() : "NORMAL";
        if (!VALID_PRIORITIES.contains(priority)) {
            priority = "NORMAL";
        }

        User staff = userOpt.get();
        ShiftNote note = new ShiftNote();
        note.setAuthorId(staff.getId());
        note.setAuthorName(staff.getName() != null ? staff.getName() : staff.getEmail());
        note.setShiftName(shiftName);
        note.setPriority(priority);
        note.setContent(content);
        note.setHandedOver(false);
        note.setCreatedAt(LocalDateTime.now());
        note.setUpdatedAt(LocalDateTime.now());

        return ResponseEntity.status(HttpStatus.CREATED).body(shiftNotes.save(note));
    }

    @PatchMapping("/shift-notes/{id}/handover")
    public ResponseEntity<?> acknowledgeShiftHandover(
            @PathVariable Long id,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> userOpt = authenticateStaff(authorization, null);
        ResponseEntity<?> denied = checkStaffAccess(userOpt);
        if (denied != null) return denied;

        User staff = userOpt.get();
        return shiftNotes.findById(id)
                .<ResponseEntity<?>>map(note -> {
                    note.setHandedOver(true);
                    note.setAcknowledgedByName(staff.getName() != null ? staff.getName() : staff.getEmail());
                    note.setAcknowledgedAt(LocalDateTime.now());
                    note.setUpdatedAt(LocalDateTime.now());
                    return ResponseEntity.ok(shiftNotes.save(note));
                })
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .body(Map.of("message", "Không tìm thấy ghi chú ca làm.")));
    }

    @DeleteMapping("/shift-notes/{id}")
    public ResponseEntity<?> deleteShiftNote(
            @PathVariable Long id,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> userOpt = authenticateStaff(authorization, null);
        ResponseEntity<?> denied = checkStaffAccess(userOpt);
        if (denied != null) return denied;

        User staff = userOpt.get();
        Optional<ShiftNote> found = shiftNotes.findById(id);
        if (found.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", "Không tìm thấy ghi chú ca làm."));
        }
        ShiftNote note = found.get();
        boolean canDelete = accessControl.isManagerOrAdmin(staff)
                || (note.getAuthorId() != null && note.getAuthorId().equals(staff.getId()));
        if (!canDelete) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("message", "Bạn chỉ có thể xóa ghi chú do chính mình tạo."));
        }
        shiftNotes.delete(note);
        return ResponseEntity.noContent().build();
    }

    // =========================================================================
    // 4. TWO-WAY REVIEW MANAGEMENT & STAFF NOTIFICATIONS
    // =========================================================================

    @GetMapping("/reviews")
    public ResponseEntity<?> getStaffReviews(
            @RequestParam(required = false) Long hotelId,
            @RequestParam(required = false) Integer rating,
            @RequestParam(required = false, defaultValue = "ALL") String replyStatus,
            @RequestParam(required = false, defaultValue = "ALL") String readStatus,
            @RequestParam(required = false, defaultValue = "ALL") String moderationStatus,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> userOpt = authenticateStaff(authorization, null);
        ResponseEntity<?> denied = checkStaffAccess(userOpt);
        if (denied != null) return denied;

        return ResponseEntity.ok(reviewService.getStaffReviews(
                userOpt.get(), hotelId, rating, replyStatus, readStatus, moderationStatus, keyword, fromDate, toDate));
    }

    @GetMapping("/reviews/{id:\\d+}")
    public ResponseEntity<?> getStaffReviewDetail(
            @PathVariable Long id,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> userOpt = authenticateStaff(authorization, null);
        ResponseEntity<?> denied = checkStaffAccess(userOpt);
        if (denied != null) return denied;

        try {
            return ResponseEntity.ok(reviewService.getStaffReviewDetailAndMarkRead(userOpt.get(), id));
        } catch (NoSuchElementException ex) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", ex.getMessage()));
        }
    }

    @PutMapping("/reviews/{id:\\d+}/read")
    public ResponseEntity<?> markReviewRead(
            @PathVariable Long id,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> userOpt = authenticateStaff(authorization, null);
        ResponseEntity<?> denied = checkStaffAccess(userOpt);
        if (denied != null) return denied;

        try {
            long unreadCount = reviewService.markStaffReviewRead(userOpt.get(), id);
            return ResponseEntity.ok(Map.of("read", true, "unreadCount", unreadCount));
        } catch (NoSuchElementException ex) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", ex.getMessage()));
        }
    }

    @RequestMapping(value = "/reviews/{id:\\d+}/reply", method = {RequestMethod.POST, RequestMethod.PUT})
    public ResponseEntity<?> replyToReview(
            @PathVariable Long id,
            @RequestBody(required = false) Map<String, String> body,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> userOpt = authenticateStaff(authorization, null);
        ResponseEntity<?> denied = checkStaffAccess(userOpt);
        if (denied != null) return denied;

        String reply = body != null ? body.get("reply") : null;
        try {
            Review updated = reviewService.replyToReview(userOpt.get(), id, reply);
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "message", "Đã lưu phản hồi đánh giá thành công!",
                    "review", updated
            ));
        } catch (NoSuchElementException ex) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", ex.getMessage()));
        } catch (SecurityException ex) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", ex.getMessage()));
        } catch (IllegalStateException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", ex.getMessage()));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        }
    }

    @DeleteMapping("/reviews/{id:\\d+}/reply")
    public ResponseEntity<?> deleteReviewReply(
            @PathVariable Long id,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> userOpt = authenticateStaff(authorization, null);
        ResponseEntity<?> denied = checkStaffAccess(userOpt);
        if (denied != null) return denied;

        try {
            Review updated = reviewService.deleteStaffReply(userOpt.get(), id);
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "message", "Đã xóa phản hồi đánh giá.",
                    "review", updated
            ));
        } catch (NoSuchElementException ex) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", ex.getMessage()));
        } catch (SecurityException ex) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", ex.getMessage()));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        }
    }

    @GetMapping("/notifications")
    public ResponseEntity<?> getStaffNotifications(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> userOpt = authenticateStaff(authorization, null);
        ResponseEntity<?> denied = checkStaffAccess(userOpt);
        if (denied != null) return denied;

        User staff = userOpt.get();
        List<StaffNotification> items = staffNotifications.findByStaffUserIdOrderByCreatedAtDesc(staff.getId());
        long unreadCount = items.stream().filter(n -> !n.isRead()).count();
        return ResponseEntity.ok(Map.of("notifications", items, "unreadCount", unreadCount));
    }

    @PutMapping("/notifications/{id:\\d+}/read")
    public ResponseEntity<?> markStaffNotificationRead(
            @PathVariable Long id,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> userOpt = authenticateStaff(authorization, null);
        ResponseEntity<?> denied = checkStaffAccess(userOpt);
        if (denied != null) return denied;

        User staff = userOpt.get();
        Optional<StaffNotification> opt = staffNotifications.findById(id);
        if (opt.isEmpty() || !staff.getId().equals(opt.get().getStaffUserId())) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", "Không tìm thấy thông báo."));
        }
        StaffNotification notif = opt.get();
        notif.setRead(true);
        staffNotifications.save(notif);
        long unreadCount = staffNotifications.countByStaffUserIdAndReadFalse(staff.getId());
        return ResponseEntity.ok(Map.of("success", true, "unreadCount", unreadCount));
    }

    @PutMapping("/notifications/read-all")
    public ResponseEntity<?> markAllStaffNotificationsRead(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> userOpt = authenticateStaff(authorization, null);
        ResponseEntity<?> denied = checkStaffAccess(userOpt);
        if (denied != null) return denied;

        User staff = userOpt.get();
        List<StaffNotification> items = staffNotifications.findByStaffUserIdOrderByCreatedAtDesc(staff.getId());
        for (StaffNotification n : items) {
            if (!n.isRead()) {
                n.setRead(true);
                staffNotifications.save(n);
            }
        }
        return ResponseEntity.ok(Map.of("success", true, "unreadCount", 0));
    }

    @GetMapping(value = "/reviews/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> streamStaffReviewUpdates(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestParam(value = "token", required = false) String tokenParam) {
        Optional<User> userOpt = authenticateStaff(authorization, tokenParam);
        if (userOpt.isEmpty() || !userOpt.get().isActive() || !accessControl.isStaffOrAdmin(userOpt.get())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        return ResponseEntity.ok(reviewRealtimeService.subscribe());
    }

    private String safeLower(String val) {
        return val == null ? "" : val.toLowerCase();
    }

    private static final class CustomerAggregate {
        private final String name;
        private final String email;
        private final String phone;
        private int count = 0;
        private long totalSpend = 0L;
        private LocalDate lastCheckIn = null;
        private final List<Map<String, Object>> history = new ArrayList<>();

        private CustomerAggregate(String name, String email, String phone) {
            this.name = name != null && !name.isBlank() ? name : "Khách hàng";
            this.email = email;
            this.phone = phone;
        }

        private void addBooking(Booking b) {
            count++;
            if (!"CANCELLED".equalsIgnoreCase(b.getStatus())) {
                totalSpend += (b.getTotalPrice() != null ? b.getTotalPrice() : 0L);
            }
            if (b.getCheckIn() != null && (lastCheckIn == null || b.getCheckIn().isAfter(lastCheckIn))) {
                lastCheckIn = b.getCheckIn();
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("bookingId", b.getBookingId());
            row.put("hotelName", b.getHotelName());
            row.put("roomType", b.getRoomType());
            row.put("checkIn", b.getCheckIn());
            row.put("checkOut", b.getCheckOut());
            row.put("totalPrice", b.getTotalPrice());
            row.put("status", b.getStatus());
            row.put("paymentStatus", b.getPaymentStatus());
            history.add(row);
        }

        private Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", name);
            m.put("email", email != null ? email : "");
            m.put("phone", phone != null ? phone : "");
            m.put("bookingCount", count);
            m.put("totalSpend", totalSpend);
            m.put("lastCheckIn", lastCheckIn);
            m.put("bookings", history);
            return m;
        }
    }
}
