package com.hotelbooking.controller;

import com.hotelbooking.model.Room;
import com.hotelbooking.model.User;
import com.hotelbooking.security.AccessControlService;
import com.hotelbooking.service.RoomService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api")
@CrossOrigin(origins = "*")
public class RoomController {

    private final RoomService roomService;
    private final AccessControlService accessControl;

    public RoomController(RoomService roomService, AccessControlService accessControl) {
        this.roomService = roomService;
        this.accessControl = accessControl;
    }

    // FR-63 & FR-15..FR-18: Lấy danh sách hạng phòng theo khách sạn (hỗ trợ lọc & kiểm tra ngày)
    @GetMapping("/hotels/{hotelId}/rooms")
    public ResponseEntity<?> getRoomsByHotel(
            @PathVariable Long hotelId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkIn,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkOut,
            @RequestParam(required = false) Integer guests,
            @RequestParam(required = false) Long minPrice,
            @RequestParam(required = false) Long maxPrice,
            @RequestParam(required = false) String bedType,
            @RequestParam(required = false) String amenity) {

        boolean hasFilter = checkIn != null || checkOut != null || guests != null
                || minPrice != null || maxPrice != null
                || (bedType != null && !bedType.isBlank())
                || (amenity != null && !amenity.isBlank());
        if (hasFilter) {
            return ResponseEntity.ok(roomService.searchAndFilterRooms(
                    hotelId, null, checkIn, checkOut, guests, minPrice, maxPrice, bedType, amenity));
        }
        return ResponseEntity.ok(roomService.getRoomsByHotel(hotelId));
    }

    // FR-15 & FR-16: Tìm kiếm và lọc phòng khả dụng toàn hệ thống
    @GetMapping("/rooms/search")
    public ResponseEntity<List<Map<String, Object>>> searchRooms(
            @RequestParam(required = false) Long hotelId,
            @RequestParam(required = false) String destination,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkIn,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkOut,
            @RequestParam(required = false) Integer guests,
            @RequestParam(required = false) Long minPrice,
            @RequestParam(required = false) Long maxPrice,
            @RequestParam(required = false) String bedType,
            @RequestParam(required = false) String amenity) {
        return ResponseEntity.ok(roomService.searchAndFilterRooms(
                hotelId, destination, checkIn, checkOut, guests, minPrice, maxPrice, bedType, amenity));
    }

    // FR-18: Kiểm tra tình trạng phòng trống theo khoảng ngày & số lượng phòng
    @GetMapping("/rooms/{id}/availability")
    public ResponseEntity<Map<String, Object>> checkAvailability(
            @PathVariable Long id,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkIn,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkOut,
            @RequestParam(defaultValue = "1") int roomCount) {
        return ResponseEntity.ok(roomService.checkRoomAvailability(id, checkIn, checkOut, roomCount));
    }

    // FR-17 & FR-64: Lấy chi tiết 1 hạng phòng
    @GetMapping("/rooms/{id}")
    public ResponseEntity<Room> getRoomById(@PathVariable Long id) {
        return roomService.getRoomById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    // Admin/Staff lấy tất cả phòng across mọi khách sạn
    @GetMapping("/rooms")
    public ResponseEntity<?> getAllRooms(@RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> user = accessControl.authenticate(authorization);
        if (user.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (!accessControl.isStaffOrAdmin(user.get())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        return ResponseEntity.ok(roomService.getAllRooms());
    }

    // FR-63, FR-65, FR-66: Thêm mới hạng phòng (Admin / Manager)
    @PostMapping("/hotels/{hotelId}/rooms")
    public ResponseEntity<?> createRoom(
            @PathVariable Long hotelId,
            @RequestBody Room room,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> user = accessControl.authenticate(authorization);
        if (user.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (!accessControl.isManagerOrAdmin(user.get())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        Room saved = roomService.createRoom(hotelId, room);
        return ResponseEntity.status(HttpStatus.CREATED).body(saved);
    }

    // FR-64, FR-65, FR-67, FR-68: Cập nhật thông tin hạng phòng
    @PutMapping({"/rooms/{id}", "/hotels/rooms/{id}"})
    public ResponseEntity<?> updateRoom(
            @PathVariable Long id,
            @RequestBody Room update,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> user = accessControl.authenticate(authorization);
        if (user.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (!accessControl.isManagerOrAdmin(user.get())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        return ResponseEntity.ok(roomService.updateRoom(id, update));
    }

    // FR-69: Cập nhật trạng thái hoạt động của phòng (hỗ trợ cả ?status= và JSON body {status})
    @PatchMapping("/rooms/{id}/status")
    public ResponseEntity<?> updateRoomStatus(
            @PathVariable Long id,
            @RequestParam(required = false) String status,
            @RequestBody(required = false) Map<String, String> body,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> user = accessControl.authenticate(authorization);
        if (user.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (!accessControl.isStaffOrAdmin(user.get())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        String effectiveStatus = (status != null && !status.isBlank())
                ? status
                : (body != null ? body.get("status") : null);
        return ResponseEntity.ok(roomService.updateRoomStatus(id, effectiveStatus));
    }

    // FR-70: Xóa hoặc ngừng kinh doanh hạng phòng
    @DeleteMapping({"/rooms/{id}", "/hotels/rooms/{id}"})
    public ResponseEntity<Void> deleteRoom(
            @PathVariable Long id,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Optional<User> user = accessControl.authenticate(authorization);
        if (user.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (!accessControl.isManagerOrAdmin(user.get())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        roomService.deleteRoom(id);
        return ResponseEntity.noContent().build();
    }
}
