package com.hotelbooking.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Dịch vụ gửi email giao dịch qua SMTP (cấu hình hoàn toàn qua Environment Variables).
 * Không hardcode thông tin đăng nhập SMTP và tuyệt đối không ghi mã OTP vào log.
 */
@Service
public class EmailService {

    private static final Logger log = LoggerFactory.getLogger(EmailService.class);
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 15_000;

    private static final String DEFAULT_BANNER_URL =
            "https://images.unsplash.com/photo-1566073771259-6a8506099945?auto=format&fit=crop&w=1200&q=80";

    private final String host;
    private final int port;
    private final String username;
    private final String password;
    private final String fromAddress;
    private final String fromName;
    private final boolean starttls;
    private final boolean ssl;
    private final boolean dryRun;
    private final String bannerUrl;

    @Autowired
    public EmailService(
            @Value("${app.mail.host:}") String host,
            @Value("${app.mail.port:587}") int port,
            @Value("${app.mail.username:}") String username,
            @Value("${app.mail.password:}") String password,
            @Value("${app.mail.from:}") String fromAddress,
            @Value("${app.mail.from-name:HESTORA Hotel Booking}") String fromName,
            @Value("${app.mail.starttls:true}") boolean starttls,
            @Value("${app.mail.ssl:false}") boolean ssl,
            @Value("${app.mail.dry-run:false}") boolean dryRun,
            @Value("${app.mail.banner-url:}") String bannerUrl) {
        this.host = host != null ? host.trim() : "";
        this.port = port;
        this.username = username != null ? username.trim() : "";
        this.password = password != null ? password : "";
        this.fromAddress = (fromAddress != null && !fromAddress.isBlank()) ? fromAddress.trim() : this.username;
        this.fromName = (fromName != null && !fromName.isBlank()) ? fromName.trim() : "HESTORA Hotel Booking";
        this.starttls = starttls;
        this.ssl = ssl;
        this.dryRun = dryRun;
        this.bannerUrl = (bannerUrl != null && bannerUrl.trim().startsWith("https://"))
                ? bannerUrl.trim()
                : DEFAULT_BANNER_URL;
    }

    public EmailService(
            String host,
            int port,
            String username,
            String password,
            String fromAddress,
            String fromName,
            boolean starttls,
            boolean ssl,
            boolean dryRun) {
        this(host, port, username, password, fromAddress, fromName, starttls, ssl, dryRun, DEFAULT_BANNER_URL);
    }

    public void sendVerificationOtpEmail(String recipientEmail, String recipientName, String otpCode, int ttlMinutes) {
        sendPurposeOtpEmail(recipientEmail, recipientName, otpCode, ttlMinutes, "EMAIL_VERIFICATION", null);
    }

    public void sendPurposeOtpEmail(
            String recipientEmail,
            String recipientName,
            String otpCode,
            int ttlMinutes,
            String purpose,
            String contextDetail) {
        if (recipientEmail == null || recipientEmail.isBlank()) {
            throw new IllegalArgumentException("Email người nhận không hợp lệ.");
        }

        String normalizedPurpose = purpose != null ? purpose.trim().toUpperCase() : "EMAIL_VERIFICATION";
        String subject = switch (normalizedPurpose) {
            case "CHANGE_PASSWORD" -> "Mã OTP xác nhận đổi mật khẩu HESTORA";
            case "RESET_PASSWORD" -> "Mã OTP đặt lại mật khẩu HESTORA";
            case "PAYMENT" -> "Mã OTP xác nhận thanh toán HESTORA";
            default -> "Xác thực tài khoản HESTORA";
        };
        String htmlBody = buildPurposeOtpEmailHtml(recipientName, otpCode, ttlMinutes, normalizedPurpose, contextDetail);

        if (dryRun) {
            log.info("Dry-run mode active: skipped SMTP dispatch for purpose={}.", normalizedPurpose);
            return;
        }

        if (host.isBlank()) {
            throw new IllegalStateException("Hệ thống chưa cấu hình máy chủ SMTP (SMTP_HOST). Không thể gửi email xác thực.");
        }

        String sender = !fromAddress.isBlank() ? fromAddress : "no-reply@hestora.local";
        sendSmtpHtmlMail(sender, recipientEmail.trim(), subject, htmlBody);
        log.info("Dispatched OTP email purpose={} via SMTP host={}:{}", normalizedPurpose, host, port);
    }

