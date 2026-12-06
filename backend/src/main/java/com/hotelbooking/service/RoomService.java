package com.hotelbooking.service;

import com.hotelbooking.model.Hotel;
import com.hotelbooking.model.Room;
import com.hotelbooking.repository.BookingRepository;
import com.hotelbooking.repository.HotelRepository;
import com.hotelbooking.repository.RoomRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * FR-15, FR-16, FR-17, FR-18, FR-63..FR-70:
 * Service quản lý loại phòng, lọc theo tiêu chí và kiểm tra tình trạng phòng trống theo ngày.
 */
@Service
public class RoomService {

    private static final Set<String> VALID_ROOM_STATUSES = Set.of(
            "AVAILABLE", "BOOKED", "OCCUPIED", "CLEANING", "MAINTENANCE", "DIRTY"
    );

    private final RoomRepository roomRepository;
    private final HotelRepository hotelRepository;
    private final BookingRepository bookingRepository;

    public RoomService(
            RoomRepository roomRepository,
            HotelRepository hotelRepository,
            BookingRepository bookingRepository) {
        this.roomRepository = roomRepository;
        this.hotelRepository = hotelRepository;
        this.bookingRepository = bookingRepository;
    }

    public List<Room> getRoomsByHotel(Long hotelId) {
        return roomRepository.findByHotelId(hotelId);
    }

    public List<Room> getAllRooms() {
        return roomRepository.findAll();
    }

    public Optional<Room> getRoomById(Long id) {
        return roomRepository.findById(id);
    }

    // FR-15 & FR-16: Tìm & lọc loại phòng theo ngày nhận/trả, giá, sức chứa, loại giường, tiện ích
    public List<Map<String, Object>> searchAndFilterRooms(
            Long hotelId,
            String destination,
            LocalDate checkIn,
            LocalDate checkOut,
            Integer guests,
            Long minPrice,
            Long maxPrice,
            String bedType,
            String amenity) {

        LocalDate effectiveIn = checkIn != null ? checkIn : LocalDate.now().plusDays(1);
        LocalDate effectiveOut = (checkOut != null && checkOut.isAfter(effectiveIn)) ? checkOut : effectiveIn.plusDays(1);
        long nights = Math.max(1, ChronoUnit.DAYS.between(effectiveIn, effectiveOut));

        List<Hotel> candidateHotels;
        if (hotelId != null) {
            candidateHotels = hotelRepository.findById(hotelId).map(List::of).orElse(List.of());
        } else if (destination != null && !destination.isBlank()) {
            candidateHotels = hotelRepository.searchHotels(destination.trim());
        } else {
            candidateHotels = hotelRepository.findAll();
        }

        List<Map<String, Object>> results = new ArrayList<>();
        for (Hotel hotel : candidateHotels) {
            if (Boolean.FALSE.equals(hotel.getActive())) continue;
            List<Room> rooms = roomRepository.findByHotelId(hotel.getId());
            for (Room room : rooms) {
                if (Boolean.FALSE.equals(room.getIsActive())) continue;
                if ("MAINTENANCE".equalsIgnoreCase(room.getStatus())) continue;
                if (guests != null && guests > 0 && room.getCapacity() != null && room.getCapacity() < guests) continue;
                if (minPrice != null && room.getPricePerNight() != null && room.getPricePerNight() < minPrice) continue;
                if (maxPrice != null && room.getPricePerNight() != null && room.getPricePerNight() > maxPrice) continue;
                if (bedType != null && !bedType.isBlank()) {
                    String bt = room.getBedType() != null ? room.getBedType().toLowerCase() : "";
                    if (!bt.contains(bedType.trim().toLowerCase())) continue;
                }
                if (amenity != null && !amenity.isBlank()) {
                    String am = room.getAmenities() != null ? room.getAmenities().toLowerCase() : "";
                    if (!am.contains(amenity.trim().toLowerCase())) continue;
                }

                long booked = bookingRepository.countOverlappingBookings(hotel.getId(), room.getRoomType(), effectiveIn, effectiveOut);
                int totalRooms = room.getTotalRooms() != null ? room.getTotalRooms() : 10;
                int available = Math.max(0, totalRooms - (int) booked);
                if (checkIn != null && checkOut != null && available <= 0) {
                    continue;
                }

                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", room.getId());
                item.put("hotelId", hotel.getId());
                item.put("hotelName", hotel.getName());
                item.put("city", hotel.getCity());
                item.put("roomType", room.getRoomType());
                item.put("pricePerNight", room.getPricePerNight());
                item.put("estimatedTotal", (room.getPricePerNight() != null ? room.getPricePerNight() : 0L) * nights);
                item.put("nights", nights);
                item.put("capacity", room.getCapacity());
                item.put("areaSqm", room.getAreaSqm());
                item.put("bedType", room.getBedType());
                item.put("amenities", room.getAmenities());
                item.put("imageUrl", room.getImageUrl());
                item.put("description", room.getDescription());
                item.put("status", room.getStatus());
                item.put("totalRooms", totalRooms);
                item.put("availableRooms", available);
                results.add(item);
            }
        }
        return results;
    }

