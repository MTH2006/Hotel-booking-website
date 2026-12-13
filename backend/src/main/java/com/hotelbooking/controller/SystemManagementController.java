package com.hotelbooking.controller;

import com.hotelbooking.model.User;
import com.hotelbooking.security.AccessControlService;
import com.hotelbooking.service.SystemManagementService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.Optional;

/**
 * Admin-only read-only monitoring and backup status API for HESTORA System Management.
 * Intentionally excludes any SQL execution or direct database table CRUD endpoints.
 */
@RestController
@RequestMapping("/api/admin/system")
@CrossOrigin(origins = {"http://localhost:3000", "http://localhost:5173", "http://localhost:5174"})
public class SystemManagementController {

    private final AccessControlService accessControl;
    private final SystemManagementService systemService;

    public SystemManagementController(
            AccessControlService accessControl,
            SystemManagementService systemService) {
        this.accessControl = accessControl;
        this.systemService = systemService;
    }

    private User requireAdmin(String authorization) {
        Optional<User> userOpt = accessControl.authenticate(authorization);
        if (userOpt.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Yêu cầu đăng nhập phiên hợp lệ.");
        }
        User user = userOpt.get();
        if (!accessControl.isAdmin(user)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Chỉ Administrator (ADMIN) được phép truy cập System Management.");
        }
        return user;
    }

    @GetMapping("/database/status")
    public ResponseEntity<Map<String, Object>> getDatabaseStatus(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        requireAdmin(authorization);
        return ResponseEntity.ok(systemService.getDatabaseStatus());
    }

    @GetMapping("/database/statistics")
    public ResponseEntity<Map<String, Object>> getDatabaseStatistics(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        requireAdmin(authorization);
        return ResponseEntity.ok(systemService.getDatabaseStatistics());
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> getSystemHealth(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        requireAdmin(authorization);
        return ResponseEntity.ok(systemService.getSystemHealth());
    }

    @GetMapping("/backups")
    public ResponseEntity<Map<String, Object>> getBackups(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        requireAdmin(authorization);
        return ResponseEntity.ok(systemService.getBackupsOverview());
    }

    @PostMapping("/backups")
    public ResponseEntity<Map<String, Object>> createBackup(
            @RequestBody(required = false) Map<String, String> body,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        User admin = requireAdmin(authorization);
        String note = body != null ? body.getOrDefault("note", "") : "";
        return ResponseEntity.ok(systemService.createBackup(admin, note));
    }
}
