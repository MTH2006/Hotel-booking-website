package com.hotelbooking.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hotelbooking.model.Booking;
import com.hotelbooking.model.CustomerNotification;
import com.hotelbooking.model.Hotel;
import com.hotelbooking.model.Review;
import com.hotelbooking.model.StaffNotification;
import com.hotelbooking.model.User;
import com.hotelbooking.repository.BookingRepository;
import com.hotelbooking.repository.CustomerNotificationRepository;
import com.hotelbooking.repository.HotelRepository;
import com.hotelbooking.repository.ReviewRepository;
import com.hotelbooking.repository.StaffNotificationRepository;
import com.hotelbooking.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class ReviewService {
    private static final int MAX_IMAGES = 4;
    private static final int MAX_IMAGE_LENGTH = 1_500_000;
    private static final int MAX_TITLE_LENGTH = 180;
    private static final int MAX_REPLY_LENGTH = 2000;
    private static final String NOTIF_TYPE_NEW_REVIEW = "NEW_REVIEW";
    private static final String NOTIF_TYPE_REVIEW_REPLY = "REVIEW_REPLY";
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {};

    private final ReviewRepository reviews;
    private final BookingRepository bookings;
    private final HotelRepository hotels;
    private final UserRepository users;
    private final ObjectMapper objectMapper;
    private final ReviewRealtimeService realtimeService;

    @Autowired(required = false)
    private StaffNotificationRepository staffNotifications;

    @Autowired(required = false)
    private CustomerNotificationRepository customerNotifications;

    @Autowired(required = false)
    private CustomerNotificationRealtimeService customerNotificationRealtime;

    public record ReviewPayload(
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

    public ReviewService(ReviewRepository reviews, BookingRepository bookings, HotelRepository hotels, UserRepository users) {
        this(reviews, bookings, hotels, users, new ObjectMapper(), null);
    }

    @Autowired
    public ReviewService(ReviewRepository reviews,
                         BookingRepository bookings,
                         HotelRepository hotels,
                         UserRepository users,
                         ObjectMapper objectMapper,
                         ReviewRealtimeService realtimeService) {
        this.reviews = reviews;
        this.bookings = bookings;
        this.hotels = hotels;
        this.users = users;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
        this.realtimeService = realtimeService;
    }

    public List<Review> published(Long hotelId) {
        return enrich(reviews.findByHotelIdAndStatusOrderByCreatedAtDesc(hotelId, "PUBLISHED"));
    }

    public List<Review> mine(String uuid) {
        return enrich(reviews.findByUserUuidOrderByCreatedAtDesc(uuid));
    }

    public List<Review> pending() {
        return enrich(reviews.findByStatusOrderByCreatedAtDesc("PENDING"));
    }

    public Optional<Review> getVisibleReview(Long reviewId, String viewerUuid, boolean staffOrAdmin) {
        return reviews.findById(reviewId).filter(r ->
                "PUBLISHED".equalsIgnoreCase(r.getStatus())
                        || staffOrAdmin
                        || (viewerUuid != null && viewerUuid.equals(r.getUserUuid()))
        ).map(this::enrichOne);
    }

    public Map<String, Object> getSummary(Long hotelId) {
        List<Review> list = hotelId != null
                ? reviews.findByHotelIdAndStatus(hotelId, "PUBLISHED")
                : reviews.findByStatusOrderByCreatedAtDesc("PUBLISHED");
        int total = list.size();
        double average = total == 0
                ? 0.0
                : roundOneDecimal(list.stream().mapToInt(Review::getRating).average().orElse(0.0));

        List<Map<String, Object>> distribution = new ArrayList<>(5);
        for (int star = 5; star >= 1; star--) {
            final int target = star;
            long count = list.stream().filter(r -> Objects.equals(r.getRating(), target)).count();
            int percentage = total == 0 ? 0 : (int) Math.round((count * 100.0) / total);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("star", star);
            row.put("count", count);
            row.put("percentage", percentage);
            distribution.add(row);
        }

        List<Map<String, Object>> criteria = List.of(
                criterionEntry("cleanliness", "Sạch sẽ", averageCriterion(list, Review::getCleanlinessRating)),
                criterionEntry("facilities", "Tiện nghi", averageCriterion(list, Review::getFacilitiesRating)),
                criterionEntry("location", "Vị trí", averageCriterion(list, Review::getLocationRating)),
                criterionEntry("service", "Dịch vụ", averageCriterion(list, Review::getServiceRating)),
                criterionEntry("staff", "Nhân viên", averageCriterion(list, Review::getStaffRating))
        );

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("hotelId", hotelId);
        result.put("totalReviews", total);
        result.put("averageRating", average);
        result.put("ratingLabel", resolveRatingLabel(average, total));
        result.put("distribution", distribution);
        result.put("criteria", criteria);
        return result;
    }

    public Map<String, Object> getPublicReviews(Long hotelId, Integer rating, String sort, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(50, Math.max(1, size));

        List<Review> base = hotelId != null
                ? reviews.findByHotelIdAndStatusOrderByCreatedAtDesc(hotelId, "PUBLISHED")
                : reviews.findByStatusOrderByCreatedAtDesc("PUBLISHED");

        List<Review> filtered = base.stream()
                .filter(r -> rating == null || rating < 1 || rating > 5 || Objects.equals(r.getRating(), rating))
                .sorted(buildComparator(sort))
                .toList();

        int totalElements = filtered.size();
        int totalPages = totalElements == 0 ? 0 : (int) Math.ceil((double) totalElements / safeSize);
        int fromIndex = Math.min(safePage * safeSize, totalElements);
        int toIndex = Math.min(fromIndex + safeSize, totalElements);
        List<Review> pageItems = enrich(new ArrayList<>(filtered.subList(fromIndex, toIndex)));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", pageItems);
        result.put("page", safePage);
        result.put("size", safeSize);
        result.put("totalElements", totalElements);
        result.put("totalPages", totalPages);
        result.put("hasMore", toIndex < totalElements);
        return result;
    }

    @Transactional
    public Review create(String uuid, Long bookingId, Integer rating, String comment) {
        return create(uuid, new ReviewPayload(bookingId, rating, null, null, null, null, null, null, comment, null));
    }

    @Transactional
    public Review create(String uuid, ReviewPayload payload) {
        if (payload == null || payload.bookingId() == null) {
            throw new IllegalArgumentException("Vui lòng chọn đơn đặt phòng đã hoàn tất.");
        }
        Booking booking = bookings.findById(payload.bookingId())
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy đơn đặt phòng."));
        var user = users.findByUserUuid(uuid)
                .orElseThrow(() -> new IllegalArgumentException("Tài khoản không hợp lệ."));

        boolean ownsByEmail = booking.getGuestEmail() != null && user.getEmail() != null
                && booking.getGuestEmail().equalsIgnoreCase(user.getEmail());
        boolean ownsByUserId = booking.getUserId() != null && user.getId() != null
                && booking.getUserId().equals(user.getId());
        if (!ownsByEmail && !ownsByUserId) {
            throw new IllegalArgumentException("Đơn đặt phòng không thuộc tài khoản này.");
        }
        if (!"COMPLETED".equals(booking.getStatus())
                || (booking.getCheckOut() != null && booking.getCheckOut().isAfter(LocalDate.now()))) {
            throw new IllegalArgumentException("Chỉ có thể đánh giá sau khi lưu trú đã hoàn thành.");
        }
        if (reviews.findByBookingId(payload.bookingId()).isPresent()) {
            throw new IllegalArgumentException("Đơn đặt phòng này đã được đánh giá.");
        }

        validatePayload(payload);

        Review review = new Review();
        review.setHotelId(booking.getHotelId());
        review.setBookingId(payload.bookingId());
        review.setUserUuid(uuid);
        review.setAuthorName(user.getName());
        review.setStaffRead(false);
        applyPayload(review, payload);

        Review saved = reviews.save(review);
        Review enriched = enrichOne(saved);
        createStaffNotificationsForNewReview(enriched);
        broadcast(saved.getHotelId(), saved.getId(), "CREATED");
        return enriched;
    }

    @Transactional
    public Review edit(String uuid, Long id, Integer rating, String comment) {
        return edit(uuid, id, new ReviewPayload(null, rating, null, null, null, null, null, null, comment, null));
    }

    @Transactional
    public Review edit(String uuid, Long id, ReviewPayload payload) {
        Review review = reviews.findByIdAndUserUuid(id, uuid)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy đánh giá của bạn."));
        if ("REJECTED".equals(review.getStatus())) {
            throw new IllegalArgumentException("Đánh giá đã bị từ chối nên không thể chỉnh sửa.");
        }
        validatePayload(payload);
        applyPayload(review, payload);
        review.setStatus("PENDING");
        review.setUpdatedAt(LocalDateTime.now());
        Review saved = reviews.save(review);
        refreshRating(review.getHotelId());
        broadcast(review.getHotelId(), saved.getId(), "UPDATED");
        return enrichOne(saved);
    }

    @Transactional
    public void delete(String uuid, Long id) {
        Review review = reviews.findByIdAndUserUuid(id, uuid)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy đánh giá của bạn."));
        Long hotelId = review.getHotelId();
        reviews.delete(review);
        refreshRating(hotelId);
        broadcast(hotelId, id, "DELETED");
    }

    @Transactional
    public Review moderate(Long id, String status) {
        if (status == null || !List.of("PUBLISHED", "REJECTED").contains(status)) {
            throw new IllegalArgumentException("Trạng thái kiểm duyệt không hợp lệ.");
        }
        Review review = reviews.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy đánh giá."));
        review.setStatus(status);
        review.setUpdatedAt(LocalDateTime.now());
        Review saved = reviews.save(review);
        refreshRating(review.getHotelId());
        broadcast(review.getHotelId(), saved.getId(), "MODERATED_" + status);
        return enrichOne(saved);
    }

    // =========================================================================
    // STAFF REVIEW WORKSPACE & TWO-WAY NOTIFICATION METHODS
    // =========================================================================

    @Transactional(readOnly = true)
    public Map<String, Object> getStaffReviews(
            User staff,
            Long hotelId,
            Integer rating,
            String replyStatus,
            String readStatus,
            String moderationStatus,
            String keyword,
            LocalDate fromDate,
            LocalDate toDate) {

        List<Review> all = enrich(reviews.findAll(Sort.by(Sort.Direction.DESC, "createdAt")));
        Map<Long, Boolean> unreadMap = resolveStaffUnreadMap(staff, all);

        long totalCount = all.size();
        long unreadCount = 0;
        long repliedCount = 0;
        long unrepliedCount = 0;

        for (Review r : all) {
            boolean unread = unreadMap.getOrDefault(r.getId(), !r.isStaffRead());
            r.setUnreadForStaff(unread);
            if (unread) unreadCount++;
            if (hasReply(r)) repliedCount++;
            else unrepliedCount++;
        }

        String kw = keyword != null ? keyword.trim().toLowerCase() : "";
        List<Review> filtered = all.stream().filter(r -> {
            if (hotelId != null && !Objects.equals(r.getHotelId(), hotelId)) return false;
            if (rating != null && rating >= 1 && rating <= 5 && !Objects.equals(r.getRating(), rating)) return false;
            if (moderationStatus != null && !moderationStatus.isBlank()
                    && !"ALL".equalsIgnoreCase(moderationStatus)
                    && !moderationStatus.equalsIgnoreCase(r.getStatus())) return false;
            if ("REPLIED".equalsIgnoreCase(replyStatus) && !hasReply(r)) return false;
            if ("UNREPLIED".equalsIgnoreCase(replyStatus) && hasReply(r)) return false;
            boolean isUnread = Boolean.TRUE.equals(r.getUnreadForStaff());
            if ("UNREAD".equalsIgnoreCase(readStatus) && !isUnread) return false;
            if ("READ".equalsIgnoreCase(readStatus) && isUnread) return false;
            if (fromDate != null && r.getCreatedAt() != null && r.getCreatedAt().toLocalDate().isBefore(fromDate)) return false;
            if (toDate != null && r.getCreatedAt() != null && r.getCreatedAt().toLocalDate().isAfter(toDate)) return false;
            if (!kw.isEmpty()) {
                String haystack = String.join(" ",
                        safeStr(r.getAuthorName()),
                        safeStr(r.getHotelName()),
                        safeStr(r.getTitle()),
                        safeStr(r.getComment()),
                        safeStr(r.getBookingCode()),
                        safeStr(r.getStaffReply())
                ).toLowerCase();
                return haystack.contains(kw);
            }
            return true;
        }).toList();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("reviews", filtered);
        result.put("totalCount", totalCount);
        result.put("unreadCount", unreadCount);
        result.put("repliedCount", repliedCount);
        result.put("unrepliedCount", unrepliedCount);
        return result;
    }

    @Transactional
    public Map<String, Object> getStaffReviewDetailAndMarkRead(User staff, Long reviewId) {
        Review review = reviews.findById(reviewId)
                .orElseThrow(() -> new NoSuchElementException("Không tìm thấy đánh giá #" + reviewId));
        markNotificationReadForReview(staff, review);
        Review enriched = enrichOne(review);
        enriched.setUnreadForStaff(false);

        long unreadCount = countUnreadForStaff(staff);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("review", enriched);
        result.put("unreadCount", unreadCount);
        return result;
    }

    @Transactional
    public long markStaffReviewRead(User staff, Long reviewId) {
        Review review = reviews.findById(reviewId)
                .orElseThrow(() -> new NoSuchElementException("Không tìm thấy đánh giá #" + reviewId));
        markNotificationReadForReview(staff, review);
        return countUnreadForStaff(staff);
    }

    @Transactional
    public Review replyToReview(User staff, Long reviewId, String rawReply) {
        if (staff == null || !staff.isActive()) {
            throw new SecurityException("Tài khoản nhân viên không hợp lệ hoặc đã bị khóa.");
        }
        String role = staff.getRole() != null ? staff.getRole().toUpperCase() : "";
        if (!Set.of("STAFF", "MANAGER", "ADMIN").contains(role)) {
            throw new SecurityException("Chỉ nhân viên hoặc quản trị viên mới có quyền phản hồi đánh giá.");
        }

        Review review = reviews.findById(reviewId)
                .orElseThrow(() -> new NoSuchElementException("Không tìm thấy đánh giá #" + reviewId));

        if ("REJECTED".equalsIgnoreCase(review.getStatus())) {
            throw new IllegalStateException("Không thể phản hồi đánh giá đã bị từ chối.");
        }

        String trimmed = rawReply == null ? "" : rawReply.trim();
        if (trimmed.length() < 3 || trimmed.length() > MAX_REPLY_LENGTH) {
            throw new IllegalArgumentException("Nội dung phản hồi cần từ 3 đến " + MAX_REPLY_LENGTH + " ký tự.");
        }

        boolean isEdit = hasReply(review);
        LocalDateTime now = LocalDateTime.now();
        review.setStaffReply(trimmed);
        review.setStaffReplierId(staff.getId());
        review.setStaffReplierName(staff.getName() != null && !staff.getName().isBlank() ? staff.getName() : "Đội ngũ HESTORA");
        if (review.getStaffRepliedAt() == null) {
            review.setStaffRepliedAt(now);
        }
        review.setStaffReplyUpdatedAt(now);
        review.setUpdatedAt(now);

        markNotificationReadForReview(staff, review);
        Review saved = reviews.save(review);
        Review enriched = enrichOne(saved);
        enriched.setUnreadForStaff(false);

        notifyCustomerOfStaffReply(enriched, isEdit);
        broadcast(enriched.getHotelId(), enriched.getId(), isEdit ? "STAFF_REPLY_UPDATED" : "STAFF_REPLIED");
        return enriched;
    }

    @Transactional
    public Review deleteStaffReply(User staff, Long reviewId) {
        if (staff == null || !staff.isActive()) {
            throw new SecurityException("Tài khoản nhân viên không hợp lệ.");
        }
        Review review = reviews.findById(reviewId)
                .orElseThrow(() -> new NoSuchElementException("Không tìm thấy đánh giá #" + reviewId));

        if (!hasReply(review)) {
            throw new IllegalArgumentException("Đánh giá này chưa có phản hồi để xóa.");
        }

        String role = staff.getRole() != null ? staff.getRole().toUpperCase() : "";
        boolean isManagerOrAdmin = "ADMIN".equals(role) || "MANAGER".equals(role);
        boolean isReplier = review.getStaffReplierId() != null && review.getStaffReplierId().equals(staff.getId());
        if (!isManagerOrAdmin && !isReplier) {
            throw new SecurityException("Bạn chỉ có thể xóa phản hồi do chính mình tạo hoặc cần quyền Quản lý/Admin.");
        }

        review.setStaffReply(null);
        review.setStaffReplierId(null);
        review.setStaffReplierName(null);
        review.setStaffRepliedAt(null);
        review.setStaffReplyUpdatedAt(null);
        review.setUpdatedAt(LocalDateTime.now());

        Review saved = reviews.save(review);
        Review enriched = enrichOne(saved);
        broadcast(enriched.getHotelId(), enriched.getId(), "STAFF_REPLY_DELETED");
        return enriched;
    }

    private void createStaffNotificationsForNewReview(Review review) {
        if (staffNotifications == null || review == null || review.getId() == null) return;

        List<User> staffMembers = users.findAllActiveStaffMembers();
        if (staffMembers == null || staffMembers.isEmpty()) return;

        String hotelName = review.getHotelName() != null ? review.getHotelName() : ("Khách sạn #" + review.getHotelId());
        String snippet = truncate(review.getComment(), 140);
        String title = "Đánh giá mới " + review.getRating() + " sao — " + hotelName;
        String message = review.getAuthorName() + " vừa gửi đánh giá: \"" + snippet + "\"";

        for (User staff : staffMembers) {
            if (staff.getId() == null) continue;
            if (staffNotifications.existsByStaffUserIdAndReviewIdAndType(staff.getId(), review.getId(), NOTIF_TYPE_NEW_REVIEW)) {
                continue;
            }
            StaffNotification notif = new StaffNotification();
            notif.setStaffUserId(staff.getId());
            notif.setReviewId(review.getId());
            notif.setHotelId(review.getHotelId());
            notif.setHotelName(hotelName);
            notif.setType(NOTIF_TYPE_NEW_REVIEW);
            notif.setTitle(truncate(title, 200));
            notif.setMessage(message);
            notif.setRead(false);
            staffNotifications.save(notif);
        }
    }

    private void notifyCustomerOfStaffReply(Review review, boolean isEdit) {
        if (customerNotifications == null || review == null || review.getUserUuid() == null) return;
        Optional<User> authorOpt = users.findByUserUuid(review.getUserUuid());
        if (authorOpt.isEmpty()) return;

        User author = authorOpt.get();
        String hotelName = review.getHotelName() != null ? review.getHotelName() : ("Khách sạn #" + review.getHotelId());
        String bookingRef = review.getBookingCode() != null && !review.getBookingCode().isBlank()
                ? review.getBookingCode()
                : ("REV-" + review.getId());
        String replierName = review.getStaffReplierName() != null ? review.getStaffReplierName() : "Nhân viên HESTORA";
        String snippet = truncate(review.getStaffReply(), 160);

        CustomerNotification notif = new CustomerNotification();
        notif.setBookingId(bookingRef);
        notif.setUserId(author.getId());
        notif.setRecipientEmail(author.getEmail());
        notif.setReviewId(review.getId());
        notif.setHotelName(hotelName);
        notif.setTargetUrl("reviews.html?hotelId=" + review.getHotelId() + "&reviewId=" + review.getId() + "#review-" + review.getId());
        notif.setType(NOTIF_TYPE_REVIEW_REPLY);
        notif.setTitle(truncate((isEdit ? "Cập nhật phản hồi từ " : "Phản hồi mới từ ") + hotelName, 200));
        notif.setMessage(replierName + " đã phản hồi đánh giá của bạn: \"" + snippet + "\"");
        notif.setRead(false);
        CustomerNotification savedNotif = customerNotifications.save(notif);

        if (customerNotificationRealtime != null && author.getId() != null) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("notificationId", savedNotif.getId());
            payload.put("reviewId", review.getId());
            payload.put("hotelName", hotelName);
            payload.put("title", savedNotif.getTitle());
            payload.put("message", savedNotif.getMessage());
            payload.put("targetUrl", savedNotif.getTargetUrl());
            payload.put("type", savedNotif.getType());
            customerNotificationRealtime.pushToUser(author.getId(), payload);
        }
    }

    private void markNotificationReadForReview(User staff, Review review) {
        if (review == null) return;
        if (!review.isStaffRead()) {
            review.setStaffRead(true);
            reviews.save(review);
        }
        if (staffNotifications != null && staff != null && staff.getId() != null && review.getId() != null) {
            staffNotifications.findByStaffUserIdAndReviewIdAndType(staff.getId(), review.getId(), NOTIF_TYPE_NEW_REVIEW)
                    .ifPresent(notif -> {
                        if (!notif.isRead()) {
                            notif.setRead(true);
                            staffNotifications.save(notif);
                        }
                    });
        }
    }

    private Map<Long, Boolean> resolveStaffUnreadMap(User staff, List<Review> all) {
        if (staffNotifications == null || staff == null || staff.getId() == null) {
            return Collections.emptyMap();
        }
        List<StaffNotification> notifs = staffNotifications.findByStaffUserIdOrderByCreatedAtDesc(staff.getId());
        Map<Long, Boolean> map = new HashMap<>();
        for (StaffNotification n : notifs) {
            if (n.getReviewId() != null && NOTIF_TYPE_NEW_REVIEW.equals(n.getType())) {
                map.put(n.getReviewId(), !n.isRead());
            }
        }
        return map;
    }

    private long countUnreadForStaff(User staff) {
        if (staffNotifications != null && staff != null && staff.getId() != null) {
            return staffNotifications.countByStaffUserIdAndReadFalse(staff.getId());
        }
        return reviews.findAll().stream().filter(r -> !r.isStaffRead()).count();
    }

    private boolean hasReply(Review r) {
        return r != null && r.getStaffReply() != null && !r.getStaffReply().isBlank();
    }

    private String truncate(String text, int max) {
        if (text == null) return "";
        String t = text.trim();
        return t.length() <= max ? t : t.substring(0, Math.max(0, max - 3)) + "...";
    }

    private String safeStr(String s) {
        return s == null ? "" : s;
    }

    private void applyPayload(Review review, ReviewPayload payload) {
        Integer baseRating = payload.rating();
        review.setRating(baseRating);
        review.setTitle(normalizeTitle(payload.title()));
        review.setCleanlinessRating(resolveCriterion(payload.cleanlinessRating(), baseRating));
        review.setFacilitiesRating(resolveCriterion(payload.facilitiesRating(), baseRating));
        review.setLocationRating(resolveCriterion(payload.locationRating(), baseRating));
        review.setServiceRating(resolveCriterion(payload.serviceRating(), baseRating));
        review.setStaffRating(resolveCriterion(payload.staffRating(), baseRating));
        review.setComment(payload.comment().trim());
        List<String> safeImages = sanitizeImages(payload.images());
        review.setImagesJson(serializeImages(safeImages));
        review.setImages(safeImages);
    }

    private void validatePayload(ReviewPayload payload) {
        if (payload == null) {
            throw new IllegalArgumentException("Dữ liệu đánh giá không hợp lệ.");
        }
        validateScore(payload.rating(), "Điểm đánh giá phải từ 1 đến 5.");
        validateOptionalScore(payload.cleanlinessRating(), "Điểm Sạch sẽ phải từ 1 đến 5.");
        validateOptionalScore(payload.facilitiesRating(), "Điểm Tiện nghi phải từ 1 đến 5.");
        validateOptionalScore(payload.locationRating(), "Điểm Vị trí phải từ 1 đến 5.");
        validateOptionalScore(payload.serviceRating(), "Điểm Dịch vụ phải từ 1 đến 5.");
        validateOptionalScore(payload.staffRating(), "Điểm Nhân viên phải từ 1 đến 5.");

        if (payload.title() != null && payload.title().trim().length() > MAX_TITLE_LENGTH) {
            throw new IllegalArgumentException("Tiêu đề tối đa 180 ký tự.");
        }
        if (payload.comment() == null || payload.comment().trim().length() < 5 || payload.comment().trim().length() > 3000) {
            throw new IllegalArgumentException("Nhận xét cần từ 5 đến 3000 ký tự.");
        }
        if (payload.images() != null) {
            if (payload.images().size() > MAX_IMAGES) {
                throw new IllegalArgumentException("Tối đa 4 ảnh đính kèm cho mỗi đánh giá.");
            }
            for (String img : payload.images()) {
                if (img == null || img.isBlank()) {
                    continue;
                }
                String trimmed = img.trim();
                boolean validScheme = trimmed.startsWith("data:image/")
                        || trimmed.startsWith("https://")
                        || trimmed.startsWith("http://");
                if (!validScheme || trimmed.length() > MAX_IMAGE_LENGTH) {
                    throw new IllegalArgumentException("Ảnh đính kèm không hợp lệ hoặc vượt quá dung lượng cho phép.");
                }
            }
        }
    }

    private void validateScore(Integer score, String message) {
        if (score == null || score < 1 || score > 5) {
            throw new IllegalArgumentException(message);
        }
    }

    private void validateOptionalScore(Integer score, String message) {
        if (score != null && (score < 1 || score > 5)) {
            throw new IllegalArgumentException(message);
        }
    }

    private Integer resolveCriterion(Integer candidate, Integer fallback) {
        return candidate != null ? candidate : fallback;
    }

    private String normalizeTitle(String title) {
        if (title == null) {
            return null;
        }
        String trimmed = title.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private List<String> sanitizeImages(List<String> images) {
        if (images == null || images.isEmpty()) {
            return Collections.emptyList();
        }
        return images.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .limit(MAX_IMAGES)
                .toList();
    }

    private String serializeImages(List<String> images) {
        if (images == null || images.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(images);
        } catch (Exception ignored) {
            return null;
        }
    }

    private List<String> deserializeImages(String imagesJson) {
        if (imagesJson == null || imagesJson.isBlank()) {
            return Collections.emptyList();
        }
        try {
            List<String> parsed = objectMapper.readValue(imagesJson, STRING_LIST_TYPE);
            return parsed != null ? parsed : Collections.emptyList();
        } catch (Exception ignored) {
            return Collections.emptyList();
        }
    }

    private Review enrichOne(Review review) {
        return enrich(List.of(review)).get(0);
    }

    private List<Review> enrich(List<Review> list) {
        if (list == null || list.isEmpty()) {
            return list != null ? list : Collections.emptyList();
        }
        Set<Long> hotelIds = list.stream().map(Review::getHotelId).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Long> bookingIds = list.stream().map(Review::getBookingId).filter(Objects::nonNull).collect(Collectors.toSet());

        Map<Long, Hotel> hotelMap = hotelIds.isEmpty() ? Collections.emptyMap()
                : hotels.findAllById(hotelIds).stream().collect(Collectors.toMap(Hotel::getId, Function.identity()));
        Map<Long, Booking> bookingMap = bookingIds.isEmpty() ? Collections.emptyMap()
                : bookings.findAllById(bookingIds).stream().collect(Collectors.toMap(Booking::getId, Function.identity()));

        for (Review review : list) {
            Hotel hotel = hotelMap.get(review.getHotelId());
            if (hotel != null) {
                review.setHotelName(hotel.getName());
            }
            Booking booking = bookingMap.get(review.getBookingId());
            if (booking != null) {
                review.setBookingCode(booking.getBookingId());
                review.setRoomType(booking.getRoomType());
                if (review.getHotelName() == null) {
                    review.setHotelName(booking.getHotelName());
                }
            }
            review.setVerifiedStay(true);
            review.setImages(deserializeImages(review.getImagesJson()));
        }
        return list;
    }

    private Comparator<Review> buildComparator(String sort) {
        if ("highest".equalsIgnoreCase(sort)) {
            return Comparator.comparing(Review::getRating, Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(Review::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder()));
        }
        if ("lowest".equalsIgnoreCase(sort)) {
            return Comparator.comparing(Review::getRating, Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(Review::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder()));
        }
        return Comparator.comparing(Review::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder()));
    }

    private double averageCriterion(List<Review> list, Function<Review, Integer> extractor) {
        if (list.isEmpty()) {
            return 0.0;
        }
        double avg = list.stream()
                .mapToInt(r -> {
                    Integer val = extractor.apply(r);
                    return val != null ? val : r.getRating();
                })
                .average()
                .orElse(0.0);
        return roundOneDecimal(avg);
    }

    private Map<String, Object> criterionEntry(String key, String label, double score) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("key", key);
        entry.put("label", label);
        entry.put("score", score);
        return entry;
    }

    private String resolveRatingLabel(double average, int total) {
        if (total == 0) return "Chưa có đánh giá";
        if (average >= 4.5) return "Xuất sắc";
        if (average >= 4.0) return "Rất tốt";
        if (average >= 3.0) return "Hài lòng";
        if (average >= 2.0) return "Trung bình";
        return "Cần cải thiện";
    }

    private double roundOneDecimal(double val) {
        return Math.round(val * 10.0) / 10.0;
    }

    private void refreshRating(Long hotelId) {
        if (hotelId == null) return;
        List<Review> published = reviews.findByHotelIdAndStatus(hotelId, "PUBLISHED");
        hotels.findById(hotelId).ifPresent(hotel -> {
            hotel.setReviewsCount(published.size());
            hotel.setRating(published.isEmpty() ? 0.0
                    : roundOneDecimal(published.stream().mapToInt(Review::getRating).average().orElse(0.0)));
            hotels.save(hotel);
        });
    }

    private void broadcast(Long hotelId, Long reviewId, String action) {
        if (realtimeService != null) {
            realtimeService.broadcastReviewUpdate(hotelId, reviewId, action);
        }
    }
}
