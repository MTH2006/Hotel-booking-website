package com.hotelbooking.service;

import com.hotelbooking.model.Booking;
import com.hotelbooking.model.Hotel;
import com.hotelbooking.model.Room;
import com.hotelbooking.repository.BookingRepository;
import com.hotelbooking.repository.HotelRepository;
import com.hotelbooking.repository.RoomRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Random;
import java.util.Set;

@Service
public class BookingService {

    private static final Logger log = LoggerFactory.getLogger(BookingService.class);

    private final BookingRepository bookingRepository;
    private final HotelRepository hotelRepository;
    private final RoomRepository roomRepository;
    private final BookingNotificationService notificationService;
    private final BookingChangeNotificationService changeNotificationService;
    private final Random random = new Random();

    // Optional để không phá các constructor đang dùng trong unit test
    @Autowired(required = false)
    private PromotionService promotionService;

    // FR-93: Luu thong bao thay doi va huy dat phong
    @Autowired(required = false)
    private BookingChangeNotificationPersistenceService bookingChangePersistenceService;

    @Autowired(required = false)
    private BookingConfirmationNotificationPersistenceService bookingConfirmationPersistenceService;
    @Autowired
    public BookingService(
            BookingRepository bookingRepository,
            HotelRepository hotelRepository,
            RoomRepository roomRepository,
            Optional<BookingNotificationService> notificationService,
            Optional<BookingChangeNotificationService> changeNotificationService) {
        this.bookingRepository = bookingRepository;
        this.hotelRepository = hotelRepository;
        this.roomRepository = roomRepository;
        this.notificationService = notificationService.orElse(null);
        this.changeNotificationService = changeNotificationService.orElse(null);
    }

