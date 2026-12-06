package com.hotelbooking.dto;

public class AuthResponse {
    private boolean success;
    private String token;
    private UserDto user;
    private String message;
    private Boolean verificationRequired;
    private String verificationToken;
    private String maskedEmail;
    private Integer expiresInSeconds;
    private Integer resendCooldownSeconds;
    private Boolean emailVerified;
    private Integer remainingAttempts;
    private Long retryAfterSeconds;
    private String code;

    public AuthResponse() {}

    public AuthResponse(boolean success, String token, UserDto user) {
        this(success, token, user, null);
    }

    public AuthResponse(boolean success, String token, UserDto user, String message) {
        this.success = success;
        this.token = token;
        this.user = user;
        this.message = message;
    }

    public boolean isSuccess() { return success; }
    public void setSuccess(boolean success) { this.success = success; }

    public String getToken() { return token; }
    public void setToken(String token) { this.token = token; }

    public UserDto getUser() { return user; }
    public void setUser(UserDto user) { this.user = user; }

    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }

    public Boolean getVerificationRequired() { return verificationRequired; }
    public void setVerificationRequired(Boolean verificationRequired) { this.verificationRequired = verificationRequired; }

    public String getVerificationToken() { return verificationToken; }
    public void setVerificationToken(String verificationToken) { this.verificationToken = verificationToken; }

    public String getMaskedEmail() { return maskedEmail; }
    public void setMaskedEmail(String maskedEmail) { this.maskedEmail = maskedEmail; }

    public Integer getExpiresInSeconds() { return expiresInSeconds; }
    public void setExpiresInSeconds(Integer expiresInSeconds) { this.expiresInSeconds = expiresInSeconds; }

    public Integer getResendCooldownSeconds() { return resendCooldownSeconds; }
    public void setResendCooldownSeconds(Integer resendCooldownSeconds) { this.resendCooldownSeconds = resendCooldownSeconds; }

    public Boolean getEmailVerified() { return emailVerified; }
    public void setEmailVerified(Boolean emailVerified) { this.emailVerified = emailVerified; }

    public Integer getRemainingAttempts() { return remainingAttempts; }
    public void setRemainingAttempts(Integer remainingAttempts) { this.remainingAttempts = remainingAttempts; }

    public Long getRetryAfterSeconds() { return retryAfterSeconds; }
    public void setRetryAfterSeconds(Long retryAfterSeconds) { this.retryAfterSeconds = retryAfterSeconds; }

    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }

    public static class UserDto {
        private String id;
        private String name;
        private String email;
        private String role;

        public UserDto(String id, String name, String email, String role) {
            this.id = id;
            this.name = name;
            this.email = email;
            this.role = role;
        }

        public String getId() { return id; }
        public String getName() { return name; }
        public String getEmail() { return email; }
        public String getRole() { return role; }
    }
}
