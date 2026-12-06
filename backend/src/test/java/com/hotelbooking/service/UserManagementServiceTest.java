
package com.hotelbooking.service;

import com.hotelbooking.dto.UpdateUserRoleRequest;
import com.hotelbooking.dto.UpdateUserRequest;
import com.hotelbooking.dto.UserSummaryResponse;
import com.hotelbooking.model.User;
import com.hotelbooking.repository.UserRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UserManagementServiceTest {

    private UserRepository repository;
    private UserManagementService service;
    private User user;

    @BeforeEach
    void setUp() {

        repository = mock(UserRepository.class);
        service = new UserManagementService(repository);

        user = new User(
                "usr_test_01",
                "Nguyen Van A",
                "customer@example.com",
                "hashed_password",
                "0901234567",
                "USER"
        );

        user.setId(1L);
        user.setActive(true);
    }

    // FR-81: Cap nhat thong tin hop le
    @Test
    void shouldUpdateUserSuccessfully() {

        when(repository.findById(1L))
                .thenReturn(Optional.of(user));

        when(repository.save(any(User.class)))
                .thenAnswer(invocation ->
                        invocation.getArgument(0));

        UpdateUserRequest request =
                new UpdateUserRequest(
                        "Nguyen Van B",
                        "0987654321"
                );

        UserSummaryResponse result =
                service.updateUser(1L, request)
                        .orElseThrow();

        assertEquals("Nguyen Van B", result.name());
        assertEquals("0987654321", result.phone());
        assertEquals("customer@example.com", result.email());
        assertEquals("USER", result.role());
    }

    // FR-81: Tu choi so dien thoai khong co chu so
    @Test
    void shouldRejectPhoneWithoutDigits() {

        when(repository.findById(1L))
                .thenReturn(Optional.of(user));

        assertThrows(
                IllegalArgumentException.class,
                () -> service.updateUser(
                        1L,
                        new UpdateUserRequest(null, "-------")
                )
        );

        verify(repository, never()).save(any(User.class));
    }

    // FR-81: Tu choi so dien thoai qua it chu so
    @Test
    void shouldRejectPhoneWithTooFewDigits() {

        when(repository.findById(1L))
                .thenReturn(Optional.of(user));

        assertThrows(
                IllegalArgumentException.class,
                () -> service.updateUser(
                        1L,
                        new UpdateUserRequest(null, "123----")
                )
        );

        verify(repository, never()).save(any(User.class));
    }

    // FR-81: Tu choi ten rong
    @Test
    void shouldRejectBlankName() {

        when(repository.findById(1L))
                .thenReturn(Optional.of(user));

        assertThrows(
                IllegalArgumentException.class,
                () -> service.updateUser(
                        1L,
                        new UpdateUserRequest("   ", null)
                )
        );

        verify(repository, never()).save(any(User.class));
    }

    // FR-82: Khoa tai khoan
    @Test
    void shouldLockUserAccount() {

        when(repository.findById(1L))
                .thenReturn(Optional.of(user));

        when(repository.save(any(User.class)))
                .thenAnswer(invocation ->
                        invocation.getArgument(0));

        UserSummaryResponse result =
                service.changeUserStatus(1L, false, 99L)
                        .orElseThrow();

        assertFalse(result.active());
        assertFalse(user.isActive());

        verify(repository).save(user);
    }

    // FR-82: Mo khoa tai khoan
    @Test
    void shouldUnlockUserAccount() {

        user.setActive(false);

        when(repository.findById(1L))
                .thenReturn(Optional.of(user));

        when(repository.save(any(User.class)))
                .thenAnswer(invocation ->
                        invocation.getArgument(0));

        UserSummaryResponse result =
                service.changeUserStatus(1L, true, 99L)
                        .orElseThrow();

        assertTrue(result.active());
        assertTrue(user.isActive());

        verify(repository).save(user);
    }

    // FR-82: Ngan ADMIN tu khoa tai khoan
    @Test
    void shouldPreventAdminFromLockingSelf() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.changeUserStatus(
                        99L, false, 99L
                )
        );

        verifyNoInteractions(repository);
    }

    // FR-82: Tai khoan khong ton tai
    @Test
    void shouldReturnEmptyForMissingAccount() {

        when(repository.findById(100L))
                .thenReturn(Optional.empty());

        assertTrue(
                service.changeUserStatus(
                        100L, false, 99L
                ).isEmpty()
        );

        verify(repository, never()).save(any(User.class));
    }
    // FR-83: Thay doi vai tro thanh STAFF
    @Test
    void shouldUpdateUserRoleSuccessfully() {

        when(repository.findById(1L))
                .thenReturn(Optional.of(user));

        when(repository.save(any(User.class)))
                .thenAnswer(invocation ->
                        invocation.getArgument(0));

        UpdateUserRoleRequest request =
                new UpdateUserRoleRequest();

        request.setRole("STAFF");

        UserSummaryResponse result =
                service.updateUserRole(1L, request, 99L)
                        .orElseThrow();

        assertEquals("STAFF", result.role());
        assertEquals("STAFF", user.getRole());

        verify(repository).save(user);
    }

    // FR-83: Chuan hoa vai tro
    @Test
    void shouldNormalizeUserRole() {

        when(repository.findById(1L))
                .thenReturn(Optional.of(user));

        when(repository.save(any(User.class)))
                .thenAnswer(invocation ->
                        invocation.getArgument(0));

        UpdateUserRoleRequest request =
                new UpdateUserRoleRequest();

        request.setRole("  manager  ");

        UserSummaryResponse result =
                service.updateUserRole(1L, request, 99L)
                        .orElseThrow();

        assertEquals("MANAGER", result.role());
    }

    // FR-83: Tu choi vai tro khong hop le
    @Test
    void shouldRejectInvalidRole() {

        UpdateUserRoleRequest request =
                new UpdateUserRoleRequest();

        request.setRole("SUPERADMIN");

        assertThrows(
                IllegalArgumentException.class,
                () -> service.updateUserRole(
                        1L, request, 99L
                )
        );

        verifyNoInteractions(repository);
    }

    // FR-83: Tu choi vai tro rong
    @Test
    void shouldRejectBlankRole() {

        UpdateUserRoleRequest request =
                new UpdateUserRoleRequest();

        request.setRole("   ");

        assertThrows(
                IllegalArgumentException.class,
                () -> service.updateUserRole(
                        1L, request, 99L
                )
        );

        verifyNoInteractions(repository);
    }

    // FR-83: Ngan ADMIN tu ha quyen
    @Test
    void shouldPreventAdminFromChangingOwnRole() {

        user.setRole("ADMIN");

        when(repository.findById(1L))
                .thenReturn(Optional.of(user));

        UpdateUserRoleRequest request =
                new UpdateUserRoleRequest();

        request.setRole("USER");

        assertThrows(
                IllegalArgumentException.class,
                () -> service.updateUserRole(
                        1L, request, 1L
                )
        );

        assertEquals("ADMIN", user.getRole());

        verify(repository, never())
                .save(any(User.class));
    }

    // FR-83: Tai khoan can phan quyen khong ton tai
    @Test
    void shouldRejectRoleUpdateForMissingUser() {

        when(repository.findById(100L))
                .thenReturn(Optional.empty());

        UpdateUserRoleRequest request =
                new UpdateUserRoleRequest();

        request.setRole("STAFF");

        assertTrue(
                service.updateUserRole(
                        100L, request, 99L
                ).isEmpty()
        );

        verify(repository, never())
                .save(any(User.class));
    }
}
