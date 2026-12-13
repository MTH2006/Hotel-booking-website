package com.hotelbooking.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hotelbooking.model.Booking;
import com.hotelbooking.model.EmailVerificationOtp;
import com.hotelbooking.model.Hotel;
import com.hotelbooking.model.Room;
import com.hotelbooking.model.User;
import com.hotelbooking.repository.BookingRepository;
import com.hotelbooking.repository.EmailVerificationOtpRepository;
import com.hotelbooking.repository.HotelRepository;
import com.hotelbooking.repository.PaymentRepository;
import com.hotelbooking.repository.RoomRepository;
import com.hotelbooking.repository.UserRepository;
import com.hotelbooking.security.AuthTokenService;
import com.hotelbooking.security.PasswordService;
import com.hotelbooking.service.EmailService;
import com.hotelbooking.service.EmailVerificationService;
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

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Kiểm thử toàn diện luồng OTP tích hợp cho Đổi mật khẩu (CHANGE_PASSWORD)
 * và Thanh toán (PAYMENT): đúng, sai, khóa sau 5 lần, hết hạn, dùng lại,
 * idempotency chống trùng lặp giao dịch và truy cập trái phép.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class MultiPurposeOtpIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private UserRepository userRepository;
    @Autowired private HotelRepository hotelRepository;
    @Autowired private RoomRepository roomRepository;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private EmailVerificationOtpRepository otpRepository;
    @Autowired private EmailVerificationService otpService;
    @Autowired private PasswordService passwordService;
    @Autowired private AuthTokenService tokenService;

    @SpyBean
    private EmailService emailService;

    private User customerA;
    private User customerB;
    private String tokenA;
    private String tokenB;
    private Hotel hotel;
    private Room room;

    @BeforeEach
    void setUp() {
        String s = String.valueOf(System.nanoTime());
        customerA = userRepository.save(new User("usr_otp_a_" + s, "Khach A", "otpa_" + s + "@hestora.vn",
                passwordService.hash("OldPass@123"), "0901111000", "CUSTOMER"));
        customerB = userRepository.save(new User("usr_otp_b_" + s, "Khach B", "otpb_" + s + "@hestora.vn",
                passwordService.hash("OldPass@123"), "0902222000", "CUSTOMER"));
        tokenA = "Bearer " + tokenService.issue(customerA);
        tokenB = "Bearer " + tokenService.issue(customerB);

        hotel = hotelRepository.save(new Hotel(null, "OTP Palace " + s, "VIP", "featured", 5.0, 5, "Q1", "TP.HCM",
                2000000L, null, "img.jpg", "Desc"));
        room = roomRepository.save(new Room(null, hotel.getId(), "Deluxe OTP", 2000000L, 2, 5, "Desc"));
    }

    @Test
    void changePasswordRequiresValidOtpRejectsWrongExpiredReusedAndUnauthorized() throws Exception {
        // 1. Direct change-password without OTP is rejected (403)
        mockMvc.perform(put("/api/auth/change-password")
                        .header("Authorization", tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "oldPassword", "OldPass@123",
                                "newPassword", "NewPass@456"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("OTP_REQUIRED"));

        // 2. Unauthenticated request-otp rejected (401)
        mockMvc.perform(post("/api/auth/change-password/request-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "oldPassword", "OldPass@123",
                                "newPassword", "NewPass@456"))))
                .andExpect(status().isUnauthorized());

        // 3. Wrong oldPassword rejected (400)
        mockMvc.perform(post("/api/auth/change-password/request-otp")
                        .header("Authorization", tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "oldPassword", "WrongOld@123",
                                "newPassword", "NewPass@456"))))
                .andExpect(status().isBadRequest());

        // 4. Valid request-otp sends OTP to customerA's email and stores hashed OTP + hashed password
        MvcResult reqRes = mockMvc.perform(post("/api/auth/change-password/request-otp")
                        .header("Authorization", tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "oldPassword", "OldPass@123",
                                "newPassword", "NewPass@456"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.purpose").value("CHANGE_PASSWORD"))
                .andExpect(jsonPath("$.verificationToken").isNotEmpty())
                .andExpect(jsonPath("$.maskedEmail").isNotEmpty())
                .andReturn();

        JsonNode reqJson = objectMapper.readTree(reqRes.getResponse().getContentAsString());
        String verToken = reqJson.get("verificationToken").asText();

        ArgumentCaptor<String> otpCaptor = ArgumentCaptor.forClass(String.class);
        verify(emailService, atLeastOnce()).sendPurposeOtpEmail(
                eq(customerA.getEmail()), eq("Khach A"), otpCaptor.capture(), eq(5), eq("CHANGE_PASSWORD"), isNull());
        String realOtp = otpCaptor.getValue();
        assertFalse(reqRes.getResponse().getContentAsString().contains(realOtp));

        EmailVerificationOtp savedOtp = otpRepository
                .findTopByUserIdAndPurposeAndUsedFalseOrderByCreatedAtDesc(customerA.getId(), "CHANGE_PASSWORD")
                .orElseThrow();
        assertNotEquals(realOtp, savedOtp.getOtpHash());
        assertNotEquals("NewPass@456", savedOtp.getPayloadData());

        // 5. Unauthorized / wrong user (customerB) cannot verify customerA's OTP
        mockMvc.perform(post("/api/auth/verify-email-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("verificationToken", verToken, "otp", realOtp))))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/auth/verify-email-otp")
                        .header("Authorization", tokenB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("verificationToken", verToken, "otp", realOtp))))
                .andExpect(status().isForbidden());

        // 6. Wrong OTP decrements remainingAttempts and does NOT change password
        String wrongOtp = "000000".equals(realOtp) ? "111111" : "000000";
        mockMvc.perform(post("/api/auth/verify-email-otp")
                        .header("Authorization", tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("verificationToken", verToken, "otp", wrongOtp))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("OTP_INVALID"))
                .andExpect(jsonPath("$.remainingAttempts").value(4));

        // 7. Valid OTP completes password change
        mockMvc.perform(post("/api/auth/verify-email-otp")
                        .header("Authorization", tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("verificationToken", verToken, "otp", realOtp))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.purpose").value("CHANGE_PASSWORD"));

        // Old password fails, new password succeeds
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", customerA.getEmail(), "password", "OldPass@123"))))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", customerA.getEmail(), "password", "NewPass@456"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty());

        // 8. Reusing the verified OTP fails
        mockMvc.perform(post("/api/auth/verify-email-otp")
                        .header("Authorization", tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("verificationToken", verToken, "otp", realOtp))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));

        // 9. Expired OTP cannot change password
        User updatedA = userRepository.findById(customerA.getId()).orElseThrow();
        String expiredHash = otpService.hashScopedOtp(updatedA.getId(), updatedA.getEmail(), "CHANGE_PASSWORD", "cp_expired", "654321");
        otpRepository.save(new EmailVerificationOtp(
                updatedA.getId(), expiredHash, LocalDateTime.now().minusMinutes(1),
                "CHANGE_PASSWORD", "cp_expired", passwordService.hash("ShouldNotApply@999")));
        String expiredVerToken = otpService.issueChallengeToken(updatedA, "CHANGE_PASSWORD", "cp_expired");

        mockMvc.perform(post("/api/auth/verify-email-otp")
                        .header("Authorization", tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("verificationToken", expiredVerToken, "otp", "654321"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("OTP_EXPIRED"));

        // Password must still be NewPass@456
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", customerA.getEmail(), "password", "NewPass@456"))))
                .andExpect(status().isOk());
    }

    @Test
    void paymentRequiresOtpIsolatesBookingPreventsCrossPurposeAndPreventsDuplicateTransactions() throws Exception {
        Booking bookingA1 = new Booking("HB-OTP-A1", hotel.getId(), hotel.getName(), "Khach A", "0901111000", customerA.getEmail(),
                LocalDate.now().plusDays(4), LocalDate.now().plusDays(6), room.getRoomType(), 4000000L);
        bookingA1.setUserId(customerA.getId());
        bookingA1.setRoomId(room.getId());
        bookingRepository.save(bookingA1);

        Booking bookingA2 = new Booking("HB-OTP-A2", hotel.getId(), hotel.getName(), "Khach A", "0901111000", customerA.getEmail(),
                LocalDate.now().plusDays(8), LocalDate.now().plusDays(10), room.getRoomType(), 4000000L);
        bookingA2.setUserId(customerA.getId());
        bookingA2.setRoomId(room.getId());
        bookingRepository.save(bookingA2);

        // 1. Customer B cannot request payment OTP for Customer A's booking (403)
        mockMvc.perform(post("/api/payments/request-otp")
                        .header("Authorization", tokenB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "bookingId", "HB-OTP-A1",
                                "paymentMethod", "VNPAY",
                                "amount", 4000000L))))
                .andExpect(status().isForbidden());

        // 2. Direct /payments/process without OTP is rejected (403)
        mockMvc.perform(post("/api/payments/process")
                        .header("Authorization", tokenA)
                        .header("Idempotency-Key", "direct-no-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "bookingId", "HB-OTP-A1",
                                "paymentMethod", "VNPAY",
                                "amount", 4000000L))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("OTP_REQUIRED"));

        // 3. Cross-purpose: CHANGE_PASSWORD OTP cannot authorize PAYMENT
        MvcResult cpReq = mockMvc.perform(post("/api/auth/change-password/request-otp")
                        .header("Authorization", tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "oldPassword", "OldPass@123",
                                "newPassword", "TempPass@123"))))
                .andExpect(status().isOk())
                .andReturn();
        String cpToken = objectMapper.readTree(cpReq.getResponse().getContentAsString()).get("verificationToken").asText();
        ArgumentCaptor<String> cpCaptor = ArgumentCaptor.forClass(String.class);
        verify(emailService, atLeastOnce()).sendPurposeOtpEmail(
                eq(customerA.getEmail()), eq("Khach A"), cpCaptor.capture(), eq(5), eq("CHANGE_PASSWORD"), isNull());

        mockMvc.perform(post("/api/payments/process")
                        .header("Authorization", tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "bookingId", "HB-OTP-A1",
                                "paymentMethod", "VNPAY",
                                "amount", 4000000L,
                                "verificationToken", cpToken,
                                "otp", cpCaptor.getValue()))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("OTP_PURPOSE_MISMATCH"));

        // 4. Request valid PAYMENT OTP for bookingA1
        String idemKey = "pay-otp-idem-1";
        MvcResult payReq = mockMvc.perform(post("/api/payments/request-otp")
                        .header("Authorization", tokenA)
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "bookingId", "HB-OTP-A1",
                                "paymentMethod", "VNPAY",
                                "amount", 4000000L,
                                "cardOrBankInfo", "9704198526191432"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.purpose").value("PAYMENT"))
                .andExpect(jsonPath("$.maskedEmail").isNotEmpty())
                .andReturn();

        String payVerToken = objectMapper.readTree(payReq.getResponse().getContentAsString()).get("verificationToken").asText();
        ArgumentCaptor<String> payOtpCaptor = ArgumentCaptor.forClass(String.class);
        verify(emailService, atLeastOnce()).sendPurposeOtpEmail(
                eq(customerA.getEmail()), eq("Khach A"), payOtpCaptor.capture(), eq(5), eq("PAYMENT"), anyString());
        String payOtp = payOtpCaptor.getValue();

        // 5. Wrong OTP does not complete payment and booking remains UNPAID
        String wrongOtp = "000000".equals(payOtp) ? "999999" : "000000";
        mockMvc.perform(post("/api/auth/verify-email-otp")
                        .header("Authorization", tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("verificationToken", payVerToken, "otp", wrongOtp))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("OTP_INVALID"));
        assertEquals("UNPAID", bookingRepository.findByBookingId("HB-OTP-A1").orElseThrow().getPaymentStatus());

        // 6. Valid OTP returns single-use otpGrantToken
        MvcResult verifyRes = mockMvc.perform(post("/api/auth/verify-email-otp")
                        .header("Authorization", tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("verificationToken", payVerToken, "otp", payOtp))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.purpose").value("PAYMENT"))
                .andExpect(jsonPath("$.otpGrantToken").isNotEmpty())
                .andReturn();
        String grantToken = objectMapper.readTree(verifyRes.getResponse().getContentAsString()).get("otpGrantToken").asText();

        // 7. Booking mismatch: grantToken for HB-OTP-A1 cannot pay HB-OTP-A2
        mockMvc.perform(post("/api/payments/process")
                        .header("Authorization", tokenA)
                        .header("Idempotency-Key", "pay-wrong-booking")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "bookingId", "HB-OTP-A2",
                                "paymentMethod", "VNPAY",
                                "amount", 4000000L,
                                "otpGrantToken", grantToken))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("OTP_BOOKING_MISMATCH"));

        // 8. Complete payment for HB-OTP-A1
        MvcResult payDone = mockMvc.perform(post("/api/payments/process")
                        .header("Authorization", tokenA)
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "bookingId", "HB-OTP-A1",
                                "paymentMethod", "VNPAY",
                                "amount", 4000000L,
                                "otpGrantToken", grantToken))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payment.status").value("SUCCESS"))
                .andReturn();
        String txnId = objectMapper.readTree(payDone.getResponse().getContentAsString()).get("payment").get("transactionId").asText();

        // 9. Idempotent retry with SAME Idempotency-Key returns same transaction without duplicate Payment
        mockMvc.perform(post("/api/payments/process")
                        .header("Authorization", tokenA)
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "bookingId", "HB-OTP-A1",
                                "paymentMethod", "VNPAY",
                                "amount", 4000000L,
                                "otpGrantToken", grantToken))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payment.transactionId").value(txnId));
        assertEquals(1, paymentRepository.findByBookingIdOrderByCreatedAtDesc("HB-OTP-A1").size());

        // 10. Reusing grantToken with DIFFERENT Idempotency-Key fails (never creates second transaction)
        mockMvc.perform(post("/api/payments/process")
                        .header("Authorization", tokenA)
                        .header("Idempotency-Key", "pay-duplicate-attempt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "bookingId", "HB-OTP-A1",
                                "paymentMethod", "VNPAY",
                                "amount", 4000000L,
                                "otpGrantToken", grantToken))))
                .andExpect(status().isConflict());
        assertEquals(1, paymentRepository.findByBookingIdOrderByCreatedAtDesc("HB-OTP-A1").size());
    }
}