    // FR-18: Kiểm tra tình trạng phòng trống theo khoảng ngày và số lượng phòng yêu cầu
    public Map<String, Object> checkRoomAvailability(Long roomId, LocalDate checkIn, LocalDate checkOut, int requestedRooms) {
        Room room = roomRepository.findById(roomId)
                .orElseThrow(() -> new NoSuchElementException("Không tìm thấy loại phòng với ID: " + roomId));

        if (checkIn == null || checkOut == null || !checkOut.isAfter(checkIn)) {
            throw new IllegalArgumentException("Ngày nhận và trả phòng không hợp lệ.");
        }
        if (requestedRooms <= 0) {
            throw new IllegalArgumentException("Số lượng phòng yêu cầu phải lớn hơn 0.");
        }

        long nights = Math.max(1, ChronoUnit.DAYS.between(checkIn, checkOut));
        int totalRooms = room.getTotalRooms() != null ? room.getTotalRooms() : 10;
        long booked = bookingRepository.countOverlappingBookings(room.getHotelId(), room.getRoomType(), checkIn, checkOut);
        int availableRooms = Math.max(0, totalRooms - (int) booked);
        boolean activeAndReady = !Boolean.FALSE.equals(room.getIsActive())
                && !"MAINTENANCE".equalsIgnoreCase(room.getStatus());
        boolean available = activeAndReady && availableRooms >= requestedRooms;

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("roomId", room.getId());
        res.put("hotelId", room.getHotelId());
        res.put("roomType", room.getRoomType());
        res.put("status", room.getStatus());
        res.put("isActive", room.getIsActive());
        res.put("totalRooms", totalRooms);
        res.put("bookedRooms", booked);
        res.put("availableRooms", availableRooms);
        res.put("requestedRooms", requestedRooms);
        res.put("available", available);
        res.put("nights", nights);
        res.put("pricePerNight", room.getPricePerNight());
        res.put("estimatedTotal", (room.getPricePerNight() != null ? room.getPricePerNight() : 0L) * nights * requestedRooms);
        return res;
    }

    // FR-63..FR-68: Thêm mới loại phòng có kiểm tra dữ liệu hợp lệ
    @Transactional
    public Room createRoom(Long hotelId, Room room) {
        if (hotelId == null || !hotelRepository.existsById(hotelId)) {
            throw new NoSuchElementException("Không tìm thấy khách sạn với ID: " + hotelId);
        }
        validateRoomInput(room, true);
        room.setId(null);
        room.setHotelId(hotelId);
        if (room.getStatus() == null || room.getStatus().isBlank()) room.setStatus("AVAILABLE");
        if (room.getIsActive() == null) room.setIsActive(true);
        if (room.getCapacity() == null) room.setCapacity(2);
        if (room.getTotalRooms() == null) room.setTotalRooms(10);
        return roomRepository.save(room);
    }

    @Transactional
    public Room updateRoom(Long id, Room update) {
        Room existing = roomRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Không tìm thấy loại phòng với ID: " + id));
        validateRoomInput(update, false);

        if (update.getRoomType() != null && !update.getRoomType().isBlank()) existing.setRoomType(update.getRoomType().trim());
        if (update.getPricePerNight() != null) existing.setPricePerNight(update.getPricePerNight());
        if (update.getCapacity() != null) existing.setCapacity(update.getCapacity());
        if (update.getTotalRooms() != null) existing.setTotalRooms(update.getTotalRooms());
        if (update.getAreaSqm() != null) existing.setAreaSqm(update.getAreaSqm());
        if (update.getBedType() != null) existing.setBedType(update.getBedType());
        if (update.getAmenities() != null) existing.setAmenities(update.getAmenities());
        if (update.getImageUrl() != null) existing.setImageUrl(update.getImageUrl());
        if (update.getStatus() != null && !update.getStatus().isBlank()) {
            String normalized = update.getStatus().trim().toUpperCase();
            if (!VALID_ROOM_STATUSES.contains(normalized)) {
                throw new IllegalArgumentException("Trạng thái phòng không hợp lệ: " + normalized);
            }
            existing.setStatus(normalized);
        }
        if (update.getIsActive() != null) existing.setIsActive(update.getIsActive());
        if (update.getDescription() != null) existing.setDescription(update.getDescription());

        return roomRepository.save(existing);
    }

    // FR-69: Cập nhật tình trạng phòng
    @Transactional
    public Room updateRoomStatus(Long id, String status) {
        if (status == null || status.isBlank()) {
            throw new IllegalArgumentException("Trạng thái phòng không được để trống.");
        }
        String normalized = status.trim().toUpperCase();
        if (!VALID_ROOM_STATUSES.contains(normalized)) {
            throw new IllegalArgumentException("Trạng thái phòng không hợp lệ: " + normalized);
        }
        Room existing = roomRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Không tìm thấy loại phòng với ID: " + id));
        existing.setStatus(normalized);
        return roomRepository.save(existing);
    }

    // FR-70: Ngừng cung cấp / xóa loại phòng
    @Transactional
    public void deleteRoom(Long id) {
        Room existing = roomRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Không tìm thấy loại phòng với ID: " + id));
        roomRepository.delete(existing);
    }

    private void validateRoomInput(Room room, boolean isCreate) {
        if (room == null) {
            throw new IllegalArgumentException("Thông tin loại phòng không hợp lệ.");
        }
        if (isCreate && (room.getRoomType() == null || room.getRoomType().isBlank())) {
            throw new IllegalArgumentException("Tên loại phòng không được để trống.");
        }
        if ((isCreate && room.getPricePerNight() == null)
                || (room.getPricePerNight() != null && room.getPricePerNight() <= 0)) {
            throw new IllegalArgumentException("Giá phòng mỗi đêm phải lớn hơn 0.");
        }
        if (room.getCapacity() != null && room.getCapacity() <= 0) {
            throw new IllegalArgumentException("Sức chứa phòng phải lớn hơn 0.");
        }
        if (room.getTotalRooms() != null && room.getTotalRooms() <= 0) {
            throw new IllegalArgumentException("Số lượng phòng phải lớn hơn 0.");
        }
    }
}
