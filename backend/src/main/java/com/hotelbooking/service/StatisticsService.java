package com.hotelbooking.service;

import com.hotelbooking.model.Booking;
import com.hotelbooking.model.Hotel;
import com.hotelbooking.model.Room;
import com.hotelbooking.model.User;
import com.hotelbooking.repository.BookingRepository;
import com.hotelbooking.repository.HotelRepository;
import com.hotelbooking.repository.RoomRepository;
import com.hotelbooking.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class StatisticsService {

    private final BookingRepository bookingRepository;
    private final HotelRepository hotelRepository;
    private final RoomRepository roomRepository;
    private final UserRepository userRepository;

    public StatisticsService(
            BookingRepository bookingRepository,
            HotelRepository hotelRepository,
            RoomRepository roomRepository) {
        this(bookingRepository, hotelRepository, roomRepository, Optional.empty());
    }

    @Autowired
    public StatisticsService(
            BookingRepository bookingRepository,
            HotelRepository hotelRepository,
            RoomRepository roomRepository,
            Optional<UserRepository> userRepository) {
        this.bookingRepository = bookingRepository;
        this.hotelRepository = hotelRepository;
        this.roomRepository = roomRepository;
        this.userRepository = userRepository.orElse(null);
    }

    // FR-85: Thống kê tổng doanh thu
    public Map<String, Object> getRevenueStatistics() {
        List<Booking> bookings = bookingRepository.findAll();
        long totalRevenue = bookings.stream()
                .filter(b -> !"CANCELLED".equals(b.getStatus()))
                .mapToLong(b -> b.getTotalPrice() != null ? b.getTotalPrice() : 0L)
                .sum();

        LocalDate today = LocalDate.now();
        LocalDate thirtyDaysAgo = today.minusDays(30);

        long monthlyRevenue = bookings.stream()
                .filter(b -> !"CANCELLED".equals(b.getStatus()) && b.getCreatedAt() != null && b.getCreatedAt().toLocalDate().isAfter(thirtyDaysAgo))
                .mapToLong(b -> b.getTotalPrice() != null ? b.getTotalPrice() : 0L)
                .sum();

        Map<String, Object> res = new HashMap<>();
        res.put("totalRevenue", totalRevenue);
        res.put("monthlyRevenue", monthlyRevenue);
        res.put("currency", "VND");
        return res;
    }

    // FR-86: Thống kê đơn theo trạng thái
    public Map<String, Long> getBookingsByStatus() {
        List<Booking> bookings = bookingRepository.findAll();
        Map<String, Long> counts = new HashMap<>();
        counts.put("TOTAL", (long) bookings.size());
        counts.put("CONFIRMED", bookings.stream().filter(b -> "CONFIRMED".equals(b.getStatus())).count());
        counts.put("CHECKED_IN", bookings.stream().filter(b -> "CHECKED_IN".equals(b.getStatus())).count());
        counts.put("COMPLETED", bookings.stream().filter(b -> "COMPLETED".equals(b.getStatus())).count());
        counts.put("CANCELLED", bookings.stream().filter(b -> "CANCELLED".equals(b.getStatus())).count());
        counts.put("PENDING", bookings.stream().filter(b -> "PENDING".equals(b.getStatus())).count());
        return counts;
    }

    // FR-87: Thống kê tỷ lệ lấp đầy phòng (Occupancy rate)
    public Map<String, Object> getOccupancyRate() {
        List<Room> allRooms = roomRepository.findAll();
        long totalRoomsCount = allRooms.stream()
                .mapToLong(r -> r.getTotalRooms() != null ? r.getTotalRooms() : 10)
                .sum();

        LocalDate today = LocalDate.now();
        List<Booking> activeBookings = bookingRepository.findAll().stream()
                .filter(b -> !"CANCELLED".equals(b.getStatus()))
                .filter(b -> (b.getCheckIn() != null && !b.getCheckIn().isAfter(today)) && 
                             (b.getCheckOut() != null && b.getCheckOut().isAfter(today)))
                .toList();

        long occupiedRooms = activeBookings.stream()
                .mapToLong(b -> b.getRoomCount() != null ? b.getRoomCount() : 1L)
                .sum();
        double rate = (totalRoomsCount > 0) ? ((double) occupiedRooms / totalRoomsCount) * 100.0 : 0.0;

        Map<String, Object> res = new HashMap<>();
        res.put("totalRooms", totalRoomsCount);
        res.put("occupiedRooms", occupiedRooms);
        res.put("occupancyRatePercent", Math.round(rate * 10.0) / 10.0);
        return res;
    }

    // FR-88: Báo cáo top khách sạn có doanh thu cao nhất
    public List<Map<String, Object>> getTopRevenueHotels() {
        List<Booking> bookings = bookingRepository.findAll().stream()
                .filter(b -> !"CANCELLED".equals(b.getStatus()))
                .toList();

        Map<Long, Long> revenueByHotel = bookings.stream()
                .filter(b -> b.getHotelId() != null)
                .collect(Collectors.groupingBy(
                        Booking::getHotelId,
                        Collectors.summingLong(b -> b.getTotalPrice() != null ? b.getTotalPrice() : 0L)
                ));

        List<Hotel> hotels = hotelRepository.findAll();
        Map<Long, Hotel> hotelMap = hotels.stream().collect(Collectors.toMap(Hotel::getId, h -> h));

        List<Map<String, Object>> result = new ArrayList<>();
        revenueByHotel.entrySet().stream()
                .sorted(Map.Entry.<Long, Long>comparingByValue().reversed())
                .limit(5)
                .forEach(entry -> {
                    Map<String, Object> item = new HashMap<>();
                    Long hId = entry.getKey();
                    Hotel h = hotelMap.get(hId);
                    item.put("hotelId", hId);
                    item.put("hotelName", h != null ? h.getName() : "Khách sạn #" + hId);
                    item.put("city", h != null ? h.getCity() : "");
                    item.put("totalRevenue", entry.getValue());
                    result.add(item);
                });

        return result;
    }

    // FR-89: Báo cáo hạng phòng được đặt nhiều nhất
    public List<Map<String, Object>> getTopBookedRoomTypes() {
        List<Booking> bookings = bookingRepository.findAll().stream()
                .filter(b -> !"CANCELLED".equals(b.getStatus()) && b.getRoomType() != null)
                .toList();

        Map<String, Long> countByType = bookings.stream()
                .collect(Collectors.groupingBy(Booking::getRoomType, Collectors.counting()));

        List<Map<String, Object>> result = new ArrayList<>();
        countByType.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(5)
                .forEach(entry -> {
                    Map<String, Object> item = new HashMap<>();
                    item.put("roomType", entry.getKey());
                    item.put("bookingCount", entry.getValue());
                    result.add(item);
                });

        return result;
    }

    // FR-88: Thống kê khách hàng (tổng tài khoản, khách quay lại, top chi tiêu)
    public Map<String, Object> getCustomerStatistics() {
        List<User> users = userRepository != null ? userRepository.findAll() : List.of();
        long totalUsers = users.size();
        long customerAccounts = users.stream()
                .filter(u -> "USER".equalsIgnoreCase(u.getRole()) || "CUSTOMER".equalsIgnoreCase(u.getRole()))
                .count();
        long staffAccounts = users.stream()
                .filter(u -> "STAFF".equalsIgnoreCase(u.getRole()) || "MANAGER".equalsIgnoreCase(u.getRole()))
                .count();
        long adminAccounts = users.stream()
                .filter(u -> "ADMIN".equalsIgnoreCase(u.getRole()))
                .count();

        List<Booking> activeBookings = bookingRepository.findAll().stream()
                .filter(b -> !"CANCELLED".equalsIgnoreCase(b.getStatus()))
                .toList();

        Map<String, List<Booking>> byCustomerKey = new HashMap<>();
        for (Booking b : activeBookings) {
            String key = b.getGuestEmail() != null && !b.getGuestEmail().isBlank()
                    ? b.getGuestEmail().trim().toLowerCase()
                    : (b.getUserId() != null ? "user#" + b.getUserId() : "guest#" + b.getId());
            byCustomerKey.computeIfAbsent(key, k -> new ArrayList<>()).add(b);
        }

        long repeatCustomers = byCustomerKey.values().stream()
                .filter(list -> list.size() >= 2)
                .count();

        List<Map<String, Object>> topCustomers = byCustomerKey.entrySet().stream()
                .map(entry -> {
                    List<Booking> list = entry.getValue();
                    long totalSpent = list.stream()
                            .mapToLong(b -> b.getTotalPrice() != null ? b.getTotalPrice() : 0L)
                            .sum();
                    Booking sample = list.get(0);
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("email", sample.getGuestEmail() != null ? sample.getGuestEmail() : entry.getKey());
                    row.put("guestName", sample.getGuestName() != null ? sample.getGuestName() : "Khách hàng");
                    row.put("bookingCount", list.size());
                    row.put("totalSpent", totalSpent);
                    return row;
                })
                .sorted((a, b) -> Long.compare(
                        ((Number) b.get("totalSpent")).longValue(),
                        ((Number) a.get("totalSpent")).longValue()))
                .limit(5)
                .toList();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("totalUsers", totalUsers);
        result.put("customerAccounts", customerAccounts);
        result.put("staffAccounts", staffAccounts);
        result.put("adminAccounts", adminAccounts);
        result.put("uniqueBookingCustomers", byCustomerKey.size());
        result.put("repeatCustomers", repeatCustomers);
        result.put("topCustomers", topCustomers);
        return result;
    }

    // FR-90: Xuất báo cáo tổng hợp
    public Map<String, Object> getComprehensiveReport() {
        Map<String, Object> report = new HashMap<>();
        report.put("generatedAt", LocalDate.now());
        report.put("revenue", getRevenueStatistics());
        report.put("bookingCounts", getBookingsByStatus());
        report.put("occupancy", getOccupancyRate());
        report.put("customers", getCustomerStatistics());
        report.put("topHotels", getTopRevenueHotels());
        report.put("topRoomTypes", getTopBookedRoomTypes());
        return report;
    }

    // FR-90: Xuất báo cáo CSV tải xuống (bao gồm BOM UTF-8)
    public String generateCsvReport() {
        Map<String, Object> report = getComprehensiveReport();
        @SuppressWarnings("unchecked")
        Map<String, Object> revenue = (Map<String, Object>) report.get("revenue");
        @SuppressWarnings("unchecked")
        Map<String, Long> bookingCounts = (Map<String, Long>) report.get("bookingCounts");
        @SuppressWarnings("unchecked")
        Map<String, Object> occupancy = (Map<String, Object>) report.get("occupancy");
        @SuppressWarnings("unchecked")
        Map<String, Object> customers = (Map<String, Object>) report.get("customers");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> topHotels = (List<Map<String, Object>>) report.get("topHotels");

        StringBuilder sb = new StringBuilder("\uFEFF");
        sb.append("Nhóm,Chỉ tiêu,Giá trị\n");
        sb.append("Báo cáo,Ngày xuất,").append(LocalDate.now()).append("\n");
        sb.append("Doanh thu,Tổng doanh thu (VND),").append(revenue.get("totalRevenue")).append("\n");
        sb.append("Doanh thu,Doanh thu 30 ngày (VND),").append(revenue.get("monthlyRevenue")).append("\n");
        bookingCounts.forEach((status, count) ->
                sb.append("Đơn đặt phòng,").append(escapeCsv(status)).append(",").append(count).append("\n"));
        sb.append("Phòng,Tổng số phòng,").append(occupancy.get("totalRooms")).append("\n");
        sb.append("Phòng,Phòng đang có khách,").append(occupancy.get("occupiedRooms")).append("\n");
        sb.append("Phòng,Tỷ lệ lấp đầy (%),").append(occupancy.get("occupancyRatePercent")).append("\n");
        sb.append("Khách hàng,Tổng tài khoản,").append(customers.get("totalUsers")).append("\n");
        sb.append("Khách hàng,Khách hàng đặt phòng,").append(customers.get("uniqueBookingCustomers")).append("\n");
        sb.append("Khách hàng,Khách hàng quay lại,").append(customers.get("repeatCustomers")).append("\n");
        if (!topHotels.isEmpty()) {
            sb.append("\nTop Khách sạn,Thành phố,Doanh thu (VND)\n");
            for (Map<String, Object> h : topHotels) {
                sb.append(escapeCsv(String.valueOf(h.get("hotelName")))).append(",")
                        .append(escapeCsv(String.valueOf(h.get("city")))).append(",")
                        .append(h.get("totalRevenue")).append("\n");
            }
        }
        return sb.toString();
    }

    private String escapeCsv(String value) {
        if (value == null) return "";
        String cleaned = value.replace("\"", "\"\"");
        return (cleaned.contains(",") || cleaned.contains("\n") || cleaned.contains("\""))
                ? "\"" + cleaned + "\""
                : cleaned;
    }
}

