package com.hotelbooking.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EmailServiceTemplateTest {

    @Test
    void buildOtpEmailHtmlRendersMinimalistNavyGoldIvoryTemplate() {
        EmailService service = new EmailService("localhost", 1025, "", "", "no-reply@hestora.local", "HESTORA", false, false, true);
        String html = service.buildOtpEmailHtml("Nguyễn Minh <Test>", "482915", 5);

        assertTrue(html.contains("XÁC THỰC TÀI KHOẢN HESTORA"));
        assertTrue(html.contains("LUXURY HOTEL BOOKING SYSTEM"));
        assertTrue(html.contains("MÃ XÁC THỰC MỘT LẦN (OTP)"));
        assertTrue(html.contains("https://images.unsplash.com/"));
        assertTrue(html.contains("Nguyễn Minh &lt;Test&gt;"));
        assertTrue(html.contains("5 phút"));
        assertTrue(html.contains("concierge@hestora.com"));
        assertTrue(html.contains("Lưu ý bảo mật"));
        assertTrue(html.contains("#0f1d38"));
        assertTrue(html.contains("#ffffff"));

        // Each digit rendered in its own light-background box
        for (char digit : "482915".toCharArray()) {
            assertTrue(html.contains(">" + digit + "</td>"), "Missing individual cell for digit " + digit);
        }
    }
}
