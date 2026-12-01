package ru.memory.backend.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import ru.memory.backend.domain.User;
import java.util.Date;
import java.util.Optional;

/**
 * Выпуск и проверка JWT (HS256).
 *
 * Секрет берётся из настройки app.jwt.secret (свойство memory.jwt.secret
 * или переменная окружения MEMORY_JWT_SECRET). Если секрет не задан,
 * генерируется временный (токены действительны до перезапуска).
 */
@Component
public class JwtService {

    public static final long TOKEN_TTL_SECONDS = 15 * 60;

    private final SecretKey key;

    public JwtService(@Value("${app.jwt.secret:}") String secret) {
        if (secret == null || secret.isBlank()) {
            // Сгенерированный секрет: токены живут до перезапуска приложения.
            byte[] random = new byte[32];
            new java.security.SecureRandom().nextBytes(random);
            this.key = Keys.hmacShaKeyFor(random);
        } else {
            byte[] bytes = secret.strip().getBytes(StandardCharsets.UTF_8);
            // HS256 требует минимум 32 байт ключа.
            if (bytes.length < 32) {
                throw new IllegalArgumentException("MEMORY_JWT_SECRET должен содержать не менее 32 байт");
            }
            this.key = Keys.hmacShaKeyFor(bytes);
        }
    }

    public record Identity(int userId, int authVersion) {}

    public String createToken(User user) {
        Date now = new Date();
        Date expires = new Date(now.getTime() + TOKEN_TTL_SECONDS * 1000L);
        return Jwts.builder()
                .subject(String.valueOf(user.getId()))
                .claim("login", user.getLogin())
                .claim("role", user.getRole())
                .claim("ver", user.getAuthVersion())
                .issuedAt(now)
                .expiration(expires)
                .signWith(key)
                .compact();
    }

    public String createCsvReceipt(int userId, String fingerprint) {
        return Jwts.builder().subject(String.valueOf(userId))
                .claim("csv", fingerprint)
                .expiration(new Date(System.currentTimeMillis() + 900_000L))
                .signWith(key).compact();
    }

    public boolean verifyCsvReceipt(String token, int userId, String fingerprint) {
        try {
            Claims claims = Jwts.parser().verifyWith(key).requireSubject(String.valueOf(userId))
                    .require("csv", fingerprint).build().parseSignedClaims(token).getPayload();
            return claims.getExpiration() != null;
        } catch (JwtException | IllegalArgumentException e) {
            return false;
        }
    }

    /** Возвращает ID пользователя, если токен подписан верно и не истёк. */
    public Optional<Identity> verifyToken(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(key)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            Integer version = claims.get("ver", Integer.class);
            return version == null ? Optional.empty()
                    : Optional.of(new Identity(Integer.parseInt(claims.getSubject()), version));
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