    protected void sendSmtpHtmlMail(String from, String to, String subject, String htmlBody) {
        try (Socket rawSocket = createInitialSocket()) {
            rawSocket.setSoTimeout(READ_TIMEOUT_MS);
            Socket activeSocket = rawSocket;

            BufferedReader reader = new BufferedReader(new InputStreamReader(activeSocket.getInputStream(), StandardCharsets.US_ASCII));
            BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(activeSocket.getOutputStream(), StandardCharsets.US_ASCII));

            expectCode(readResponse(reader), 220, "SMTP greeting");
            sendCommand(writer, "EHLO hestora.local");
            expectCode(readResponse(reader), 250, "EHLO");

            if (starttls && !ssl) {
                sendCommand(writer, "STARTTLS");
                expectCode(readResponse(reader), 220, "STARTTLS");
                SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
                SSLSocket tlsSocket = (SSLSocket) factory.createSocket(activeSocket, host, port, true);
                tlsSocket.startHandshake();
                activeSocket = tlsSocket;
                reader = new BufferedReader(new InputStreamReader(activeSocket.getInputStream(), StandardCharsets.US_ASCII));
                writer = new BufferedWriter(new OutputStreamWriter(activeSocket.getOutputStream(), StandardCharsets.US_ASCII));
                sendCommand(writer, "EHLO hestora.local");
                expectCode(readResponse(reader), 250, "EHLO after STARTTLS");
            }

            if (!username.isBlank()) {
                sendCommand(writer, "AUTH LOGIN");
                expectCode(readResponse(reader), 334, "AUTH LOGIN");
                sendCommand(writer, Base64.getEncoder().encodeToString(username.getBytes(StandardCharsets.UTF_8)));
                expectCode(readResponse(reader), 334, "AUTH username");
                sendCommand(writer, Base64.getEncoder().encodeToString(password.getBytes(StandardCharsets.UTF_8)));
                expectCode(readResponse(reader), 235, "AUTH password");
            }

            sendCommand(writer, "MAIL FROM:<" + sanitizeHeaderAddr(from) + ">");
            expectCode(readResponse(reader), 250, "MAIL FROM");

            sendCommand(writer, "RCPT TO:<" + sanitizeHeaderAddr(to) + ">");
            expectCode(readResponse(reader), 250, "RCPT TO");

            sendCommand(writer, "DATA");
            expectCode(readResponse(reader), 354, "DATA");

            String mimeMessage = buildMimeMessage(from, to, subject, htmlBody);
            writer.write(mimeMessage);
            writer.write("\r\n.\r\n");
            writer.flush();
            expectCode(readResponse(reader), 250, "Message delivery");

            sendCommand(writer, "QUIT");
            readResponse(reader);
        } catch (IOException ex) {
            throw new IllegalStateException("Không thể kết nối máy chủ email SMTP để gửi mã OTP: " + ex.getMessage(), ex);
        }
    }

    private Socket createInitialSocket() throws IOException {
        if (ssl) {
            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            SSLSocket sslSocket = (SSLSocket) factory.createSocket();
            sslSocket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            sslSocket.startHandshake();
            return sslSocket;
        }
        Socket socket = new Socket();
        socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
        return socket;
    }

    private String buildMimeMessage(String from, String to, String subject, String htmlBody) {
        String encodedFromName = "=?UTF-8?B?" + Base64.getEncoder().encodeToString(fromName.getBytes(StandardCharsets.UTF_8)) + "?=";
        String encodedSubject = "=?UTF-8?B?" + Base64.getEncoder().encodeToString(subject.getBytes(StandardCharsets.UTF_8)) + "?=";
        String encodedHtml = Base64.getMimeEncoder(76, "\r\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(htmlBody.getBytes(StandardCharsets.UTF_8));

        return "From: " + encodedFromName + " <" + sanitizeHeaderAddr(from) + ">\r\n"
                + "To: <" + sanitizeHeaderAddr(to) + ">\r\n"
                + "Subject: " + encodedSubject + "\r\n"
                + "MIME-Version: 1.0\r\n"
                + "Content-Type: text/html; charset=UTF-8\r\n"
                + "Content-Transfer-Encoding: base64\r\n"
                + "\r\n"
                + encodedHtml;
    }

    private void sendCommand(BufferedWriter writer, String cmd) throws IOException {
        writer.write(cmd);
        writer.write("\r\n");
        writer.flush();
    }

    private String readResponse(BufferedReader reader) throws IOException {
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            sb.append(line).append('\n');
            if (line.length() < 4 || line.charAt(3) == ' ') {
                break;
            }
        }
        return sb.toString();
    }

    private void expectCode(String response, int expectedCode, String step) {
        if (response == null || response.length() < 3) {
            throw new IllegalStateException("SMTP phản hồi không hợp lệ tại bước " + step);
        }
        int actual;
        try {
            actual = Integer.parseInt(response.substring(0, 3));
        } catch (NumberFormatException ex) {
            throw new IllegalStateException("SMTP mã trạng thái không hợp lệ tại bước " + step);
        }
        if (actual != expectedCode && !(expectedCode == 250 && actual >= 200 && actual < 300)) {
            throw new IllegalStateException("SMTP từ chối yêu cầu tại bước " + step + " (mã " + actual + ")");
        }
    }

    private String sanitizeHeaderAddr(String value) {
        return value.replaceAll("[\\r\\n<>]", "").trim();
    }

    public String buildOtpEmailHtml(String recipientName, String otpCode, int ttlMinutes) {
        return buildPurposeOtpEmailHtml(recipientName, otpCode, ttlMinutes, "EMAIL_VERIFICATION", null);
    }

    public String buildPurposeOtpEmailHtml(
            String recipientName,
            String otpCode,
            int ttlMinutes,
            String purpose,
            String contextDetail) {
        String safeName = escapeHtml(recipientName != null && !recipientName.isBlank() ? recipientName : "Quý khách");
        String safeOtp = escapeHtml(otpCode != null ? otpCode.trim() : "");
        String safeBannerUrl = escapeHtml(bannerUrl);
        String digitCells = buildOtpDigitCellsHtml(safeOtp);
        String normalizedPurpose = purpose != null ? purpose.trim().toUpperCase() : "EMAIL_VERIFICATION";

        String headingText = switch (normalizedPurpose) {
            case "CHANGE_PASSWORD" -> "XÁC NHẬN ĐỔI MẬT KHẨU";
            case "RESET_PASSWORD" -> "ĐẶT LẠI MẬT KHẨU";
            case "PAYMENT" -> "XÁC NHẬN THANH TOÁN HESTORA";
            default -> "XÁC THỰC TÀI KHOẢN HESTORA";
        };
        String actionPhrase = switch (normalizedPurpose) {
            case "CHANGE_PASSWORD" -> "hoàn tất yêu cầu thay đổi mật khẩu tài khoản tại hệ thống HESTORA";
            case "RESET_PASSWORD" -> "xác nhận yêu cầu đặt lại mật khẩu tài khoản HESTORA";
            case "PAYMENT" -> {
                String detail = (contextDetail != null && !contextDetail.isBlank())
                        ? " cho giao dịch <strong style=\"color:#0f1d38;\">" + escapeHtml(contextDetail.trim()) + "</strong>"
                        : "";
                yield "xác nhận thanh toán" + detail + " tại hệ thống HESTORA";
            }
            default -> "hoàn tất xác thực tài khoản tại hệ thống HESTORA";
        };

        return """
                <!DOCTYPE html>
                <html lang="vi">
                <head>
                  <meta charset="UTF-8">
                  <meta name="viewport" content="width=device-width, initial-scale=1.0">
                  <title>%s</title>
                  <style>
                    @media only screen and (max-width: 520px) {
                      .hestora-card-pad { padding: 20px 16px !important; }
                      .hestora-banner-wrap { padding: 16px 16px 0 !important; }
                      .hestora-banner-img { height: 150px !important; }
                      .hestora-otp-cell { width: 38px !important; height: 48px !important; line-height: 48px !important; font-size: 22px !important; }
                      .hestora-otp-gap { width: 5px !important; }
                    }
                  </style>
                </head>
                <body style="margin:0;padding:0;background-color:#f3f1ec;font-family:'Segoe UI',Roboto,'Helvetica Neue',Arial,sans-serif;color:#1e293b;-webkit-text-size-adjust:100%%;-ms-text-size-adjust:100%%;">
                  <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" border="0" style="background-color:#f3f1ec;padding:28px 12px;">
                    <tr>
                      <td align="center">
                        <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" border="0" style="max-width:600px;background-color:#ffffff;border:1px solid #e5e0d5;border-radius:16px;overflow:hidden;box-shadow:0 12px 32px rgba(15,29,56,0.08);">
                          <!-- 1. NAVY BLUE HEADER & GOLD LOGO -->
                          <tr>
                            <td style="padding:18px 24px;background-color:#0f1d38;">
                              <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" border="0">
                                <tr>
                                  <td align="left" valign="middle">
                                    <table role="presentation" cellspacing="0" cellpadding="0" border="0">
                                      <tr>
                                        <td align="center" valign="middle" style="width:38px;height:38px;border-radius:9px;background-color:#16294d;border:1.5px solid #c9a55b;color:#d9b86c;font-family:Georgia,'Times New Roman',serif;font-size:20px;font-weight:700;text-align:center;line-height:38px;">
                                          H
                                        </td>
                                        <td style="padding-left:12px;" valign="middle">
                                          <div style="font-family:Georgia,'Times New Roman',serif;font-size:18px;font-weight:700;letter-spacing:3.2px;color:#ffffff;line-height:1.15;">HESTORA</div>
                                          <div style="font-size:9px;font-weight:600;letter-spacing:1.8px;text-transform:uppercase;color:#c9a55b;margin-top:3px;">LUXURY HOTEL BOOKING SYSTEM</div>
                                        </td>
                                      </tr>
                                    </table>
                                  </td>
                                  <td align="right" valign="middle">
                                    <span style="display:inline-block;padding:5px 11px;border-radius:999px;background-color:#172a4f;border:1px solid #2b416d;font-size:10px;font-weight:700;letter-spacing:1px;text-transform:uppercase;color:#e2e8f0;white-space:nowrap;">
                                      <span style="color:#d9b86c;">&#9679;</span> VIP SECURITY
                                    </span>
                                  </td>
                                </tr>
                              </table>
                            </td>
                          </tr>

                          <!-- 2. COASTAL LUXURY RESORT BANNER -->
                          <tr>
                            <td class="hestora-banner-wrap" style="padding:22px 26px 0;background-color:#ffffff;">
                              <img class="hestora-banner-img" src="%s" alt="HESTORA Luxury Coastal Resort" width="548" style="display:block;width:100%%;max-width:548px;height:185px;object-fit:cover;border-radius:12px;border:0;outline:none;text-decoration:none;">
                            </td>
                          </tr>

                          <!-- 3-8. MAIN BODY -->
                          <tr>
                            <td class="hestora-card-pad" align="center" style="padding:24px 32px 28px;background-color:#ffffff;">
                              <!-- 3. Centered Security Icon -->
                              <div style="display:inline-block;width:44px;height:44px;border-radius:11px;background-color:#fbf6eb;border:1px solid #ead8b1;color:#b98d3e;font-size:20px;font-weight:700;line-height:44px;text-align:center;margin-bottom:16px;">
                                &#128737;
                              </div>

                              <!-- 4. Title -->
                              <h1 style="margin:0 0 12px;font-family:Georgia,'Times New Roman',serif;font-size:25px;font-weight:700;letter-spacing:0.6px;color:#0f1d38;line-height:1.3;text-transform:uppercase;">
                                %s
                              </h1>

                              <!-- 5. Greeting & Concise Instruction -->
                              <p style="margin:0 0 24px;font-size:14.5px;line-height:1.65;color:#475569;max-width:440px;">
                                Kính chào <strong style="color:#0f1d38;">%s</strong>, vui lòng nhập mã OTP 6 chữ số dưới đây để %s.
                              </p>

                              <!-- 6 & 7. OTP Area (6 Light Boxes + 5-Minute Expiry Pill) -->
                              <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" border="0" style="background-color:#faf9f6;border:1px solid #ece8df;border-radius:14px;">
                                <tr>
                                  <td align="center" style="padding:20px 14px;">
                                    <div style="margin:0 0 14px;font-size:10.5px;font-weight:700;letter-spacing:1.6px;text-transform:uppercase;color:#78716c;">
                                      MÃ XÁC THỰC MỘT LẦN (OTP)
                                    </div>

                                    <table role="presentation" align="center" cellspacing="0" cellpadding="0" border="0" style="margin:0 auto;">
                                      <tr>
                                        %s
                                      </tr>
                                    </table>

                                    <div style="margin-top:16px;">
                                      <span style="display:inline-block;padding:6px 15px;border-radius:999px;background-color:#fbf4e4;border:1px solid #ebd7ac;font-size:12.5px;color:#7a5c22;line-height:1.4;">
                                        &#9201; Mã có hiệu lực trong <strong style="color:#5c4314;">%d phút</strong>
                                      </span>
                                    </div>
                                  </td>
                                </tr>
                              </table>

                              <!-- 8. Security Warning Box -->
                              <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" border="0" style="margin-top:20px;background-color:#f7f6f3;border:1px solid #e6e2da;border-radius:12px;">
                                <tr>
                                  <td valign="top" style="padding:14px 16px;font-size:12.5px;line-height:1.6;color:#525866;text-align:left;">
                                    <strong style="color:#0f1d38;">&#9432; Lưu ý bảo mật:</strong> Vì lý do bảo mật, tuyệt đối không chia sẻ mã OTP này với bất kỳ ai kể cả nhân viên HESTORA. Nếu Quý khách không thực hiện yêu cầu này, vui lòng bỏ qua email.
                                  </td>
                                </tr>
                              </table>
                            </td>
                          </tr>

                          <!-- 9. NAVY BLUE FOOTER -->
                          <tr>
                            <td align="center" style="padding:22px 24px;background-color:#0f1d38;text-align:center;">
                              <div style="font-size:12.5px;font-weight:700;letter-spacing:1.6px;text-transform:uppercase;color:#d9b86c;margin-bottom:6px;">
                                HESTORA LUXURY HOTEL &amp; RESORT
                              </div>
                              <div style="font-size:12px;color:#cbd5e1;line-height:1.5;margin-bottom:6px;">
                                Hỗ trợ lễ tân 24/7: <a href="mailto:concierge@hestora.com" style="color:#ffffff;text-decoration:none;font-weight:600;">concierge@hestora.com</a>
                              </div>
                              <div style="font-size:11px;color:#7c8aa6;line-height:1.4;">
                                © 2026 HESTORA. Bảo lưu mọi quyền.
                              </div>
                            </td>
                          </tr>
                        </table>
                      </td>
                    </tr>
                  </table>
                </body>
                </html>
                """.formatted(headingText, safeBannerUrl, headingText, safeName, actionPhrase, digitCells, ttlMinutes);
    }

    private String buildOtpDigitCellsHtml(String safeOtp) {
        StringBuilder cells = new StringBuilder();
        for (int i = 0; i < safeOtp.length(); i++) {
            if (i > 0) {
                cells.append("<td class=\"hestora-otp-gap\" style=\"width:8px;font-size:0;line-height:0;\">&nbsp;</td>");
            }
            char ch = safeOtp.charAt(i);
            cells.append("<td class=\"hestora-otp-cell\" align=\"center\" valign=\"middle\" style=\"width:48px;height:56px;background-color:#ffffff;border:1.5px solid #dfd9ce;border-radius:10px;color:#0f1d38;font-family:'Segoe UI',Roboto,Arial,sans-serif;font-size:27px;font-weight:800;text-align:center;vertical-align:middle;line-height:56px;box-shadow:0 2px 8px rgba(15,29,56,0.06);\">")
                 .append(ch)
                 .append("</td>");
        }
        return cells.toString();
    }

    private String escapeHtml(String value) {
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