    // FR-20, FR-23, FR-24, FR-25, FR-28, FR-TECH-05, FR-TECH-10
    @Transactional
    public Booking createBooking(Booking booking) {
        if (booking == null) {
            throw new IllegalArgumentException("Thông tin đặt phòng không được để trống.");
        }

        // 0. Idempotency check [FR-TECH-10]
        if (booking.getIdempotencyKey() != null && !booking.getIdempotencyKey().isBlank()) {
            String key = booking.getIdempotencyKey().trim();
            booking.setIdempotencyKey(key);
            Optional<Booking> existing = bookingRepository.findByIdempotencyKey(key);
            if (existing.isPresent()) {
                return existing.get();
            }
        } else {
            booking.setIdempotencyKey(null);
        }

        // 1. Kiểm tra ngày nhận & trả phòng và số lượng phòng [FR-20, FR-23]
        if (booking.getCheckIn() == null || booking.getCheckOut() == null) {
            throw new IllegalArgumentException("Ngày nhận phòng và ngày trả phòng không được để trống.");
        }
        if (!booking.getCheckOut().isAfter(booking.getCheckIn())) {
            throw new IllegalArgumentException("Ngày trả phòng phải sau ngày nhận phòng.");
        }
        if (booking.getCheckIn().isBefore(LocalDate.now())) {
            throw new IllegalArgumentException("Ngày nhận phòng không thể ở quá khứ.");
        }
        if (booking.getRoomCount() != null && booking.getRoomCount() <= 0) {
            throw new IllegalArgumentException("Số lượng phòng phải lớn hơn 0.");
        }
        int roomCount = (booking.getRoomCount() != null) ? booking.getRoomCount() : 1;
        booking.setRoomCount(roomCount);

        // 2. Xác thực khách sạn tồn tại và đang hoạt động [FR-23, FR-62]
        if (booking.getHotelId() != null) {
            Optional<Hotel> hotelOpt = hotelRepository.findById(booking.getHotelId());
            if (hotelOpt.isPresent()) {
                Hotel hotel = hotelOpt.get();
                if (Boolean.FALSE.equals(hotel.getActive())) {
                    throw new IllegalStateException("Khách sạn này hiện đang ngừng kinh doanh.");
                }
                booking.setHotelName(hotel.getName());
            }
        }

        // 3. Khóa bi quan dòng Room để chống Race Condition khi đặt đồng thời [FR-28,
        // FR-TECH-05]
        Room room = null;
        if (booking.getRoomId() != null) {
            room = roomRepository.findByIdForUpdate(booking.getRoomId())
                    .or(() -> roomRepository.findById(booking.getRoomId()))
                    .orElse(null);
        }
        if (room == null && booking.getHotelId() != null && booking.getRoomType() != null) {
            room = roomRepository.findByHotelIdAndRoomTypeForUpdate(booking.getHotelId(), booking.getRoomType())
                    .or(() -> roomRepository.findByHotelIdAndRoomType(booking.getHotelId(), booking.getRoomType()))
                    .orElse(null);
        }

        int adults = booking.getAdults() != null ? booking.getAdults() : 2;
        int children = booking.getChildren() != null ? booking.getChildren() : 0;
        int guestsCount = adults + children;

        if (room != null) {
            if (Boolean.FALSE.equals(room.getIsActive())) {
                throw new IllegalStateException("Hạng phòng này hiện đã ngừng cung cấp.");
            }
            if ("MAINTENANCE".equalsIgnoreCase(room.getStatus())) {
                throw new IllegalStateException("Hạng phòng này hiện đang bảo trì.");
            }
            booking.setRoom(room);
            int maxGuests = (room.getCapacity() != null ? room.getCapacity() : 2) * roomCount;
            if (guestsCount > maxGuests) {
                throw new IllegalArgumentException("Số lượng khách (" + guestsCount
                        + ") vượt quá sức chứa tối đa của " + roomCount + " phòng (" + maxGuests + " người).");
            }
        }

        // 4. Kiểm tra phòng khả dụng theo số lượng phòng & chống overbooking [FR-20,
        // FR-28]
        int maxAvailableRooms = (room != null && room.getTotalRooms() != null) ? room.getTotalRooms() : 10;

        long overlappingCount = 0;
        if (booking.getHotelId() != null && booking.getRoomType() != null) {
            overlappingCount = bookingRepository.countOverlappingBookings(
                    booking.getHotelId(),
                    booking.getRoomType(),
                    booking.getCheckIn(),
                    booking.getCheckOut());
        }

        if (overlappingCount + roomCount > maxAvailableRooms) {
            throw new IllegalStateException(
                    "Hạng phòng '" + (booking.getRoomType() != null ? booking.getRoomType() : "đã chọn")
                            + "' không đủ " + roomCount + " phòng trống trong khoảng thời gian đã chọn!");
        }

        // 5. LUÔN tính tổng chi phí ở Backend (tuyệt đối không tin
        // totalPrice/discountAmount từ client) [FR-24]
        long nights = ChronoUnit.DAYS.between(booking.getCheckIn(), booking.getCheckOut());
        if (nights <= 0) {
            nights = 1;
        }

        long pricePerNight = (room != null && room.getPricePerNight() != null) ? room.getPricePerNight() : 1500000L;
        long addonsFee = calculateServerAddonsFee(booking.getAddonsJson(), Math.max(1, guestsCount));
        booking.setAddonsFee(addonsFee);

        long baseAmount = (pricePerNight * nights * roomCount) + addonsFee;
        long discount = 0L;

        // 5b. Kiểm tra lại mã khuyến mãi ở phía server & tăng lượt sử dụng nguyên tử
        // [FR-25, FR-53, FR-54]
        String promoCode = booking.getPromotionCode();
        if (promotionService != null && promoCode != null && !promoCode.isBlank()) {
            Map<String, Object> promoResult = promotionService.applyPromotion(promoCode, baseAmount);
            if (!Boolean.TRUE.equals(promoResult.get("valid"))) {
                throw new IllegalArgumentException(String.valueOf(promoResult.get("message")));
            }
            discount = ((Number) promoResult.get("discountAmount")).longValue();
            booking.setPromotionCode(String.valueOf(promoResult.get("code")));
            promotionService.incrementUsedCount(booking.getPromotionCode());
        } else {
            booking.setPromotionCode(null);
        }

        booking.setDiscountAmount(discount);
        booking.setTotalPrice(Math.max(0L, baseAmount - discount));

        // 6. Sinh mã đặt phòng duy nhất & chuẩn hóa trạng thái ban đầu [FR-27]
        if (booking.getBookingId() == null || booking.getBookingId().isBlank()) {
            String bId = "HB-" + (100000 + random.nextInt(900000));
            while (bookingRepository.findByBookingId(bId).isPresent()) {
                bId = "HB-" + (100000 + random.nextInt(900000));
            }
            booking.setBookingId(bId);
        }

        booking.setStatus(Booking.BookingStatus.CONFIRMED);
        if (booking.getPaymentMethod() == null || booking.getPaymentMethod().isBlank()) {
            booking.setPaymentMethod("CASH_ON_ARRIVAL");
        }
        booking.setPaymentStatus("UNPAID");

        // 7. Lưu vào PostgreSQL
        Booking saved = bookingRepository.save(booking);
        log.info("Booking created successfully: ID={}, Code={}, Rooms={}, Total={}",
                saved.getId(), saved.getBookingId(), saved.getRoomCount(), saved.getTotalPrice());

        // 8. FR-91: Luu thong bao khi dat phong thanh cong
        if (bookingConfirmationPersistenceService != null) {
            bookingConfirmationPersistenceService
                    .saveBookingConfirmationNotification(saved);
            log.info(
                    "FR-91: Saved booking confirmation notification for {}",
                    saved.getBookingId()
            );
        } else {
            log.warn(
                    "FR-91: Notification persistence service is unavailable for {}",
                    saved.getBookingId()
            );
        }
        return saved;
    }

