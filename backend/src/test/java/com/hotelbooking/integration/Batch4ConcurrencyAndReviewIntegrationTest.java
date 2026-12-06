package com.hotelbooking.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hotelbooking.model.*;
import com.hotelbooking.repository.*;
import com.hotelbooking.security.AuthTokenService;
import com.hotelbooking.security.PasswordService;
import com.hotelbooking.service.BookingService;
import com.hotelbooking.service.EmailVerificationService;
import com.hotelbooking.service.PaymentService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Batch4ConcurrencyAndReviewIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private BookingService bookingService;
    @Autowired private PaymentService paymentService;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private HotelRepository hotelRepository;
    @Autowired private RoomRepository roomRepository;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private ReviewRepository reviewRepository;
    @Autowired private CustomerNotificationRepository notificationRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private AuthTokenService tokenService;
    @Autowired private EmailVerificationOtpRepository emailOtpRepository;
    @Autowired private EmailVerificationService emailVerificationService;

    private User customer;
    private User admin;
    private Hotel hotel;
    private Room room;
    private String tokenCustomer;
    private String tokenAdmin;

    private final List<Long> createdBookingIds = new ArrayList<>();
    private final List<Long> createdReviewIds = new ArrayList<>();
    private final List<Long> createdHotelIds = new ArrayList<>();
    private final List<Long> createdRoomIds = new ArrayList<>();
    private final List<Long> createdUserIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        String suffix = String.valueOf(System.nanoTime());
        customer = userRepository.save(new User("usr_b4_c_" + suffix, "Khach B4", "b4cust_" + suffix + "@test.vn", passwordService.hash("Password@123"), "0905111222", "USER"));
        admin = userRepository.save(new User("usr_b4_a_" + suffix, "Admin B4", "b4admin_" + suffix + "@test.vn", passwordService.hash("Password@123"), "0905333444", "ADMIN"));
        createdUserIds.add(customer.getId());
        createdUserIds.add(admin.getId());

        tokenCustomer = "Bearer " + tokenService.issue(customer);
        tokenAdmin = "Bearer " + tokenService.issue(admin);

        hotel = hotelRepository.save(new Hotel(null, "B4 Concurrency Palace " + suffix, "Luxury", "featured", 5.0, 0, "Q1", "TP.HCM", 2500000L, null, "b4.jpg", "Mo ta B4"));
        createdHotelIds.add(hotel.getId());

        room = new Room(null, hotel.getId(), "Concurrency King", 2500000L, 2, 2, "Chi co 2 phong");
        room = roomRepository.save(room);
        createdRoomIds.add(room.getId());
    }

    @AfterEach
    void tearDown() {
        createdReviewIds.forEach(id -> reviewRepository.findById(id).ifPresent(reviewRepository::delete));
        bookingRepository.findAll().stream()
                .filter(b -> createdHotelIds.contains(b.getHotelId()))
                .forEach(bookingRepository::delete);
        notificationRepository.findByUserIdOrderByCreatedAtDesc(customer.getId())
                .forEach(notificationRepository::delete);
        createdRoomIds.forEach(id -> roomRepository.findById(id).ifPresent(roomRepository::delete));
        createdHotelIds.forEach(id -> hotelRepository.findById(id).ifPresent(hotelRepository::delete));
        createdUserIds.forEach(id -> userRepository.findById(id).ifPresent(userRepository::delete));
    }

    @Test
    void fr28ConcurrentBookingsPreventOverbooking() throws Exception {
        int threads = 5;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicInteger succeeded = new AtomicInteger(0);
        AtomicInteger rejected = new AtomicInteger(0);

        LocalDate checkIn = LocalDate.now().plusDays(20);
        LocalDate checkOut = LocalDate.now().plusDays(22);

        for (int i = 0; i < threads; i++) {
            final int idx = i;
            pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    Booking b = new Booking();
                    b.setUserId(customer.getId());
                    b.setHotelId(hotel.getId());
                    b.setRoomId(room.getId());
                    b.setRoomType("Concurrency King");
                    b.setRoomCount(1);
                    b.setCheckIn(checkIn);
                    b.setCheckOut(checkOut);
                    b.setAdults(2);
                    b.setChildren(0);
                    b.setGuestName("Concurrent Guest " + idx);
                    b.setGuestEmail(customer.getEmail());
                    b.setGuestPhone("090511122" + idx);
                    bookingService.createBooking(b);
                    succeeded.incrementAndGet();
                } catch (Exception ex) {
                    rejected.incrementAndGet();
                } finally {
                    done.countDown();
                }
            });
        }

        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();
        assertTrue(done.await(15, TimeUnit.SECONDS));
        pool.shutdown();

        long bookedRooms = bookingRepository.countOverlappingBookings(hotel.getId(), "Concurrency King", checkIn, checkOut);
        assertEquals(2, succeeded.get(), "Exactly totalRooms=2 concurrent bookings should succeed");
        assertEquals(3, rejected.get(), "Remaining 3 concurrent bookings should be rejected");
        assertEquals(2L, bookedRooms);
    }

    @Test
    void fr45ToFr50FullReviewLifecycleCreateModerateEditDelete() throws Exception {
        Booking completed = new Booking();
        completed.setBookingId("HB-RV-" + System.nanoTime());
        completed.setUserId(customer.getId());
        completed.setHotelId(hotel.getId());
        completed.setHotelName(hotel.getName());
        completed.setRoom(room);
        completed.setRoomType("Concurrency King");
        completed.setRoomCount(1);
        completed.setCheckIn(LocalDate.now().minusDays(3));
        completed.setCheckOut(LocalDate.now().minusDays(1));
        completed.setTotalPrice(5000000L);
        completed.setStatus(Booking.BookingStatus.COMPLETED);
        completed.setGuestName(customer.getName());
        completed.setGuestEmail(customer.getEmail());
        completed.setGuestPhone(customer.getPhone());
        completed = bookingRepository.save(completed);
        createdBookingIds.add(completed.getId());

        // FR-45 & FR-46: Create review
        MvcResult createRes = mockMvc.perform(post("/api/reviews")
                        .header("Authorization", tokenCustomer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "bookingId", completed.getId(),
                                "rating", 5,
                                "comment", "Khach san tuyet voi va nhan vien than thien"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();
        Long reviewId = objectMapper.readTree(createRes.getResponse().getContentAsString()).get("id").asLong();
        createdReviewIds.add(reviewId);

        // Non-admin blocked from moderation
        mockMvc.perform(put("/api/reviews/admin/{id}/moderation", reviewId)
                        .header("Authorization", tokenCustomer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"PUBLISHED\"}"))
                .andExpect(status().isForbidden());

        // FR-50: Admin publishes review
        mockMvc.perform(put("/api/reviews/admin/{id}/moderation", reviewId)
                        .header("Authorization", tokenAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"PUBLISHED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));

        // FR-47: Public sees published review
        mockMvc.perform(get("/api/reviews").param("hotelId", String.valueOf(hotel.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(reviewId));

        // FR-48: Customer edits review -> resets to PENDING
        mockMvc.perform(put("/api/reviews/{id}", reviewId)
                        .header("Authorization", tokenCustomer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "bookingId", completed.getId(),
                                "rating", 4,
                                "comment", "Cap nhat nhan xet chi tiet hon cho khach san"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rating").value(4))
                .andExpect(jsonPath("$.status").value("PENDING"));

        // FR-49: Customer deletes own review
        mockMvc.perform(delete("/api/reviews/{id}", reviewId)
                        .header("Authorization", tokenCustomer))
                .andExpect(status().isNoContent());
        createdReviewIds.remove(reviewId);
    }

    @Test
    void fr1Fr6Fr7Fr8AndFr56ToFr70AccountProfileAndHotelRoomCrud() throws Exception {
        String email = "b4_new_" + System.nanoTime() + "@test.vn";

        // FR-1: Register with phone
        MvcResult regRes = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Nguoi Dung Moi",
                                "email", email,
                                "phone", "0988777666",
                                "password", "Password@123"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.verificationRequired").value(true))
                .andReturn();
        JsonNode regJson = objectMapper.readTree(regRes.getResponse().getContentAsString());
        assertTrue(regJson.path("token").isNull() || regJson.path("token").asText("").isEmpty());
        String verificationToken = regJson.get("verificationToken").asText();
        User registeredUser = userRepository.findByEmail(email).orElseThrow();
        createdUserIds.add(registeredUser.getId());

        // Login blocked before OTP verification
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", email,
                                "password", "Password@123"))))
                .andExpect(status().isForbidden());

        // Complete email OTP verification
        String knownOtp = "246810";
        EmailVerificationOtp activeOtp = emailOtpRepository
                .findTopByUserIdAndUsedFalseOrderByCreatedAtDesc(registeredUser.getId())
                .orElseThrow();
        activeOtp.setOtpHash(emailVerificationService.hashOtp(registeredUser.getId(), email, knownOtp));
        emailOtpRepository.save(activeOtp);
        mockMvc.perform(post("/api/auth/verify-email-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "verificationToken", verificationToken,
                                "otp", knownOtp))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.emailVerified").value(true));

        // FR-2: Login
        MvcResult loginRes = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", email,
                                "password", "Password@123"))))
                .andExpect(status().isOk())
                .andReturn();
        String newToken = "Bearer " + objectMapper.readTree(loginRes.getResponse().getContentAsString()).get("token").asText();

        // FR-6 & FR-8: View & Update profile
        mockMvc.perform(get("/api/auth/me").header("Authorization", newToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phone").value("0988777666"));

        mockMvc.perform(put("/api/auth/profile")
                        .header("Authorization", newToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Ten Da Cap Nhat",
                                "phone", "0911222333"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        mockMvc.perform(get("/api/auth/me").header("Authorization", newToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Ten Da Cap Nhat"))
                .andExpect(jsonPath("$.phone").value("0911222333"));

        // FR-7: Change password and login with new password
        mockMvc.perform(put("/api/auth/change-password")
                        .header("Authorization", newToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "oldPassword", "Password@123",
                                "newPassword", "NewSecret@456"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", email,
                                "password", "NewSecret@456"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        // FR-56..FR-70: Admin Hotel & Room CRUD
        MvcResult hRes = mockMvc.perform(post("/api/hotels")
                        .header("Authorization", tokenAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "CRUD Hotel",
                                "city", "Hà Nội",
                                "location", "Hoàn Kiếm",
                                "price", 1900000L,
                                "stars", 4))))
                .andExpect(status().isCreated())
                .andReturn();
        Long crudHotelId = objectMapper.readTree(hRes.getResponse().getContentAsString()).get("id").asLong();
        createdHotelIds.add(crudHotelId);

        // Negative room price rejected (400)
        mockMvc.perform(post("/api/hotels/{id}/rooms", crudHotelId)
                        .header("Authorization", tokenAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "roomType", "Invalid Room",
                                "pricePerNight", -50000L,
                                "capacity", 2,
                                "totalRooms", 5))))
                .andExpect(status().isBadRequest());

        MvcResult rRes = mockMvc.perform(post("/api/hotels/{id}/rooms", crudHotelId)
                        .header("Authorization", tokenAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "roomType", "VIP Garden",
                                "pricePerNight", 2200000L,
                                "capacity", 3,
                                "totalRooms", 4))))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode rJson = objectMapper.readTree(rRes.getResponse().getContentAsString());
        Long crudRoomId = rJson.get("id").asLong();
        createdRoomIds.add(crudRoomId);

        // FR-70: Delete room
        mockMvc.perform(delete("/api/rooms/{id}", crudRoomId)
                        .header("Authorization", tokenAdmin))
                .andExpect(status().isNoContent());
        createdRoomIds.remove(crudRoomId);

        // FR-62: Soft-hide / delete hotel
        mockMvc.perform(delete("/api/hotels/{id}", crudHotelId)
                        .header("Authorization", tokenAdmin))
                .andExpect(status().isNoContent());
        createdHotelIds.remove(crudHotelId);
    }

    // FR-92: Hai yeu cau cung Key chi tao mot giao dich
    @Test
    void shouldPreventConcurrentDuplicatePayments() throws Exception {
        verifyConcurrentPayments(true);
    }

    // FR-92: Hai Key khac nhau khong duoc thanh toan hai lan
    @Test
    void shouldPreventConcurrentPaymentsWithDifferentKeys() throws Exception {
        verifyConcurrentPayments(false);
    }

    private void verifyConcurrentPayments(boolean sameKey) throws Exception {
        String bookingId = "HB-PAY-" + System.nanoTime();

        Booking booking = new Booking(
                bookingId,
                hotel.getId(),
                hotel.getName(),
                customer.getName(),
                customer.getPhone(),
                customer.getEmail(),
                LocalDate.now().plusDays(10),
                LocalDate.now().plusDays(12),
                "Concurrency King",
                5000000L
        );

        booking.setUserId(customer.getId());
        booking.setRoomId(room.getId());
        booking.setPaymentStatus("UNPAID");

        bookingRepository.save(booking);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        String key1 = bookingId + "-KEY-1";
        String key2 = sameKey ? key1 : bookingId + "-KEY-2";

        try {
            Future<Payment> first = pool.submit(() -> {
                ready.countDown();
                start.await();
                return paymentService.processPayment(bookingId, "VNPAY", 5000000L, "TEST", key1);
            });

            Future<Payment> second = pool.submit(() -> {
                ready.countDown();
                start.await();
                return paymentService.processPayment(bookingId, "VNPAY", 5000000L, "TEST", key2);
            });

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            int succeeded = 0;
            int rejected = 0;
            List<String> transactionIds = new ArrayList<>();

            for (Future<Payment> future : List.of(first, second)) {
                try {
                    Payment result = future.get(15, TimeUnit.SECONDS);
                    assertEquals("SUCCESS", result.getStatus());
                    transactionIds.add(result.getTransactionId());
                    succeeded++;
                } catch (ExecutionException ex) {
                    assertInstanceOf(IllegalStateException.class, ex.getCause());
                    rejected++;
                }
            }

            if (sameKey) {
                assertEquals(2, succeeded);
                assertEquals(0, rejected);
                assertEquals(transactionIds.get(0), transactionIds.get(1));
            } else {
                assertEquals(1, succeeded);
                assertEquals(1, rejected);
            }

            // Chi co mot giao dich trong database
            List<Payment> payments = paymentRepository.findByBookingIdOrderByCreatedAtDesc(bookingId);
            assertEquals(1, payments.size());

            // Chi co mot thong bao thanh toan thanh cong
            long notificationCount = notificationRepository.findByUserIdOrderByCreatedAtDesc(customer.getId())
                    .stream()
                    .filter(n -> bookingId.equals(n.getBookingId()))
                    .filter(n -> "PAYMENT_SUCCESS".equals(n.getType()))
                    .count();
            assertEquals(1L, notificationCount);

            // Booking phai o trang thai PAID
            Booking updated = bookingRepository.findByBookingId(bookingId).orElseThrow();
            assertEquals("PAID", updated.getPaymentStatus());
        } finally {
            start.countDown();
            pool.shutdownNow();
            pool.awaitTermination(20, TimeUnit.SECONDS);
            paymentRepository.findByBookingIdOrderByCreatedAtDesc(bookingId).forEach(paymentRepository::delete);
        }
    }
}
