package com.hotelbooking.service;

import com.hotelbooking.model.Booking;
import com.hotelbooking.model.Payment;
import com.hotelbooking.repository.BookingRepository;
import com.hotelbooking.repository.PaymentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final PaymentRepository paymentRepository;
    private final BookingRepository bookingRepository;
    private final PaymentNotificationService notificationService;
    private final Random random = new Random();

    public PaymentService(
            PaymentRepository paymentRepository,
            BookingRepository bookingRepository,
            Optional<PaymentNotificationService> notificationService) {
        this.paymentRepository = paymentRepository;
        this.bookingRepository = bookingRepository;
        this.notificationService = notificationService.orElse(null);
    }

    // FR-38 -> FR-41, FR-TECH-10: Xử lý giao dịch thanh toán an toàn
    @Transactional
    public Payment processPayment(String bookingId, String paymentMethod, Long amount, String cardOrBankInfo) {
        return processPayment(bookingId, paymentMethod, amount, cardOrBankInfo, null);
    }

    @Transactional
    public Payment processPayment(
            String bookingId,
            String paymentMethod,
            Long amount,
            String cardOrBankInfo,
            String idempotencyKey) {

        if (bookingId == null || bookingId.isBlank()) {
            throw new IllegalArgumentException("Mã đơn đặt phòng không được để trống.");
        }

        // 0. Idempotency check [FR-TECH-10]
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            Optional<Payment> existing = paymentRepository.findByIdempotencyKey(idempotencyKey.trim());
            if (existing.isPresent()) {
                return existing.get();
            }
        }

        Optional<Booking> bookingOpt = bookingRepository.findByBookingId(bookingId.trim());
        if (bookingOpt.isEmpty()) {
            throw new IllegalArgumentException("Không tìm thấy đơn đặt phòng với mã: " + bookingId);
        }

        Booking booking = bookingOpt.get();

        // 1. Không cho thanh toán đơn đã hủy hoặc đã thanh toán [FR-39]
        if (Booking.BookingStatus.CANCELLED.equalsIgnoreCase(booking.getStatus())) {
            throw new IllegalStateException("Không thể thanh toán cho đơn đặt phòng đã bị hủy.");
        }
        if ("PAID".equalsIgnoreCase(booking.getPaymentStatus())) {
            throw new IllegalStateException("Đơn đặt phòng này đã được thanh toán trước đó.");
        }

        // 2. Bắt buộc đối chiếu số tiền thanh toán với tổng tiền đã tính ở Server [FR-39]
        Long expectedAmount = booking.getTotalPrice();
        if (expectedAmount == null || expectedAmount < 0) {
            throw new IllegalStateException("Đơn đặt phòng chưa có tổng tiền hợp lệ.");
        }
        if (amount != null && !amount.equals(expectedAmount)) {
            throw new IllegalArgumentException("Số tiền thanh toán (" + amount
                    + ") không khớp với tổng tiền đơn đặt phòng (" + expectedAmount + ").");
        }
        long verifiedAmount = expectedAmount;

        String method = (paymentMethod != null && !paymentMethod.isBlank())
                ? paymentMethod.trim().toUpperCase()
                : "CASH_ON_ARRIVAL";

        // Sinh mã giao dịch duy nhất [FR-42]
        String txnId = "TXN-" + System.currentTimeMillis() + "-" + (1000 + random.nextInt(9000));

        boolean isCashOnArrival = "CASH_ON_ARRIVAL".equals(method);

        Payment payment = new Payment();
        payment.setTransactionId(txnId);
        payment.setBookingId(booking.getBookingId());
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            payment.setIdempotencyKey(idempotencyKey.trim());
        }
        payment.setAmount(verifiedAmount);
        payment.setPaymentMethod(method);
        payment.setStatus(isCashOnArrival ? "PENDING" : "SUCCESS");
        payment.setPaymentGateway(isCashOnArrival ? "HOTEL_FRONT_DESK" : "MOCK_GATEWAY_VN");
        payment.setNote(isCashOnArrival
                ? "Đăng ký thanh toán tại khách sạn khi nhận phòng"
                : "Thanh toán hoàn tất qua " + method);

        Payment saved = paymentRepository.save(payment);

        // Cập nhật trạng thái thanh toán trên Booking [FR-40, FR-41]
        booking.setPaymentMethod(method);
        if (!isCashOnArrival) {
            booking.setPaymentStatus("PAID");
        }
        bookingRepository.save(booking);

        // FR-92: Luu thong bao thanh toan vao PostgreSQL (khi thanh toán thành công)
        if (!isCashOnArrival) {
            if (notificationService != null) {
                notificationService.savePaymentSuccessNotification(
                        booking,
                        saved.getAmount()
                );

                log.info(
                        "FR-92: Saved payment notification for booking {}",
                        booking.getBookingId()
                );
            } else {
                log.warn(
                        "FR-92: Payment notification service is unavailable for {}",
                        booking.getBookingId()
                );
            }
        }
        return saved;
    }

    // FR-40: Nhân viên xác nhận thu tiền thanh toán tại khách sạn
    @Transactional
    public Payment collectPaymentAtHotel(String bookingId, String method, String note) {
        if (bookingId == null || bookingId.isBlank()) {
            throw new IllegalArgumentException("Mã đơn đặt phòng không được để trống.");
        }
        Booking booking = bookingRepository.findByBookingId(bookingId.trim())
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy đơn đặt phòng với mã: " + bookingId));

        if (Booking.BookingStatus.CANCELLED.equalsIgnoreCase(booking.getStatus())) {
            throw new IllegalStateException("Không thể thu tiền cho đơn đặt phòng đã bị hủy.");
        }
        if ("PAID".equalsIgnoreCase(booking.getPaymentStatus())) {
            throw new IllegalStateException("Đơn đặt phòng này đã được thanh toán.");
        }

        long verifiedAmount = booking.getTotalPrice() != null ? booking.getTotalPrice() : 0L;
        String effectiveMethod = (method != null && !method.isBlank()) ? method.trim().toUpperCase() : "CASH_ON_ARRIVAL";

        List<Payment> existingPayments = paymentRepository.findByBookingIdOrderByCreatedAtDesc(booking.getBookingId());
        Payment payment = existingPayments.stream()
                .filter(p -> "PENDING".equalsIgnoreCase(p.getStatus()))
                .findFirst()
                .orElse(null);

        if (payment == null) {
            payment = new Payment();
            payment.setTransactionId("TXN-" + System.currentTimeMillis() + "-" + (1000 + random.nextInt(9000)));
            payment.setBookingId(booking.getBookingId());
            payment.setAmount(verifiedAmount);
        }
        payment.setPaymentMethod(effectiveMethod);
        payment.setStatus("SUCCESS");
        payment.setPaymentGateway("HOTEL_FRONT_DESK");
        payment.setNote((note != null && !note.isBlank()) ? note.trim() : "Lễ tân đã xác nhận thu tiền tại khách sạn");

        Payment saved = paymentRepository.save(payment);

        booking.setPaymentMethod(effectiveMethod);
        booking.setPaymentStatus("PAID");
        bookingRepository.save(booking);

<<<<<<< Updated upstream
        // Kích hoạt thông báo thanh toán [FR-92]
        try {
            if (notificationService != null) {
                notificationService.buildPaymentSuccessNotification(bookingId, amount);
            }
        } catch (Exception e) {
            log.warn("Failed to generate payment notification: {}", e.getMessage());
        }

=======
        if (notificationService != null) {
            notificationService.savePaymentSuccessNotification(booking, saved.getAmount());
        }
>>>>>>> Stashed changes
        return saved;
    }

    // FR-42: Toàn bộ lịch sử thanh toán (Admin / Staff)
    public List<Payment> getAllPayments() {
        return paymentRepository.findAllByOrderByCreatedAtDesc();
    }

    // FR-42: Tra cứu lịch sử thanh toán theo đơn
    public List<Payment> getPaymentsByBookingId(String bookingId) {
        return paymentRepository.findByBookingIdOrderByCreatedAtDesc(bookingId);
    }

    // FR-43: Xử lý hoàn tiền khi hủy đơn hợp lệ
    @Transactional
    public Payment processRefund(String transactionId, String refundReason) {
        Optional<Payment> opt = paymentRepository.findByTransactionId(transactionId);
        if (opt.isEmpty()) {
            throw new IllegalArgumentException("Không tìm thấy giao dịch: " + transactionId);
        }

        Payment payment = opt.get();
        if ("REFUNDED".equalsIgnoreCase(payment.getStatus())) {
            throw new IllegalStateException("Giao dịch này đã được hoàn tiền trước đó.");
        }
        if (!"SUCCESS".equalsIgnoreCase(payment.getStatus())) {
            throw new IllegalStateException("Chỉ có thể hoàn tiền cho giao dịch đã thanh toán thành công (SUCCESS).");
        }

        payment.setStatus("REFUNDED");
        payment.setRefundedAt(LocalDateTime.now());
        payment.setNote("Đã hoàn tiền: " + (refundReason != null ? refundReason : "Khách hàng hủy đơn"));

        Payment saved = paymentRepository.save(payment);

        // Cập nhật booking
        bookingRepository.findByBookingId(payment.getBookingId()).ifPresent(b -> {
            b.setPaymentStatus("REFUNDED");
            bookingRepository.save(b);
        });

        return saved;
    }

    // FR-44: Xuất biên lai thanh toán điện tử
    public Map<String, Object> generateReceipt(String transactionId) {
        Optional<Payment> opt = paymentRepository.findByTransactionId(transactionId);
        if (opt.isEmpty()) {
            throw new IllegalArgumentException("Không tìm thấy giao dịch: " + transactionId);
        }

        Payment payment = opt.get();
        Booking booking = bookingRepository.findByBookingId(payment.getBookingId()).orElse(null);

        Map<String, Object> receipt = new HashMap<>();
        receipt.put("receiptNumber", "REC-" + payment.getTransactionId());
        receipt.put("transactionId", payment.getTransactionId());
        receipt.put("bookingId", payment.getBookingId());
        receipt.put("amount", payment.getAmount());
        receipt.put("paymentMethod", payment.getPaymentMethod());
        receipt.put("status", payment.getStatus());
        receipt.put("paidAt", payment.getCreatedAt());
        if (booking != null) {
            receipt.put("guestName", booking.getGuestName());
            receipt.put("guestEmail", booking.getGuestEmail());
            receipt.put("hotelName", booking.getHotelName());
            receipt.put("roomType", booking.getRoomType());
            receipt.put("checkIn", booking.getCheckIn());
            receipt.put("checkOut", booking.getCheckOut());
        }

        return receipt;
    }
}

