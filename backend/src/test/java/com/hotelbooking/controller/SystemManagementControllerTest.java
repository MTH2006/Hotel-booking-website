package com.hotelbooking.controller;

import com.hotelbooking.model.User;
import com.hotelbooking.security.AccessControlService;
import com.hotelbooking.service.SystemManagementService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SystemManagementControllerTest {

    private AccessControlService accessControl;
    private SystemManagementService systemService;
    private SystemManagementController controller;

    private User adminUser;
    private User staffUser;
    private User customerUser;

    @BeforeEach
    void setUp() {
        accessControl = mock(AccessControlService.class);
        systemService = mock(SystemManagementService.class);
        controller = new SystemManagementController(accessControl, systemService);

        adminUser = new User("usr_admin", "Admin", "admin@hotelbooking.com", "hash", "0909999999", "ADMIN");
        staffUser = new User("usr_staff", "Staff", "staff@hotelbooking.com", "hash", "0908888888", "STAFF");
        customerUser = new User("usr_guest", "Customer", "guest@gmail.com", "hash", "0901234567", "CUSTOMER");
    }

    @Test
    void shouldRejectUnauthenticatedRequestsWith401() {
        when(accessControl.authenticate(null)).thenReturn(Optional.empty());

        assertEquals(HttpStatus.UNAUTHORIZED,
                assertThrows(ResponseStatusException.class, () -> controller.getDatabaseStatus(null)).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED,
                assertThrows(ResponseStatusException.class, () -> controller.getDatabaseStatistics(null)).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED,
                assertThrows(ResponseStatusException.class, () -> controller.getSystemHealth(null)).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED,
                assertThrows(ResponseStatusException.class, () -> controller.getBackups(null)).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED,
                assertThrows(ResponseStatusException.class, () -> controller.createBackup(null, null)).getStatusCode());

        verifyNoInteractions(systemService);
    }

    @Test
    void shouldRejectStaffAndCustomerWith403() {
        when(accessControl.authenticate("Bearer staff")).thenReturn(Optional.of(staffUser));
        when(accessControl.isAdmin(staffUser)).thenReturn(false);

        when(accessControl.authenticate("Bearer customer")).thenReturn(Optional.of(customerUser));
        when(accessControl.isAdmin(customerUser)).thenReturn(false);

        for (String token : new String[]{"Bearer staff", "Bearer customer"}) {
            assertEquals(HttpStatus.FORBIDDEN,
                    assertThrows(ResponseStatusException.class, () -> controller.getDatabaseStatus(token)).getStatusCode());
            assertEquals(HttpStatus.FORBIDDEN,
                    assertThrows(ResponseStatusException.class, () -> controller.getDatabaseStatistics(token)).getStatusCode());
            assertEquals(HttpStatus.FORBIDDEN,
                    assertThrows(ResponseStatusException.class, () -> controller.getSystemHealth(token)).getStatusCode());
            assertEquals(HttpStatus.FORBIDDEN,
                    assertThrows(ResponseStatusException.class, () -> controller.getBackups(token)).getStatusCode());
            assertEquals(HttpStatus.FORBIDDEN,
                    assertThrows(ResponseStatusException.class, () -> controller.createBackup(Map.of(), token)).getStatusCode());
        }

        verifyNoInteractions(systemService);
    }

    @Test
    void shouldAllowAdminToAccessAllSystemMonitoringEndpoints() {
        when(accessControl.authenticate("Bearer admin")).thenReturn(Optional.of(adminUser));
        when(accessControl.isAdmin(adminUser)).thenReturn(true);

        when(systemService.getDatabaseStatus()).thenReturn(Map.of("status", "ONLINE", "online", true));
        when(systemService.getDatabaseStatistics()).thenReturn(Map.of("totalTables", 16, "totalRecords", 42L));
        when(systemService.getSystemHealth()).thenReturn(Map.of("overallStatus", "HEALTHY"));
        when(systemService.getBackupsOverview()).thenReturn(Map.of("totalBackups", 1));
        when(systemService.createBackup(adminUser, "test")).thenReturn(Map.of("status", "SUCCESS"));

        ResponseEntity<Map<String, Object>> statusRes = controller.getDatabaseStatus("Bearer admin");
        ResponseEntity<Map<String, Object>> statsRes = controller.getDatabaseStatistics("Bearer admin");
        ResponseEntity<Map<String, Object>> healthRes = controller.getSystemHealth("Bearer admin");
        ResponseEntity<Map<String, Object>> backupsRes = controller.getBackups("Bearer admin");
        ResponseEntity<Map<String, Object>> createBackupRes = controller.createBackup(Map.of("note", "test"), "Bearer admin");

        assertEquals(200, statusRes.getStatusCode().value());
        assertEquals("ONLINE", statusRes.getBody().get("status"));
        assertEquals(200, statsRes.getStatusCode().value());
        assertEquals(16, statsRes.getBody().get("totalTables"));
        assertEquals(200, healthRes.getStatusCode().value());
        assertEquals("HEALTHY", healthRes.getBody().get("overallStatus"));
        assertEquals(200, backupsRes.getStatusCode().value());
        assertEquals(1, backupsRes.getBody().get("totalBackups"));
        assertEquals(200, createBackupRes.getStatusCode().value());
        assertEquals("SUCCESS", createBackupRes.getBody().get("status"));
    }
}
