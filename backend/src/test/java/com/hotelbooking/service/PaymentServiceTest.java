package com.hotelbooking.service;

import com.hotelbooking.model.Booking;
import com.hotelbooking.model.Payment;
import com.hotelbooking.repository.BookingRepository;
import com.hotelbooking.repository.PaymentRepository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PaymentServiceTest {

    private PaymentRepository paymentRepository;
    private BookingRepository bookingRepository;
    private PaymentNotificationService notificationService;
    private PaymentService paymentService;
    private EntityManager entityManager;

    @BeforeEach
    void setUp() {

        paymentRepository = mock(PaymentRepository.class);
        bookingRepository = mock(BookingRepository.class);
        notificationService = mock(PaymentNotificationService.class);
        entityManager = mock(EntityManager.class);

        paymentService = new PaymentService(
                paymentRepository,
                bookingRepository,
                Optional.of(notificationService)
        );

        ReflectionTestUtils.setField(
                paymentService,
                "entityManager",
                entityManager
        );

        when(paymentRepository.save(any(Payment.class)))
                .thenAnswer(invocation ->
                        invocation.getArgument(0));

        when(bookingRepository.findByBookingId("HB-123456"))
                .thenAnswer(invocation ->
                        Optional.of(createBooking()));
    }

    // FR-92: Luu thong bao khi thanh toan thanh cong
    @Test
    void shouldSaveNotificationAfterSuccessfulPayment() {

        Booking booking = createBooking();

        when(bookingRepository.findByBookingId("HB-123456"))
                .thenReturn(Optional.of(booking));

        Payment result = paymentService.processPayment(
                "HB-123456",
                "BANK_TRANSFER",
                1500000L,
                "TEST"
        );

        assertNotNull(result);
        assertEquals("SUCCESS", result.getStatus());
        assertEquals(1500000L, result.getAmount());
        assertEquals("PAID", booking.getPaymentStatus());

        verify(entityManager).refresh(
                same(booking),
                eq(LockModeType.PESSIMISTIC_WRITE)
        );

        verify(paymentRepository, times(1))
                .save(any(Payment.class));

        verify(bookingRepository, times(1))
                .save(same(booking));

        verify(notificationService, times(1))
                .savePaymentSuccessNotification(
                        same(booking),
                        eq(1500000L)
                );
    }

    // FR-92: Su dung tong tien booking khi amount null
    @Test
    void shouldUseBookingTotalForPaymentNotification() {

        Booking booking = createBooking();

        when(bookingRepository.findByBookingId("HB-123456"))
                .thenReturn(Optional.of(booking));

        Payment result = paymentService.processPayment(
                "HB-123456",
                "BANK_TRANSFER",
                null,
                "TEST"
        );

        assertNotNull(result);
        assertEquals(1500000L, result.getAmount());

        verify(notificationService, times(1))
                .savePaymentSuccessNotification(
                        same(booking),
                        eq(1500000L)
                );
    }

    // FR-92: Khong thong bao neu booking khong ton tai
    @Test
    void shouldNotNotifyWhenBookingDoesNotExist() {

        when(bookingRepository.findByBookingId("HB-UNKNOWN"))
                .thenReturn(Optional.empty());

        assertThrows(
                IllegalArgumentException.class,
                () -> paymentService.processPayment(
                        "HB-UNKNOWN",
                        "BANK_TRANSFER",
                        1500000L,
                        "TEST"
                )
        );

        verify(paymentRepository, never())
                .save(any(Payment.class));

        verify(notificationService, never())
                .savePaymentSuccessNotification(
                        any(Booking.class),
                        anyLong()
                );

        verifyNoInteractions(entityManager);
    }

    // FR-92: Khong tao giao dich va thong bao trung
    @Test
    void shouldReturnExistingPaymentWithoutDuplicateNotification() {

        Payment existing =
                existingPayment("HB-123456", "KEY-001");

        when(paymentRepository.findByIdempotencyKey("KEY-001"))
                .thenReturn(Optional.of(existing));

        Payment result = paymentService.processPayment(
                "HB-123456",
                "BANK_TRANSFER",
                1500000L,
                "TEST",
                "KEY-001"
        );

        assertSame(existing, result);

        // Kiem tra booking duoc khoa truoc khi tra cuu Key
        var order = inOrder(entityManager, paymentRepository);

        order.verify(entityManager).refresh(
                any(Booking.class),
                eq(LockModeType.PESSIMISTIC_WRITE)
        );

        order.verify(paymentRepository)
                .findByIdempotencyKey("KEY-001");

        verify(paymentRepository, never())
                .save(any(Payment.class));

        verifyNoInteractions(notificationService);
    }

    // FR-92: Khong tai su dung Key cho booking khac
    @Test
    void shouldRejectIdempotencyKeyForDifferentBooking() {

        when(paymentRepository.findByIdempotencyKey("KEY-002"))
                .thenReturn(Optional.of(
                        existingPayment("HB-OTHER", "KEY-002")
                ));

        assertThrows(
                IllegalStateException.class,
                () -> paymentService.processPayment(
                        "HB-123456",
                        "BANK_TRANSFER",
                        1500000L,
                        "TEST",
                        "KEY-002"
                )
        );

        verify(paymentRepository, never())
                .save(any(Payment.class));

        verifyNoInteractions(notificationService);
    }

    // FR-92: Tu choi Key co so tien khong khop
    @Test
    void shouldRejectIdempotencyKeyWithDifferentAmount() {

        when(paymentRepository.findByIdempotencyKey("KEY-003"))
                .thenReturn(Optional.of(
                        existingPayment("HB-123456", "KEY-003")
                ));

        assertThrows(
                IllegalStateException.class,
                () -> paymentService.processPayment(
                        "HB-123456",
                        "BANK_TRANSFER",
                        1000000L,
                        "TEST",
                        "KEY-003"
                )
        );

        verify(paymentRepository, never())
                .save(any(Payment.class));

        verifyNoInteractions(notificationService);
    }

    // FR-92: Tu choi Key co phuong thuc khong khop
    @Test
    void shouldRejectIdempotencyKeyWithDifferentMethod() {

        when(paymentRepository.findByIdempotencyKey("KEY-004"))
                .thenReturn(Optional.of(
                        existingPayment("HB-123456", "KEY-004")
                ));

        assertThrows(
                IllegalStateException.class,
                () -> paymentService.processPayment(
                        "HB-123456",
                        "VNPAY",
                        1500000L,
                        "TEST",
                        "KEY-004"
                )
        );

        verify(paymentRepository, never())
                .save(any(Payment.class));

        verifyNoInteractions(notificationService);
    }

    // Tao giao dich mau
    private Payment existingPayment(
            String bookingId,
            String key) {

        Payment payment = new Payment();

        payment.setBookingId(bookingId);
        payment.setAmount(1500000L);
        payment.setPaymentMethod("BANK_TRANSFER");
        payment.setStatus("SUCCESS");
        payment.setIdempotencyKey(key);

        return payment;
    }

    // Tao booking mau
    private Booking createBooking() {

        Booking booking = new Booking();

        booking.setBookingId("HB-123456");
        booking.setUserId(10L);
        booking.setGuestEmail("customer@example.com");
        booking.setTotalPrice(1500000L);

        return booking;
    }
}