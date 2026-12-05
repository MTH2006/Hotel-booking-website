
package com.hotelbooking.controller;

import com.hotelbooking.dto.CreateSupportRequest;
import com.hotelbooking.model.SupportRequest;
import com.hotelbooking.service.SupportRequestService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SupportRequestControllerTest {

    private SupportRequestService supportRequestService;
    private SupportRequestController controller;

    @BeforeEach
    void setUp() {
        supportRequestService = mock(SupportRequestService.class);
        controller = new SupportRequestController(
                supportRequestService
        );
    }

    // FR-94: Gui yeu cau ho tro thanh cong
    @Test
    void shouldCreateSupportRequestSuccessfully() {

        CreateSupportRequest request = createValidRequest();

        SupportRequest saved = new SupportRequest();
        saved.setId(7L);
        saved.setStatus("PENDING");

        when(supportRequestService.createSupportRequest(
                any(SupportRequest.class)))
                .thenReturn(saved);

        ResponseEntity<Map<String, Object>> response =
                controller.createSupportRequest(request);

        assertEquals(201, response.getStatusCode().value());
        assertNotNull(response.getBody());
        assertEquals(true, response.getBody().get("success"));
        assertEquals(7L, response.getBody().get("requestId"));
        assertEquals("PENDING", response.getBody().get("status"));

        verify(supportRequestService)
                .createSupportRequest(any(SupportRequest.class));
    }

    // FR-94: Tu choi du lieu khong hop le
    @Test
    void shouldRejectInvalidSupportRequest() {

        CreateSupportRequest request =
                new CreateSupportRequest(
                        "Nguyen Van A",
                        "invalid-email",
                        "Ho tro dat phong",
                        "Toi can ho tro."
                );

        when(supportRequestService.createSupportRequest(
                any(SupportRequest.class)))
                .thenThrow(new IllegalArgumentException(
                        "Email lien he khong hop le."
                ));

        ResponseEntity<Map<String, Object>> response =
                controller.createSupportRequest(request);

        assertEquals(400, response.getStatusCode().value());
        assertNotNull(response.getBody());
        assertEquals(false, response.getBody().get("success"));
    }

    // FR-94: Khong tiet lo thong tin khach hang
    @Test
    void shouldNotExposeCustomerDataInResponse() {

        SupportRequest saved = new SupportRequest();
        saved.setId(8L);
        saved.setCustomerName("Nguyen Van A");
        saved.setCustomerEmail("customer@example.com");

        when(supportRequestService.createSupportRequest(
                any(SupportRequest.class)))
                .thenReturn(saved);

        ResponseEntity<Map<String, Object>> response =
                controller.createSupportRequest(
                        createValidRequest()
                );

        assertEquals(201, response.getStatusCode().value());
        assertNotNull(response.getBody());

        assertFalse(response.getBody().containsKey("customerEmail"));
        assertFalse(response.getBody().containsKey("customerName"));
        assertFalse(response.getBody().containsKey("messageContent"));
        assertFalse(response.getBody().containsKey("responseMessage"));
    }

    // FR-94: Kiem tra chuyen du lieu DTO sang Entity
    @Test
    void shouldMapOnlyAllowedFields() {

        SupportRequest saved = new SupportRequest();
        saved.setId(9L);

        when(supportRequestService.createSupportRequest(
                any(SupportRequest.class)))
                .thenReturn(saved);

        controller.createSupportRequest(createValidRequest());

        ArgumentCaptor<SupportRequest> captor =
                ArgumentCaptor.forClass(SupportRequest.class);

        verify(supportRequestService)
                .createSupportRequest(captor.capture());

        SupportRequest captured = captor.getValue();

        assertEquals("Nguyen Van A",
                captured.getCustomerName());

        assertEquals("customer@example.com",
                captured.getCustomerEmail());

        assertEquals("Ho tro dat phong",
                captured.getSubject());

        assertEquals("Toi can ho tro don dat phong.",
                captured.getMessage());

        assertNull(captured.getId());
        assertNull(captured.getResponseMessage());
        assertNull(captured.getResolvedAt());
    }

    // FR-94: Tu choi request null
    @Test
    void shouldRejectNullRequest() {

        ResponseEntity<Map<String, Object>> response =
                controller.createSupportRequest(null);

        assertEquals(400, response.getStatusCode().value());

        verifyNoInteractions(supportRequestService);
    }

    // Du lieu kiem thu
    private CreateSupportRequest createValidRequest() {

        return new CreateSupportRequest(
                "Nguyen Van A",
                "customer@example.com",
                "Ho tro dat phong",
                "Toi can ho tro don dat phong."
        );
    }
}
