package ru.memory.backend.service;

import ru.memory.backend.error.ApiError;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ru.memory.backend.dto.AuthDto;
import ru.memory.backend.domain.RefreshSession;
import ru.memory.backend.repository.RefreshSessionRepository;
import ru.memory.backend.domain.Client;
import ru.memory.backend.domain.User;
import ru.memory.backend.repository.ClientRepository;
import ru.memory.backend.repository.UserRepository;
import ru.memory.backend.security.JwtService;
import ru.memory.backend.util.PasswordUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

@Service
public class AuthService {

    private static final Pattern LOGIN_PATTERN = Pattern.compile("^[A-Za-z0-9_]{3,50}$");
    private static final Pattern PHONE_PATTERN = Pattern.compile("^\\+?[0-9 ()-]{7,20}$");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final UserRepository userRepository;
    private final ClientRepository clientRepository;
    private final AuditService auditService;
    private final JwtService jwtService;
    private final RefreshSessionRepository sessions;
    private final ru.memory.backend.security.LoginThrottle throttle;
    private final SecureRandom random = new SecureRandom();

    public AuthService(UserRepository userRepository,
                       ClientRepository clientRepository,
                       AuditService auditService,
                       JwtService jwtService, RefreshSessionRepository sessions,
                       ru.memory.backend.security.LoginThrottle throttle) {
        this.userRepository = userRepository;
        this.clientRepository = clientRepository;
        this.auditService = auditService;
        this.jwtService = jwtService;
        this.sessions = sessions;
        this.throttle = throttle;
    }

    // ================== Регистрация ==================

    @Transactional
    public AuthDto.Session register(AuthDto.Register body) {
        String login = body.login().trim();
        String password = body.password();
        String fullName = body.fullName().trim();
        String phone = body.phone().trim();
        String email = body.email();
        if (email != null) {
            email = email.trim();
        }

        if (!LOGIN_PATTERN.matcher(login).matches()) {
            throw ApiError.badRequest(
                    "Логин: 3-50 символов, только латиница, цифры и знак подчёркивания");
        }
        if (password.length() < 6 || password.length() > 100) {
            throw ApiError.badRequest("Пароль должен быть от 6 до 100 символов");
        }
        if (fullName.length() < 3 || fullName.length() > 150) {
            throw ApiError.badRequest("ФИО должно быть от 3 до 150 символов");
        }
        if (!PHONE_PATTERN.matcher(phone).matches()) {
            throw ApiError.badRequest("Телефон указан некорректно");
        }
        if (email != null && !email.isBlank() && !EMAIL_PATTERN.matcher(email).matches()) {
            throw ApiError.badRequest("E-mail указан некорректно");
        }
        if (userRepository.findByLogin(login).isPresent()) {
            throw ApiError.conflict("Логин уже занят");
        }
        if (clientRepository.existsByPhone(phone)) {
            throw ApiError.conflict("Телефон уже зарегистрирован");
        }
        if (email != null && !email.isBlank() && clientRepository.existsByEmail(email)) {
            throw ApiError.conflict("E-mail уже зарегистрирован");
        }

        // Пользователь и профиль клиента создаются в одной транзакции.
        User user = new User(login, PasswordUtils.hashNewPassword(password),
                fullName, User.ROLE_CLIENT);
        user = userRepository.save(user);
        clientRepository.save(new Client(user, phone,
                (email == null || email.isBlank()) ? null : email, fullName));

        auditService.log(user.getId(), "REGISTER", "USER", user.getId(),
                "Зарегистрирован пользователь " + login);
        return tokenResponse(user, "Регистрация выполнена");
    }

    // ================== Вход ==================

    @Transactional(noRollbackFor = ApiError.class)
    public AuthDto.Session login(AuthDto.Login body, String address) {
        String login = body.login().trim();
        String password = body.password();
        throttle.check(address, login);
        User user = userRepository.lockByLogin(login).orElse(null);
        throttle.check(address, login);
        if (user == null || !PasswordUtils.verify(password, user.getPassword())) {
            throttle.failure(address, login);
            Integer failedId = user == null ? null : user.getId();
            auditService.log(failedId, "LOGIN_FAILED", "USER", failedId,
                    "Неудачная попытка входа: " + login);
            throw ApiError.unauthorized("Неверный логин или пароль");
        }
        if (user.isBlocked()) {
            auditService.log(user.getId(), "LOGIN_BLOCKED", "USER", user.getId(),
                    "Попытка входа в заблокированную учётную запись " + login);
            throw ApiError.forbidden("Учётная запись заблокирована. Обратитесь к администратору.");
        }
        throttle.success(login);
        if (PasswordUtils.needsUpgrade(user.getPassword()) && password.length() >= 6
                && PasswordUtils.canEncode(password)) {
            user.setPassword(PasswordUtils.hashNewPassword(password));
            userRepository.save(user);
        }
        if (!PasswordUtils.canEncode(password) || password.length() < 6) {
            user.setMustChangePassword(true);
        }
        auditService.log(user.getId(), "LOGIN", "USER", user.getId(), "Вход в систему: " + login);
        return tokenResponse(user, "Вход выполнен");
    }

