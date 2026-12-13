package com.hotelbooking.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hotelbooking.model.*;
import com.hotelbooking.repository.*;
import com.hotelbooking.security.AuthTokenService;
import com.hotelbooking.security.PasswordService;
import com.hotelbooking.service.EmailService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class Batch1SecurityAndIntegrityIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private UserRepository userRepository;
    @Autowired private HotelRepository hotelRepository;
    @Autowired private RoomRepository roomRepository;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private PromotionRepository promotionRepository;
    @Autowired private PasswordResetTokenRepository resetTokenRepository;
    @Autowired private SupportRequestRepository supportRequestRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private AuthTokenService tokenService;
    @SpyBean private EmailService emailService;

    private User customer1;
    private User customer2;
    private User staff;
    private User admin;
    private Hotel hotel;
    private Room room;

    private String tokenCustomer1;
    private String tokenCustomer2;
    private String tokenStaff;
    private String tokenAdmin;

    @BeforeEach
    void setUp() {
        customer1 = userRepository.save(new User("usr_c1_test", "Khach Mot", "c1@test.vn", passwordService.hash("Password@123"), "0901111111", "USER"));
        customer2 = userRepository.save(new User("usr_c2_test", "Khach Hai", "c2@test.vn", passwordService.hash("Password@123"), "0902222222", "USER"));
        staff = userRepository.save(new User("usr_st_test", "Nhan Vien", "staff@test.vn", passwordService.hash("Password@123"), "0903333333", "STAFF"));
        admin = userRepository.save(new User("usr_ad_test", "Quan Tri", "admin@test.vn", passwordService.hash("Password@123"), "0904444444", "ADMIN"));

        tokenCustomer1 = "Bearer " + tokenService.issue(customer1);
        tokenCustomer2 = "Bearer " + tokenService.issue(customer2);
        tokenStaff = "Bearer " + tokenService.issue(staff);
        tokenAdmin = "Bearer " + tokenService.issue(admin);

        hotel = hotelRepository.save(new Hotel(null, "Test Palace", "VIP", "featured", 5.0, 10, "Q1", "TP.HCM", 2000000L, null, "img.jpg", "Desc"));
        room = roomRepository.save(new Room(null, hotel.getId(), "Deluxe Suite", 2000000L, 2, 3, "Room desc"));
    }

    @Test
    void fr3LogoutRevokesToken() throws Exception {
        mockMvc.perform(get("/api/auth/me").header("Authorization", tokenCustomer1))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/auth/logout").header("Authorization", tokenCustomer1))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/auth/me").header("Authorization", tokenCustomer1))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void fr4AndFr5PasswordResetRequiresValidOtpAndDoesNotLeakPassword() throws Exception {
        MvcResult forgotRes = mockMvc.perform(post("/api/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", "c1@test.vn"))))
                .andExpect(status().isOk())
                .andReturn();

        String body = forgotRes.getResponse().getContentAsString();
        assertFalse(body.contains("Password@"));
        assertTrue(resetTokenRepository.findTopByUserIdAndUsedFalseOrderByCreatedAtDesc(customer1.getId()).isPresent());

        // Original password still works before OTP confirmation
        assertTrue(passwordService.matches("Password@123", userRepository.findById(customer1.getId()).orElseThrow().getPasswordHash()));

        // Inject known OTP hash for verification test
        resetTokenRepository.invalidateAllActiveTokensForUser(customer1.getId());
        String knownOtp = "654321";
        String otpHash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(knownOtp.getBytes(StandardCharsets.UTF_8)));
        resetTokenRepository.save(new PasswordResetToken(customer1.getId(), otpHash, LocalDateTime.now().plusMinutes(10)));

        // Wrong OTP fails
        mockMvc.perform(post("/api/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", "c1@test.vn", "token", "000000", "newPassword", "NewPass@999"))))
                .andExpect(status().isBadRequest());

        // Valid OTP resets password
        mockMvc.perform(post("/api/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", "c1@test.vn", "token", knownOtp, "newPassword", "NewPass@999"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        assertTrue(passwordService.matches("NewPass@999", userRepository.findById(customer1.getId()).orElseThrow().getPasswordHash()));
    }

    @Test
    void fr20Fr24Fr28BookingCalculatesPriceServerSideSupportsRoomCountAndPreventsOverbooking() throws Exception {
        LocalDate checkIn = LocalDate.now().plusDays(5);
        LocalDate checkOut = LocalDate.now().plusDays(7); // 2 nights

        // Client maliciously sends totalPrice=1 and discountAmount=9999999
        Map<String, Object> payload = Map.ofEntries(
                Map.entry("hotelId", hotel.getId()),
                Map.entry("roomId", room.getId()),
                Map.entry("roomType", room.getRoomType()),
                Map.entry("roomCount", 2),
                Map.entry("adults", 4),
                Map.entry("children", 0),
                Map.entry("checkIn", checkIn.toString()),
                Map.entry("checkOut", checkOut.toString()),
                Map.entry("guestName", "Khach Mot"),
                Map.entry("guestEmail", "c1@test.vn"),
                Map.entry("guestPhone", "0901111111"),
                Map.entry("addonsJson", "[\"PICKUP\"]"),
                Map.entry("totalPrice", 1),
                Map.entry("discountAmount", 9999999)
        );

        MvcResult res = mockMvc.perform(post("/api/bookings")
                        .header("Authorization", tokenCustomer1)
                        .header("Idempotency-Key", "idem-book-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.booking.roomCount").value(2))
                .andExpect(jsonPath("$.booking.addonsFee").value(650000))
                .andExpect(jsonPath("$.booking.totalPrice").value(8650000)) // 2 * 2,000,000 * 2 + 650,000
                .andReturn();

        JsonNode createdNode = objectMapper.readTree(res.getResponse().getContentAsString()).get("booking");
        String createdCode = createdNode.get("bookingId").asText();

        // Idempotent retry returns the exact same booking
        mockMvc.perform(post("/api/bookings")
                        .header("Authorization", tokenCustomer1)
                        .header("Idempotency-Key", "idem-book-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.booking.bookingId").value(createdCode));

        // Total rooms = 3; 2 booked -> requesting 2 more rooms must fail with 409 CONFLICT
        Map<String, Object> overbookPayload = Map.ofEntries(
                Map.entry("hotelId", hotel.getId()),
                Map.entry("roomId", room.getId()),
                Map.entry("roomType", room.getRoomType()),
                Map.entry("roomCount", 2),
                Map.entry("adults", 2),
                Map.entry("checkIn", checkIn.toString()),
                Map.entry("checkOut", checkOut.toString()),
                Map.entry("guestName", "Khach Hai"),
                Map.entry("guestEmail", "c2@test.vn"),
                Map.entry("guestPhone", "0902222222")
        );

        mockMvc.perform(post("/api/bookings")
                        .header("Authorization", tokenCustomer2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(overbookPayload)))
                .andExpect(status().isConflict());
    }

    @Test
    void fr34Fr84BookingAccessControlPreventsCrossUserReadAndCancel() throws Exception {
        Booking b = new Booking("HB-SEC-001", hotel.getId(), hotel.getName(), "Khach Mot", "0901111111", "c1@test.vn",
                LocalDate.now().plusDays(3), LocalDate.now().plusDays(5), room.getRoomType(), 4000000L);
        b.setUserId(customer1.getId());
        b.setRoomId(room.getId());
        bookingRepository.save(b);

        // Unauthenticated cannot list all bookings or read someone else's booking
        mockMvc.perform(get("/api/bookings")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/bookings/HB-SEC-001")).andExpect(status().isUnauthorized());

        // Customer 1 cannot list all bookings or access Customer 2's endpoint
        mockMvc.perform(get("/api/bookings").header("Authorization", tokenCustomer1)).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/bookings/user/" + customer1.getId()).header("Authorization", tokenCustomer2)).andExpect(status().isForbidden());

        // Customer 2 cannot view or cancel Customer 1's booking
        mockMvc.perform(get("/api/bookings/HB-SEC-001").header("Authorization", tokenCustomer2)).andExpect(status().isForbidden());
        mockMvc.perform(put("/api/bookings/HB-SEC-001/cancel").header("Authorization", tokenCustomer2)).andExpect(status().isForbidden());

        // Owner Customer 1 can cancel with reason saved
        mockMvc.perform(put("/api/bookings/HB-SEC-001/cancel")
                        .header("Authorization", tokenCustomer1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Đổi lịch công tác"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        Booking cancelled = bookingRepository.findByBookingId("HB-SEC-001").orElseThrow();
        assertEquals("CANCELLED", cancelled.getStatus());
        assertEquals("Đổi lịch công tác", cancelled.getCancellationReason());
    }

    @Test
    void fr39Fr40Fr43PaymentValidatesAmountSupportsIdempotencyAndProtectsRefund() throws Exception {
        Booking b = new Booking("HB-PAY-001", hotel.getId(), hotel.getName(), "Khach Mot", "0901111111", "c1@test.vn",
                LocalDate.now().plusDays(3), LocalDate.now().plusDays(5), room.getRoomType(), 4000000L);
        b.setUserId(customer1.getId());
        b.setRoomId(room.getId());
        bookingRepository.save(b);

        // Customer 2 cannot pay Customer 1's booking
        mockMvc.perform(post("/api/payments/process")
                        .header("Authorization", tokenCustomer2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("bookingId", "HB-PAY-001", "paymentMethod", "VNPAY", "amount", 4000000))))
                .andExpect(status().isForbidden());

        // Tampered amount rejected
        mockMvc.perform(post("/api/payments/request-otp")
                        .header("Authorization", tokenCustomer1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("bookingId", "HB-PAY-001", "paymentMethod", "VNPAY", "amount", 100))))
                .andExpect(status().isBadRequest());

        // Direct process without OTP rejected (403)
        mockMvc.perform(post("/api/payments/process")
                        .header("Authorization", tokenCustomer1)
                        .header("Idempotency-Key", "pay-no-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("bookingId", "HB-PAY-001", "paymentMethod", "VNPAY", "amount", 4000000))))
                .andExpect(status().isForbidden());

        // Request and verify PAYMENT OTP for Customer 1
        MvcResult otpReqRes = mockMvc.perform(post("/api/payments/request-otp")
                        .header("Authorization", tokenCustomer1)
                        .header("Idempotency-Key", "pay-key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("bookingId", "HB-PAY-001", "paymentMethod", "VNPAY", "amount", 4000000))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.purpose").value("PAYMENT"))
                .andReturn();
        String payVerificationToken = objectMapper.readTree(otpReqRes.getResponse().getContentAsString()).get("verificationToken").asText();

        ArgumentCaptor<String> otpCaptor = ArgumentCaptor.forClass(String.class);
        verify(emailService, atLeastOnce()).sendPurposeOtpEmail(eq("c1@test.vn"), eq("Khach Mot"), otpCaptor.capture(), eq(5), eq("PAYMENT"), org.mockito.ArgumentMatchers.anyString());
        String payOtp = otpCaptor.getValue();

        MvcResult otpVerifyRes = mockMvc.perform(post("/api/auth/verify-email-otp")
                        .header("Authorization", tokenCustomer1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("verificationToken", payVerificationToken, "otp", payOtp))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.otpGrantToken").isNotEmpty())
                .andReturn();
        String otpGrantToken = objectMapper.readTree(otpVerifyRes.getResponse().getContentAsString()).get("otpGrantToken").asText();

        // Valid payment with OTP Grant + Idempotency-Key succeeds
        MvcResult payRes = mockMvc.perform(post("/api/payments/process")
                        .header("Authorization", tokenCustomer1)
                        .header("Idempotency-Key", "pay-key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "bookingId", "HB-PAY-001",
                                "paymentMethod", "VNPAY",
                                "amount", 4000000,
                                "otpGrantToken", otpGrantToken))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payment.status").value("SUCCESS"))
                .andReturn();

        String txnId = objectMapper.readTree(payRes.getResponse().getContentAsString()).get("payment").get("transactionId").asText();

        // Retry with same Idempotency-Key returns same transaction without error
        mockMvc.perform(post("/api/payments/process")
                        .header("Authorization", tokenCustomer1)
                        .header("Idempotency-Key", "pay-key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "bookingId", "HB-PAY-001",
                                "paymentMethod", "VNPAY",
                                "amount", 4000000,
                                "otpGrantToken", otpGrantToken))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payment.transactionId").value(txnId));

        // Duplicate payment with DIFFERENT key on already PAID booking is rejected with 409
        mockMvc.perform(post("/api/payments/process")
                        .header("Authorization", tokenCustomer1)
                        .header("Idempotency-Key", "pay-key-2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "bookingId", "HB-PAY-001",
                                "paymentMethod", "VNPAY",
                                "amount", 4000000,
                                "otpGrantToken", otpGrantToken))))
                .andExpect(status().isConflict());

        // Customer cannot refund; Staff can refund
        mockMvc.perform(post("/api/payments/" + txnId + "/refund")
                        .header("Authorization", tokenCustomer1))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/payments/" + txnId + "/refund")
                        .header("Authorization", tokenStaff)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Hủy trước 48h"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payment.status").value("REFUNDED"));
    }

    @Test
    void fr83AndFr95AdminAssignsStaffRoleAndStaffAcceptsSupportRequest() throws Exception {
        mockMvc.perform(put("/api/admin/users/" + customer2.getId() + "/role")
                        .header("Authorization", tokenAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("role", "STAFF"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("STAFF"));

        SupportRequest req = new SupportRequest();
        req.setCustomerName("Khach Mot");
        req.setCustomerEmail("c1@test.vn");
        req.setSubject("Ho tro phong");
        req.setMessage("Can ho tro doi gio check-in.");
        req = supportRequestRepository.save(req);

        mockMvc.perform(put("/api/support/requests/" + req.getId() + "/accept")
                        .header("Authorization", tokenStaff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"));

        // Second accept returns 409 Conflict
        mockMvc.perform(put("/api/support/requests/" + req.getId() + "/accept")
                        .header("Authorization", tokenAdmin))
                .andExpect(status().isConflict());
    }
}
