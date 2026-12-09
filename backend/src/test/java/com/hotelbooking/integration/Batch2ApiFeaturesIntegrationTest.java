package com.hotelbooking.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hotelbooking.model.*;
import com.hotelbooking.repository.*;
import com.hotelbooking.security.AuthTokenService;
import com.hotelbooking.security.PasswordService;
import com.hotelbooking.security.RateLimitFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class Batch2ApiFeaturesIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private UserRepository userRepository;
    @Autowired private HotelRepository hotelRepository;
    @Autowired private RoomRepository roomRepository;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private AiConversationRepository conversationRepository;
    @Autowired private AiMessageRepository messageRepository;
    @Autowired private AiHandoffRequestRepository handoffRepository;
    @Autowired private CustomerNotificationRepository notificationRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private AuthTokenService tokenService;

    private User customer1;
    private User customer2;
    private User staff;
    private User admin;
    private Hotel hotelBudget;
    private Hotel hotelLuxury;
    private Room standardRoom;
    private Room deluxeRoom;

    private String tokenCustomer1;
    private String tokenCustomer2;
    private String tokenStaff;
    private String tokenAdmin;

    @BeforeEach
    void setUp() {
        customer1 = userRepository.save(new User("usr_b2_c1", "Khach B2 Mot", "b2c1@test.vn", passwordService.hash("Password@123"), "0901000001", "USER"));
        customer2 = userRepository.save(new User("usr_b2_c2", "Khach B2 Hai", "b2c2@test.vn", passwordService.hash("Password@123"), "0901000002", "USER"));
        staff = userRepository.save(new User("usr_b2_st", "Nhan Vien B2", "b2staff@test.vn", passwordService.hash("Password@123"), "0901000003", "STAFF"));
        admin = userRepository.save(new User("usr_b2_ad", "Quan Tri B2", "b2admin@test.vn", passwordService.hash("Password@123"), "0901000004", "ADMIN"));

        tokenCustomer1 = "Bearer " + tokenService.issue(customer1);
        tokenCustomer2 = "Bearer " + tokenService.issue(customer2);
        tokenStaff = "Bearer " + tokenService.issue(staff);
        tokenAdmin = "Bearer " + tokenService.issue(admin);

        hotelBudget = new Hotel(null, "Da Nang Cozy Inn", "Binh dan", "popular", 4.1, 15, "Hai Chau", "Đà Nẵng", 800000L, null, "cozy.jpg", "Gan bien");
        hotelBudget.setStars(3);
        hotelBudget.setAmenities("Wifi,Parking");
        hotelBudget = hotelRepository.save(hotelBudget);

        hotelLuxury = new Hotel(null, "Da Nang Royal Bay", "Luxury", "featured", 4.9, 120, "Son Tra", "Đà Nẵng", 3200000L, null, "royal.jpg", "Resort 5 sao");
        hotelLuxury.setStars(5);
        hotelLuxury.setAmenities("Pool,Spa,Gym,Wifi");
        hotelLuxury = hotelRepository.save(hotelLuxury);

        standardRoom = new Room(null, hotelBudget.getId(), "Standard Cozy", 800000L, 2, 4, "Phong tieu chuan");
        standardRoom.setBedType("Double");
        standardRoom.setAmenities("Wifi,TV");
        standardRoom = roomRepository.save(standardRoom);

        deluxeRoom = new Room(null, hotelLuxury.getId(), "Deluxe Ocean", 3200000L, 4, 3, "View bien");
        deluxeRoom.setBedType("King");
        deluxeRoom.setAmenities("Pool,Balcony,Wifi");
        deluxeRoom = roomRepository.save(deluxeRoom);
    }

    @Test
    void fr10ToFr12HotelSearchFilterAndSort() throws Exception {
        MvcResult filtered = mockMvc.perform(get("/api/hotels/search")
                        .param("q", "Đà Nẵng")
                        .param("stars", "5")
                        .param("amenities", "Spa")
                        .param("minRating", "4.5"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode arr = objectMapper.readTree(filtered.getResponse().getContentAsString());
        assertEquals(1, arr.size());
        assertEquals("Da Nang Royal Bay", arr.get(0).get("name").asText());

        MvcResult sorted = mockMvc.perform(get("/api/hotels/search")
                        .param("q", "Đà Nẵng")
                        .param("sortBy", "price_asc"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode sortedArr = objectMapper.readTree(sorted.getResponse().getContentAsString());
        assertTrue(sortedArr.size() >= 2);
        assertTrue(sortedArr.get(0).get("price").asLong() <= sortedArr.get(1).get("price").asLong());
    }

    @Test
    void fr15ToFr18RoomSearchFilterAndAvailability() throws Exception {
        LocalDate checkIn = LocalDate.now().plusDays(10);
        LocalDate checkOut = LocalDate.now().plusDays(12);

        MvcResult searchRes = mockMvc.perform(get("/api/rooms/search")
                        .param("destination", "Đà Nẵng")
                        .param("checkIn", checkIn.toString())
                        .param("checkOut", checkOut.toString())
                        .param("guests", "3")
                        .param("bedType", "King")
                        .param("amenity", "Pool"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode rooms = objectMapper.readTree(searchRes.getResponse().getContentAsString());
        assertEquals(1, rooms.size());
        assertEquals("Deluxe Ocean", rooms.get(0).get("roomType").asText());
        assertEquals(3, rooms.get(0).get("availableRooms").asInt());

        mockMvc.perform(get("/api/rooms/{id}/availability", deluxeRoom.getId())
                        .param("checkIn", checkIn.toString())
                        .param("checkOut", checkOut.toString())
                        .param("roomCount", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(true))
                .andExpect(jsonPath("$.availableRooms").value(3));
    }

    @Test
    void fr35ModifyBookingRecalculatesPriceAndBlocksIdor() throws Exception {
        LocalDate ci = LocalDate.now().plusDays(5);
        LocalDate co = LocalDate.now().plusDays(7);

        MvcResult createdRes = mockMvc.perform(post("/api/bookings")
                        .header("Authorization", tokenCustomer1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.ofEntries(
                                Map.entry("hotelId", hotelLuxury.getId()),
                                Map.entry("roomId", deluxeRoom.getId()),
                                Map.entry("roomType", "Deluxe Ocean"),
                                Map.entry("roomCount", 1),
                                Map.entry("checkIn", ci.toString()),
                                Map.entry("checkOut", co.toString()),
                                Map.entry("adults", 2),
                                Map.entry("children", 0),
                                Map.entry("guestName", "Khach B2 Mot"),
                                Map.entry("guestEmail", "b2c1@test.vn"),
                                Map.entry("guestPhone", "0901000001")))))
                .andExpect(status().isCreated())
                .andReturn();
        String bookingId = objectMapper.readTree(createdRes.getResponse().getContentAsString())
                .get("booking").get("bookingId").asText();

        // Customer2 cannot modify Customer1's booking
        mockMvc.perform(put("/api/bookings/{id}/modify", bookingId)
                        .header("Authorization", tokenCustomer2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "checkIn", ci.toString(),
                                "checkOut", ci.plusDays(3).toString(),
                                "roomCount", 1))))
                .andExpect(status().isForbidden());

        // Customer1 modifies to 3 nights * 2 rooms = 3 * 2 * 3,200,000 = 19,200,000
        mockMvc.perform(put("/api/bookings/{id}/modify", bookingId)
                        .header("Authorization", tokenCustomer1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "checkIn", ci.toString(),
                                "checkOut", ci.plusDays(3).toString(),
                                "roomCount", 2,
                                "guestNotes", "Can phong tang cao"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.booking.roomCount").value(2))
                .andExpect(jsonPath("$.booking.totalPrice").value(19200000L));

        
        // FR-93: Kiem tra thong bao cap nhat da duoc luu
        long initialCount = notificationRepository
                .findByUserIdOrderByCreatedAtDesc(customer1.getId())
                .stream()
                .filter(n -> bookingId.equals(n.getBookingId()))
                .filter(n -> "BOOKING_UPDATED".equals(n.getType()))
                .count();

        assertEquals(1L, initialCount);

        // FR-93: Chi thay doi ghi chu dat phong
        mockMvc.perform(put("/api/bookings/{id}/modify", bookingId)
                .header("Authorization", tokenCustomer1)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "guestNotes", "Can phong yen tinh"
                ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.booking.specialRequests")
                        .value("Can phong yen tinh"));

        long afterChange = notificationRepository
                .findByUserIdOrderByCreatedAtDesc(customer1.getId())
                .stream()
                .filter(n -> bookingId.equals(n.getBookingId()))
                .filter(n -> "BOOKING_UPDATED".equals(n.getType()))
                .count();

        assertEquals(initialCount + 1, afterChange);

        // FR-93: Gui lai thong tin khong thay doi
        mockMvc.perform(put("/api/bookings/{id}/modify", bookingId)
                .header("Authorization", tokenCustomer1)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "guestNotes", "Can phong yen tinh"
                ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        long afterRepeat = notificationRepository
                .findByUserIdOrderByCreatedAtDesc(customer1.getId())
                .stream()
                .filter(n -> bookingId.equals(n.getBookingId()))
                .filter(n -> "BOOKING_UPDATED".equals(n.getType()))
                .count();

        // Khong duoc tao thong bao trung
        assertEquals(afterChange, afterRepeat);
    }

    @Test
    void fr40AndFr77AndFr78CheckInCollectPaymentAndCheckOut() throws Exception {
        Booking booking = new Booking();
        booking.setBookingId("HB-B20001");
        booking.setUserId(customer1.getId());
        booking.setHotelId(hotelBudget.getId());
        booking.setHotelName(hotelBudget.getName());
        booking.setRoom(standardRoom);
        booking.setRoomType(standardRoom.getRoomType());
        booking.setRoomCount(1);
        booking.setCheckIn(LocalDate.now());
        booking.setCheckOut(LocalDate.now().plusDays(2));
        booking.setTotalPrice(1600000L);
        booking.setStatus(Booking.BookingStatus.CONFIRMED);
        booking.setPaymentMethod("CASH_ON_ARRIVAL");
        booking.setPaymentStatus("UNPAID");
        booking.setGuestName("Khach B2");
        booking.setGuestEmail("b2c1@test.vn");
        booking.setGuestPhone("0901000001");
        booking = bookingRepository.save(booking);

        // Cannot check-out before check-in
        mockMvc.perform(patch("/api/staff/bookings/{id}/check-out", booking.getBookingId())
                        .header("Authorization", tokenStaff))
                .andExpect(status().isConflict());

        // Check-in works from CONFIRMED
        mockMvc.perform(patch("/api/staff/bookings/{id}/check-in", booking.getBookingId())
                        .header("Authorization", tokenStaff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.booking.status").value("CHECKED_IN"));

        // Collect cash payment at front desk (FR-40)
        mockMvc.perform(post("/api/staff/bookings/{id}/collect-payment", booking.getBookingId())
                        .header("Authorization", tokenStaff)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"paymentMethod\":\"CASH_ON_ARRIVAL\",\"note\":\"Thu du tien mat\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payment.status").value("SUCCESS"))
                .andExpect(jsonPath("$.booking.paymentStatus").value("PAID"));

        // Check-out transitions CHECKED_IN -> COMPLETED
        mockMvc.perform(patch("/api/staff/bookings/{id}/check-out", booking.getBookingId())
                        .header("Authorization", tokenStaff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.booking.status").value("COMPLETED"));
    }

    @Test
    void fr69RoomStatusAcceptsQueryParamAndJsonBody() throws Exception {
        mockMvc.perform(patch("/api/rooms/{id}/status", standardRoom.getId())
                        .header("Authorization", tokenAdmin)
                        .param("status", "MAINTENANCE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("MAINTENANCE"));

        mockMvc.perform(patch("/api/rooms/{id}/status", standardRoom.getId())
                        .header("Authorization", tokenAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"AVAILABLE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("AVAILABLE"));
    }

    @Test
    void fr88AndFr90StatisticsCustomersAndCsvExport() throws Exception {
        Booking b1 = new Booking();
        b1.setBookingId("HB-ST01");
        b1.setUserId(customer1.getId());
        b1.setHotelId(hotelBudget.getId());
        b1.setHotelName(hotelBudget.getName());
        b1.setRoomType("Standard Cozy");
        b1.setRoomCount(1);
        b1.setCheckIn(LocalDate.now());
        b1.setCheckOut(LocalDate.now().plusDays(1));
        b1.setTotalPrice(800000L);
        b1.setStatus(Booking.BookingStatus.CONFIRMED);
        b1.setGuestName("Khach B2 Mot");
        b1.setGuestEmail("b2c1@test.vn");
        b1.setGuestPhone("0901000001");
        bookingRepository.save(b1);

        mockMvc.perform(get("/api/admin/statistics/customers")
                        .header("Authorization", tokenAdmin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalUsers").isNumber())
                .andExpect(jsonPath("$.topCustomers").isArray());

        MvcResult csvRes = mockMvc.perform(get("/api/admin/statistics/export")
                        .param("format", "csv")
                        .header("Authorization", tokenAdmin))
                .andExpect(status().isOk())
                .andReturn();
        String contentType = csvRes.getResponse().getContentType();
        assertNotNull(contentType);
        assertTrue(contentType.contains("text/csv"));
        String csvBody = csvRes.getResponse().getContentAsString();
        assertTrue(csvBody.contains("Tổng doanh thu"));
    }

    @Test
    void aiStaffConversationMessagesRequiresStaffAndAccess() throws Exception {
        AiConversation conv = new AiConversation("sess-b2-test-1", customer1.getId(), "Ho tro dat phong");
        conv.setStatus("HANDOFF");
        conv.setAssignedStaffId(staff.getId());
        conv = conversationRepository.save(conv);

        AiMessage msg = new AiMessage(conv.getId(), "USER", "Cho toi hoi chinh sach huy phong", "GENERAL_FAQ", null);
        messageRepository.save(msg);

        // Customer blocked
        mockMvc.perform(get("/api/ai/staff/conversations/{id}/messages", conv.getId())
                        .header("Authorization", tokenCustomer1))
                .andExpect(status().isForbidden());

        // Assigned staff succeeds
        mockMvc.perform(get("/api/ai/staff/conversations/{id}/messages", conv.getId())
                        .header("Authorization", tokenStaff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].content").value("Cho toi hoi chinh sach huy phong"));
    }

    @Test
    void frTech09RateLimitFilterBlocksBurstRequests() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(true, 2);
        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/auth/login");
            req.setRemoteAddr("10.0.0.50");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertEquals(200, res.getStatus());
        }

        MockHttpServletRequest blockedReq = new MockHttpServletRequest("POST", "/api/auth/login");
        blockedReq.setRemoteAddr("10.0.0.50");
        MockHttpServletResponse blockedRes = new MockHttpServletResponse();
        filter.doFilter(blockedReq, blockedRes, new MockFilterChain());
        assertEquals(429, blockedRes.getStatus());
    }
}