    private long calculateServerAddonsFee(String addonsJson, int guestsCount) {
        if (addonsJson == null || addonsJson.isBlank()) {
            return 0L;
        }
        String normalized = addonsJson.toUpperCase();
        long fee = 0L;
        if (normalized.contains("BUFFET"))
            fee += 350_000L * guestsCount;
        if (normalized.contains("PICKUP") || normalized.contains("AIRPORT"))
            fee += 650_000L;
        if (normalized.contains("SPA"))
            fee += 950_000L;
        if (normalized.contains("LAUNDRY"))
            fee += 120_000L;
        return fee;
    }

    public List<Booking> getAllBookings() {
        return bookingRepository.findAllByOrderByCreatedAtDesc();
    }

    public Booking getBookingById(Long id) {
        return bookingRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Không tìm thấy đơn đặt phòng với ID: " + id));
    }

    public Booking getBookingById(String bookingId) {
        return bookingRepository.findByBookingId(bookingId).orElse(null);
    }

    public List<Booking> getBookingsByUserId(Long userId) {
        return bookingRepository.findByUserIdAndHiddenFromUserFalseOrderByCreatedAtDesc(userId);
    }

    @Transactional
    public boolean hideCancelledBookingForUser(String bookingId, Long userId) {
        Optional<Booking> found = bookingRepository.findByBookingId(bookingId);
        if (found.isEmpty())
            return false;

        Booking booking = found.get();
        if (!userId.equals(booking.getUserId())
                || !Booking.BookingStatus.CANCELLED.equals(booking.getStatus())) {
            return false;
        }

        booking.setHiddenFromUser(true);
        bookingRepository.save(booking);
        return true;
    }

    @Transactional
    public boolean cancelBooking(String bookingId) {
        return cancelBooking(bookingId, null);
    }

    // FR-34 & FR-76: Hủy đơn đặt phòng kèm kiểm tra trạng thái hợp lệ và lưu lý do
    // hủy
    @Transactional
    public boolean cancelBooking(String bookingId, String reason) {
        Optional<Booking> opt = bookingRepository.findByBookingId(bookingId);
        if (opt.isPresent()) {
            Booking b = opt.get();
            validateCancellationEligibility(b);
            b.setStatus(Booking.BookingStatus.CANCELLED);
            if (reason != null && !reason.isBlank()) {
                b.setCancellationReason(reason.trim());
            }
            bookingRepository.save(b);

            // FR-93: Luu thong bao huy don dat phong
            if (bookingChangePersistenceService != null) {
                bookingChangePersistenceService
                        .saveBookingCancellationNotification(b);

                log.info(
                        "FR-93: Saved cancellation notification for {}",
                        b.getBookingId());
            }
            return true;
        }
        return false;
    }

    @Transactional
    public Booking cancelBooking(Long id) {
        return cancelBooking(id, null);
    }

    @Transactional
    public Booking cancelBooking(Long id, String reason) {
        Booking booking = getBookingById(id);
        validateCancellationEligibility(booking);
        booking.setStatus(Booking.BookingStatus.CANCELLED);
        if (reason != null && !reason.isBlank()) {
            booking.setCancellationReason(reason.trim());
        }
        Booking saved = bookingRepository.save(booking);

        // FR-93: Luu thong bao huy don theo ID
        if (bookingChangePersistenceService != null) {
            bookingChangePersistenceService
                    .saveBookingCancellationNotification(saved);

            log.info(
                    "FR-93: Saved cancellation notification for {}",
                    saved.getBookingId());
        }
        return saved;
    }

