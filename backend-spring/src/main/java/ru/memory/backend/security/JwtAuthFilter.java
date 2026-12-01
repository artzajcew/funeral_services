package ru.memory.backend.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import ru.memory.backend.domain.User;
import ru.memory.backend.repository.UserRepository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * JWT-фильтр: читает Authorization: Bearer <token>, проверяет подпись
 * и срок, затем загружает актуального пользователя из БД (роль и
 * блокировка действуют сразу, не дожидаясь истечения токена).
 *
 * Ошибки авторизации возвращаются в формате { "error": "..." }.
 */
@Component
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final UserRepository userRepository;

    public JwtAuthFilter(JwtService jwtService, UserRepository userRepository) {
        this.jwtService = jwtService;
        this.userRepository = userRepository;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return switch (path(request)) {
            case "/api/auth/login", "/api/auth/register", "/api/auth/refresh", "/api/auth/logout" -> true;
            default -> false;
        };
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && !header.isBlank()) {
            String token = header.trim();
            if (token.regionMatches(true, 0, "Bearer ", 0, 7)) {
                token = token.substring(7).trim();
            }
            Optional<JwtService.Identity> identity = jwtService.verifyToken(token);
            if (identity.isEmpty()) {
                writeError(response, HttpStatus.UNAUTHORIZED.value(),
                        "Токен недействителен или истёк. Войдите снова.");
                return;
            }
            Optional<User> user = userRepository.findById(identity.get().userId());
            if (user.isEmpty()) {
                writeError(response, HttpStatus.UNAUTHORIZED.value(), "Пользователь не найден");
                return;
            }
            if (user.get().isBlocked()) {
                writeError(response, HttpStatus.FORBIDDEN.value(),
                        "Учётная запись заблокирована. Обратитесь к администратору.");
                return;
            }
            if (user.get().getAuthVersion() != identity.get().authVersion()) {
                writeError(response, 401, "Сеанс завершён. Войдите снова.");
                return;
            }
            if (user.get().isMustChangePassword()
                    && !"/api/auth/password".equals(path(request))
                    && !"/api/auth/me".equals(path(request))) {
                writeError(response, 403, "Замените временный пароль");
                return;
            }
            var auth = new UsernamePasswordAuthenticationToken(
                    new UserPrincipal(user.get()), null,
                    new UserPrincipal(user.get()).getAuthorities());
            SecurityContextHolder.getContext().setAuthentication(auth);
        }
        chain.doFilter(request, response);
    }

    private String path(HttpServletRequest request) {
        return request.getRequestURI().substring(request.getContextPath().length());
    }

    private void writeError(HttpServletResponse response, int status, String message)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/json; charset=utf-8");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"error\": \"" + message.replace("\\", "\\\\")
                .replace("\"", "\\\"") + "\"}");
    }
}