    // ================== Текущий пользователь ==================

    @Transactional(readOnly = true)
    public Map<String, Object> me(User user) {
        Map<String, Object> json = userJson(user);
        clientRepository.findByUserId(user.getId()).ifPresent(client ->
                json.put("client", clientJson(client)));
        return json;
    }

    @Transactional
    public AuthDto.Session refresh(AuthDto.Refresh request) {
        String hash = tokenHash(request.refreshToken());
        RefreshSession session = sessions.findById(hash)
                .orElseThrow(() -> ApiError.unauthorized("Refresh-токен недействителен"));
        User user = userRepository.lockById(session.getUserId())
                .orElseThrow(() -> ApiError.unauthorized("Пользователь не найден"));
        // Повторная проверка в БД после получения блокировки пользователя.
        if (user.isBlocked() || session.getExpiresAt().isBefore(Instant.now())
                || !sessions.existsById(hash)) {
            throw ApiError.unauthorized("Refresh-токен недействителен");
        }
        sessions.deleteById(hash);
        return tokenResponse(user, "Токен обновлён");
    }

    @Transactional
    public void logout(AuthDto.Refresh request) {
        String hash = tokenHash(request.refreshToken());
        sessions.findById(hash).ifPresent(session -> {
            userRepository.lockById(session.getUserId());
            if (sessions.existsById(hash)) {
                sessions.deleteById(hash);
                auditService.log(session.getUserId(), "LOGOUT", "USER",
                        session.getUserId(), "Выход из системы");
            }
        });
    }

    @Transactional
    public AuthDto.Session changePassword(User actor, AuthDto.PasswordChange request) {
        User user = userRepository.lockById(actor.getId())
                .orElseThrow(() -> ApiError.unauthorized("Пользователь не найден"));
        if (user.isBlocked() || user.getAuthVersion() != actor.getAuthVersion()) {
            throw ApiError.unauthorized("Сеанс завершён. Войдите снова.");
        }
        if (!PasswordUtils.verify(request.currentPassword(), user.getPassword())) {
            throw ApiError.unauthorized("Неверный текущий пароль");
        }
        if (request.currentPassword().equals(request.newPassword())) {
            throw ApiError.badRequest("Новый пароль должен отличаться от текущего");
        }
        user.setPassword(PasswordUtils.hashNewPassword(request.newPassword()));
        user.setMustChangePassword(false);
        user.revokeAccessTokens();
        sessions.deleteByUserId(user.getId());
        auditService.log(user.getId(), "PASSWORD_CHANGED", "USER", user.getId(), "Пароль изменён");
        return tokenResponse(user, "Пароль изменён");
    }

    private AuthDto.Session tokenResponse(User user, String message) {
        Instant now = Instant.now();
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String refreshToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        sessions.deleteByUserIdAndExpiresAtBefore(user.getId(), now);
        sessions.save(new RefreshSession(tokenHash(refreshToken), user.getId(), now.plus(14, ChronoUnit.DAYS)));
        return new AuthDto.Session(message, jwtService.createToken(user), refreshToken, "Bearer",
                JwtService.TOKEN_TTL_SECONDS, new AuthDto.Account(user.getId(), user.getLogin(),
                user.getFullName(), user.getRole(), user.isBlocked(), user.isMustChangePassword()));
    }

    private static String tokenHash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // ================== JSON-представления ==================

    public static Map<String, Object> userJson(User user) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", user.getId());
        json.put("login", user.getLogin());
        json.put("fullName", user.getFullName());
        json.put("role", user.getRole());
        json.put("blocked", user.isBlocked());
        json.put("mustChangePassword", user.isMustChangePassword());
        return json;
    }

    public static Map<String, Object> clientJson(Client client) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", client.getId());
        json.put("userId", client.getUser().getId());
        json.put("phone", client.getPhone());
        json.put("email", client.getEmail());
        json.put("fullName", client.getFullName());
        return json;
    }

    // ================== Вспомогательные ==================


    static String str(Map<String, Object> body, String key) {
        Object value = body.get(key);
        return value instanceof String s ? s : null;
    }
}