    // FR-35 & FR-93: Yêu cầu thay đổi thông tin đặt phòng (ngày ở, loại phòng, số
    // phòng, dịch vụ)
    @Transactional
    public Booking modifyBooking(
            String bookingId,
            LocalDate newCheckIn,
            LocalDate newCheckOut,
            String newRoomType,
            Integer newRoomCount,
            String newAddonsJson,
            String newGuestNotes) {

        Booking booking = getBookingById(bookingId);
        if (booking == null) {
            throw new NoSuchElementException("Không tìm thấy đơn đặt phòng: " + bookingId);
        }

        if (!Booking.BookingStatus.PENDING.equalsIgnoreCase(booking.getStatus())
                && !Booking.BookingStatus.CONFIRMED.equalsIgnoreCase(booking.getStatus())) {
            throw new IllegalStateException("Chỉ có thể thay đổi đơn đặt phòng ở trạng thái PENDING hoặc CONFIRMED.");
        }

        Booking before = new Booking();
        before.setBookingId(booking.getBookingId());
        before.setStatus(booking.getStatus());
        before.setCheckIn(booking.getCheckIn());
        before.setCheckOut(booking.getCheckOut());
        before.setRoomType(booking.getRoomType());
        before.setTotalPrice(booking.getTotalPrice());
        before.setRoomCount(booking.getRoomCount());
        before.setAddonsJson(booking.getAddonsJson());
        before.setAddonsFee(booking.getAddonsFee());
        before.setSpecialRequests(booking.getSpecialRequests());
        before.setPromotionCode(booking.getPromotionCode());
        before.setDiscountAmount(booking.getDiscountAmount());


        LocalDate targetCheckIn = newCheckIn != null ? newCheckIn : booking.getCheckIn();
        LocalDate targetCheckOut = newCheckOut != null ? newCheckOut : booking.getCheckOut();
        if (targetCheckIn == null || targetCheckOut == null || !targetCheckOut.isAfter(targetCheckIn)) {
            throw new IllegalArgumentException("Ngày trả phòng phải sau ngày nhận phòng.");
        }
        if (targetCheckIn.isBefore(LocalDate.now())) {
            throw new IllegalArgumentException("Ngày nhận phòng mới không thể ở quá khứ.");
        }

        String targetRoomType = (newRoomType != null && !newRoomType.isBlank())
                ? newRoomType.trim()
                : booking.getRoomType();
        int targetRoomCount = newRoomCount != null ? newRoomCount
                : (booking.getRoomCount() != null ? booking.getRoomCount() : 1);
        if (targetRoomCount <= 0) {
            throw new IllegalArgumentException("Số lượng phòng phải lớn hơn 0.");
        }

        int guestsCount = (booking.getAdults() != null ? booking.getAdults() : 2)
                + (booking.getChildren() != null ? booking.getChildren() : 0);

        Room room = null;
        if (booking.getHotelId() != null && targetRoomType != null) {
            room = roomRepository.findByHotelIdAndRoomTypeForUpdate(booking.getHotelId(), targetRoomType)
                    .or(() -> roomRepository.findByHotelIdAndRoomType(booking.getHotelId(), targetRoomType))
                    .orElse(null);
        }
        if (room == null && booking.getRoomId() != null) {
            room = roomRepository.findByIdForUpdate(booking.getRoomId())
                    .or(() -> roomRepository.findById(booking.getRoomId()))
                    .orElse(null);
        }

        if (room != null) {
            if (Boolean.FALSE.equals(room.getIsActive())) {
                throw new IllegalStateException("Hạng phòng này hiện đã ngừng cung cấp.");
            }
            if ("MAINTENANCE".equalsIgnoreCase(room.getStatus())) {
                throw new IllegalStateException("Hạng phòng này hiện đang bảo trì.");
            }
            int maxGuests = (room.getCapacity() != null ? room.getCapacity() : 2) * targetRoomCount;
            if (guestsCount > maxGuests) {
                throw new IllegalArgumentException("Số lượng khách (" + guestsCount
                        + ") vượt quá sức chứa tối đa của " + targetRoomCount + " phòng (" + maxGuests + " người).");
            }
            booking.setRoom(room);
        }

        int maxAvailableRooms = (room != null && room.getTotalRooms() != null) ? room.getTotalRooms() : 10;
        if (booking.getHotelId() != null && targetRoomType != null) {
            long overlappingOther = bookingRepository.countOverlappingBookingsExcluding(
                    booking.getHotelId(),
                    targetRoomType,
                    booking.getBookingId(),
                    targetCheckIn,
                    targetCheckOut);
            if (overlappingOther + targetRoomCount > maxAvailableRooms) {
                throw new IllegalStateException("Hạng phòng '" + targetRoomType
                        + "' không đủ " + targetRoomCount + " phòng trống cho lịch mới.");
            }
        }

        long nights = Math.max(1L, ChronoUnit.DAYS.between(targetCheckIn, targetCheckOut));
        long pricePerNight = (room != null && room.getPricePerNight() != null) ? room.getPricePerNight() : 1500000L;
        String effectiveAddons = newAddonsJson != null ? newAddonsJson : booking.getAddonsJson();
        long addonsFee = calculateServerAddonsFee(effectiveAddons, Math.max(1, guestsCount));
        long baseAmount = (pricePerNight * nights * targetRoomCount) + addonsFee;

        long discount = 0L;
        if (promotionService != null && booking.getPromotionCode() != null && !booking.getPromotionCode().isBlank()) {
            Map<String, Object> promoResult = promotionService.applyPromotion(booking.getPromotionCode(), baseAmount);
            if (Boolean.TRUE.equals(promoResult.get("valid"))) {
                discount = ((Number) promoResult.get("discountAmount")).longValue();
            } else {
                booking.setPromotionCode(null);
            }
        }

        booking.setCheckIn(targetCheckIn);
        booking.setCheckOut(targetCheckOut);
        booking.setRoomType(targetRoomType);
        booking.setRoomCount(targetRoomCount);
        booking.setAddonsJson(effectiveAddons);
        booking.setAddonsFee(addonsFee);
        booking.setDiscountAmount(discount);
        booking.setTotalPrice(Math.max(0L, baseAmount - discount));
        if (newGuestNotes != null) {
            booking.setSpecialRequests(newGuestNotes.trim());
        }

        Booking saved = bookingRepository.save(booking);

        // FR-93: Chi luu thong bao khi co thay doi
        if (bookingChangePersistenceService != null) {
            bookingChangePersistenceService
                    .saveBookingUpdateIfChanged(before, saved);
        }
        return saved;

    }

