package ru.memory.backend.service;

import ru.memory.backend.error.ApiError;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ru.memory.backend.dto.UserDto;
import ru.memory.backend.domain.Client;
import ru.memory.backend.domain.User;
import ru.memory.backend.repository.RefreshSessionRepository;
import ru.memory.backend.repository.ClientRepository;
import ru.memory.backend.repository.UserRepository;
import ru.memory.backend.util.PasswordUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Управление пользователями (только админ): список, смена роли,
 * сброс пароля, блокировка/разблокировка, редактирование профиля.
 */
@Service
public class UserService {

    private static final Set<String> ROLES = Set.of(
            User.ROLE_ADMIN, User.ROLE_MANAGER, User.ROLE_CLIENT);

    private final UserRepository userRepository;
    private final ClientRepository clientRepository;
    private final AuditService auditService;
    private final RefreshSessionRepository sessions;

    public UserService(UserRepository userRepository,
                       ClientRepository clientRepository,
                       AuditService auditService, RefreshSessionRepository sessions) {
        this.userRepository = userRepository;
        this.clientRepository = clientRepository;
        this.auditService = auditService;
        this.sessions = sessions;
    }

    // ================== Список ==================

    @Transactional(readOnly = true)
    public Map<String, Object> list(String search, String role, Boolean blocked,
                                    int page, int limit) {
        if (role != null && !role.isBlank() && !ROLES.contains(role.trim())) {
            throw ApiError.badRequest("Недопустимая роль. Допустимо: ADMIN, MANAGER, CLIENT");
        }
        Pageable pageable = PageRequest.of(page - 1, limit);
        Page<UserRepository.UserListItem> result = userRepository.searchUsers(
                (search == null || search.isBlank()) ? null : search.trim(),
                (role == null || role.isBlank()) ? null : role.trim(),
                blocked, pageable);

        List<Map<String, Object>> items = new ArrayList<>();
        for (UserRepository.UserListItem view : result.getContent()) {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", view.getUser().getId());
            json.put("login", view.getUser().getLogin());
            json.put("fullName", view.getUser().getFullName());
            json.put("role", view.getUser().getRole());
            json.put("blocked", view.getUser().isBlocked());
            json.put("phone", view.getClient() == null ? null : view.getClient().getPhone());
            json.put("email", view.getClient() == null ? null : view.getClient().getEmail());
            json.put("ordersCount", view.getOrdersCount());
            json.put("lastActionAt", OrderService.format(view.getLastActionAt()));
            items.add(json);
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("data", items);
        response.put("page", page);
        response.put("limit", limit);
        response.put("total", result.getTotalElements());
        response.put("totalPages", result.getTotalPages());
        return response;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> detail(int userId) {
        User user = requireUser(userId);
        Map<String, Object> json = AuthService.userJson(user);
        clientRepository.findByUserId(userId).ifPresent(client -> {
            json.put("phone", client.getPhone());
            json.put("email", client.getEmail());
            json.put("clientId", client.getId());
        });
        return json;
    }

    // ================== Смена роли ==================

    @Transactional
    public Map<String, Object> changeRole(User admin, int userId, UserDto.Role body) {
        String role = body.role();
        if (role == null || !ROLES.contains(role.trim())) {
            throw ApiError.badRequest("Укажите допустимую роль: ADMIN, MANAGER, CLIENT");
        }
        role = role.trim();
        User target = lockUser(userId);
        if (target.getId().equals(admin.getId()) && !User.ROLE_ADMIN.equals(role)) {
            throw ApiError.conflict(
                    "Нельзя понизить роль своей учётной записи: вы можете потерять доступ");
        }
        if (target.getRole().equals(role)) {
            throw ApiError.conflict("У пользователя уже установлена роль " + role);
        }
        String oldRole = target.getRole();
        target.setRole(role);
        userRepository.save(target);
        auditService.log(admin.getId(), "USER_ROLE_CHANGED", "USER", userId,
                "Роль пользователя " + target.getLogin() + ": " + oldRole + " -> " + role);
        return Map.of(
                "message", "Роль пользователя " + target.getLogin() + " изменена на " + role,
                "userId", userId, "role", role);
    }

    // ================== Сброс пароля ==================

    @Transactional
    public Map<String, Object> resetPassword(User admin, int userId, UserDto.Reset body) {
        User target = lockUser(userId);
        String newPassword = body == null ? null : body.newPassword();
        boolean generated = false;
        if (newPassword == null || newPassword.isBlank()) {
            newPassword = PasswordUtils.generateRandomPassword();
            generated = true;
        }
        if (newPassword.length() < 6 || newPassword.length() > 100) {
            throw ApiError.badRequest("Пароль должен быть от 6 до 100 символов");
        }
        target.setPassword(PasswordUtils.hashNewPassword(newPassword));
        target.setMustChangePassword(true);
        revokeSessions(target);
        userRepository.save(target);
        auditService.log(admin.getId(), "USER_PASSWORD_RESET", "USER", userId,
                "Сброс пароля пользователя " + target.getLogin());
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("message", generated
                ? "Пароль пользователя " + target.getLogin() + " сброшен, передайте ему новый пароль"
                : "Пароль пользователя " + target.getLogin() + " изменён");
        response.put("userId", userId);
        if (generated) response.put("newPassword", newPassword);
        return response;
    }

    // ================== Блокировка ==================

    @Transactional
    public Map<String, Object> changeBlocked(User admin, int userId, boolean blocked) {
        User target = lockUser(userId);
        if (target.getId().equals(admin.getId())) {
            throw ApiError.conflict(
                    "Нельзя заблокировать или разблокировать свою учётную запись");
        }
        if (target.isBlocked() == blocked) {
            throw ApiError.conflict(blocked
                    ? "Пользователь уже заблокирован"
                    : "Пользователь уже активен");
        }
        target.setBlocked(blocked);
        if (blocked) revokeSessions(target);
        userRepository.save(target);
        auditService.log(admin.getId(), blocked ? "USER_BLOCKED" : "USER_UNBLOCKED", "USER", userId,
                (blocked ? "Блокировка" : "Разблокировка") + " пользователя " + target.getLogin());
        return Map.of(
                "message", "Пользователь " + target.getLogin()
                        + (blocked ? " заблокирован" : " разблокирован"),
                "userId", userId,
                "blocked", blocked);
    }

    @Transactional
    public Map<String, Object> create(User admin, UserDto.Create body) {
        if (userRepository.existsByLogin(body.login())) throw ApiError.conflict("Логин уже занят");
        String name = checkedName(body.fullName());
        if (User.ROLE_CLIENT.equals(body.role()) && body.phone() == null) {
            throw ApiError.badRequest("Для клиента укажите телефон");
        }
        String temporary = PasswordUtils.generateRandomPassword();
        User target = new User(body.login(), PasswordUtils.hashNewPassword(temporary), name, body.role());
        target.setMustChangePassword(true);
        userRepository.save(target);
        if (body.phone() != null) {
            clientRepository.save(new Client(target, body.phone().trim(), blankToNull(body.email()), name));
        }
        auditService.log(admin.getId(), "USER_CREATED", "USER", target.getId(), "Создан пользователь " + target.getLogin());
        return Map.of("user", AuthService.userJson(target), "temporaryPassword", temporary);
    }

    @Transactional
    public Map<String, Object> updateProfile(User admin, int userId, UserDto.Update body) {
        User target = lockUser(userId);
        if (body.fullName() == null && body.phone() == null && body.email() == null
                && body.login() == null && body.role() == null && body.blocked() == null && body.active() == null) {
            throw ApiError.badRequest("Передайте хотя бы одно изменяемое поле");
        }
        if (body.blocked() != null && body.active() != null && body.blocked().equals(body.active())) {
            throw ApiError.badRequest("Поля blocked и active противоречат друг другу");
        }
        Boolean blocked = body.blocked() != null ? body.blocked()
                : body.active() != null ? Boolean.valueOf(!body.active()) : null;
        if (target.getId().equals(admin.getId()) && (Boolean.TRUE.equals(blocked)
                || body.role() != null && !User.ROLE_ADMIN.equals(body.role()))) {
            throw ApiError.conflict("Нельзя заблокировать или понизить свою учётную запись");
        }
        if (body.login() != null && !target.getLogin().equals(body.login())) {
            if (userRepository.existsByLogin(body.login())) throw ApiError.conflict("Логин уже занят");
            target.setLogin(body.login());
        }
        if (body.role() != null) target.setRole(body.role());
        if (blocked != null && blocked != target.isBlocked()) {
            target.setBlocked(blocked);
            if (blocked) revokeSessions(target);
        }
        var profile = clientRepository.findByUserId(userId).orElse(null);
        if (body.fullName() != null) target.setFullName(checkedName(body.fullName()));
        if (profile == null && body.phone() != null) {
            profile = new Client(target, body.phone().trim(), blankToNull(body.email()), target.getFullName());
            clientRepository.save(profile);
        } else if (profile == null && body.email() != null) {
            throw ApiError.badRequest("У пользователя нет профиля клиента. Укажите телефон.");
        } else if (profile != null) {
            if (body.fullName() != null) profile.setFullName(target.getFullName());
            if (body.phone() != null) profile.setPhone(body.phone().trim());
            if (body.email() != null) profile.setEmail(blankToNull(body.email()));
        }
        auditService.log(admin.getId(), "USER_UPDATED", "USER", userId,
                "Обновлён профиль пользователя " + target.getLogin());
        return AuthService.userJson(target);
    }

    private void revokeSessions(User user) {
        user.revokeAccessTokens();
        sessions.deleteByUserId(user.getId());
    }

    private static String checkedName(String name) {
        String trimmed = name.trim();
        if (trimmed.length() < 3) throw ApiError.badRequest("ФИО должно быть от 3 до 150 символов");
        return trimmed;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private User lockUser(int userId) {
        return userRepository.lockById(userId).orElseThrow(() -> ApiError.notFound("Пользователь не найден"));
    }

    // ================== Вспомогательные ==================

    private User requireUser(int userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> ApiError.notFound("Пользователь не найден"));
    }

}