    private void validateCancellationEligibility(Booking booking) {
        if (Booking.BookingStatus.CANCELLED.equals(booking.getStatus())) {
            throw new IllegalStateException("Đơn đặt phòng này đã bị hủy trước đó.");
        }
        if (Booking.BookingStatus.COMPLETED.equals(booking.getStatus())) {
            throw new IllegalStateException("Đơn đã hoàn tất lưu trú không thể hủy.");
        }
        if (Booking.BookingStatus.CHECKED_IN.equals(booking.getStatus())) {
            throw new IllegalStateException(
                    "Khách đã nhận phòng (CHECKED_IN), vui lòng liên hệ lễ tân làm thủ tục trả phòng.");
        }
    }

    @Transactional
    public boolean completeBooking(String bookingId) {
        Optional<Booking> opt = bookingRepository.findByBookingId(bookingId);
        if (opt.isEmpty())
            return false;
        Booking booking = opt.get();
        if (!Booking.BookingStatus.CONFIRMED.equals(booking.getStatus())
                && !Booking.BookingStatus.CHECKED_IN.equals(booking.getStatus())) {
            return false;
        }
        booking.setStatus(Booking.BookingStatus.COMPLETED);
        bookingRepository.save(booking);
        return true;
    }

    // FR-93: Cap nhat trang thai va luu thong bao
    @Transactional
    public Booking updateStatus(Long id, String newStatus, String reason) {

        Booking booking = getBookingById(id);

        // Luu trang thai cu truoc khi thay doi
        Booking before = new Booking();
        before.setBookingId(booking.getBookingId());
        before.setStatus(booking.getStatus());
        before.setCheckIn(booking.getCheckIn());
        before.setCheckOut(booking.getCheckOut());
        before.setRoomType(booking.getRoomType());
        before.setTotalPrice(booking.getTotalPrice());
        before.setRoomCount(booking.getRoomCount());
        before.setAddonsJson(booking.getAddonsJson());
        before.setAddonsFee(booking.getAddonsFee());
        before.setSpecialRequests(booking.getSpecialRequests());
        before.setPromotionCode(booking.getPromotionCode());
        before.setDiscountAmount(booking.getDiscountAmount());


        // Cap nhat trang thai moi
        validateTransition(booking.getStatus(), newStatus);
        booking.setStatus(newStatus);

        if (reason != null && !reason.isBlank()) {
            booking.setCancellationReason(reason);
        }
        Booking saved = bookingRepository.save(booking);

        // Chi tao thong bao khi trang thai thay doi
        if (bookingChangePersistenceService != null
                && !java.util.Objects.equals(
                        before.getStatus(),
                        saved.getStatus())) {

            if ("CANCELLED".equalsIgnoreCase(saved.getStatus())) {
                bookingChangePersistenceService
                        .saveBookingCancellationNotification(saved);
            } else {
                bookingChangePersistenceService
                        .saveBookingUpdateNotification(before, saved);
            }

            log.info(
                    "FR-93: Saved status change notification for {}",
                    saved.getBookingId());
        }

        return saved;
    }

    // FR-93: Cap nhat trang thai theo bookingId va luu thong bao
    @Transactional
    public Booking updateStatusByBookingId(
            String bookingId,
            String newStatus,
            String reason) {

        Booking booking = getBookingById(bookingId);

        if (booking == null) {
            throw new RuntimeException("Không tìm thấy đơn đặt phòng: " + bookingId);
        }

        Booking before = new Booking();
        before.setBookingId(booking.getBookingId());
        before.setStatus(booking.getStatus());
        before.setCheckIn(booking.getCheckIn());
        before.setCheckOut(booking.getCheckOut());
        before.setRoomType(booking.getRoomType());
        before.setTotalPrice(booking.getTotalPrice());
        before.setRoomCount(booking.getRoomCount());
        before.setAddonsJson(booking.getAddonsJson());
        before.setAddonsFee(booking.getAddonsFee());
        before.setSpecialRequests(booking.getSpecialRequests());
        before.setPromotionCode(booking.getPromotionCode());
        before.setDiscountAmount(booking.getDiscountAmount());


        validateTransition(booking.getStatus(), newStatus);
        booking.setStatus(newStatus);

        if (reason != null && !reason.isBlank()) {
            booking.setCancellationReason(reason);
        }

        Booking saved = bookingRepository.save(booking);

        if (bookingChangePersistenceService != null
                && !java.util.Objects.equals(
                        before.getStatus(),
                        saved.getStatus())) {

            if ("CANCELLED".equalsIgnoreCase(saved.getStatus())) {
                bookingChangePersistenceService
                        .saveBookingCancellationNotification(saved);
            } else {
                bookingChangePersistenceService
                        .saveBookingUpdateNotification(before, saved);
            }

            log.info(
                    "FR-93: Saved status change notification for {}",
                    saved.getBookingId());
        }

        return saved;
    }

    public List<Booking> searchStaffBookings(String keyword, Long hotelId, String status) {
        return searchStaffBookings(keyword, hotelId, status, null, null);
    }

    public List<Booking> searchStaffBookings(String keyword, Long hotelId, String status,
                                             LocalDate fromDate, LocalDate toDate) {
        if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) {
            throw new IllegalArgumentException("Ngày bắt đầu không được sau ngày kết thúc.");
        }
        return bookingRepository.searchStaffBookings(keyword, hotelId, status, fromDate, toDate);
    }
    private void validateTransition(
        String currentStatus, String newStatus) {

    if (currentStatus == null || newStatus == null) {
        return;
    }

    if (Booking.BookingStatus.COMPLETED.equals(currentStatus)
            && !Booking.BookingStatus.COMPLETED.equals(newStatus)) {
        throw new IllegalStateException(
                "Đơn đã hoàn tất không thể chuyển sang trạng thái khác.");
    }

    if (Booking.BookingStatus.CANCELLED.equals(currentStatus)
            && !Booking.BookingStatus.CANCELLED.equals(newStatus)) {
        throw new IllegalStateException(
                "Đơn đã hủy không thể khôi phục trực tiếp.");
    }

    if (Booking.BookingStatus.CHECKED_IN.equals(currentStatus)
            && Booking.BookingStatus.PENDING.equals(newStatus)) {
        throw new IllegalStateException(
                "Đơn đã nhận phòng không thể quay về PENDING.");
    }
}
}
