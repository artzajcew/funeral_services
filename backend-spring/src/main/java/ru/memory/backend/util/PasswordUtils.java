package ru.memory.backend.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import ru.memory.backend.error.ApiError;

/** BCrypt для новых паролей, проверка старых хешей для миграции при входе. */
public final class PasswordUtils {

    private static final BCryptPasswordEncoder BCRYPT = new BCryptPasswordEncoder();
    private static final int KEY_BITS = 256;
    private static final String PBKDF2_PREFIX = "pbkdf2$";
    private static final SecureRandom RANDOM = new SecureRandom();

    private PasswordUtils() {
    }

    public static boolean canEncode(String password) {
        return password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }

    public static String hashNewPassword(String password) {
        if (password.length() < 6 || !canEncode(password)) {
            throw ApiError.badRequest("Пароль должен содержать минимум 6 символов и не более 72 байт");
        }
        return BCRYPT.encode(password);
    }

    /** Проверяет пароль против сохранённого хеша (PBKDF2 и legacy SHA-256). */
    public static boolean verify(String password, String stored) {
        if (password == null || stored == null || stored.isBlank()) {
            return false;
        }
        if (stored.startsWith("$2")) {
            return canEncode(password) && BCRYPT.matches(password, stored);
        }
        if (stored.startsWith(PBKDF2_PREFIX)) {
            String[] parts = stored.substring(PBKDF2_PREFIX.length()).split("\\$");
            if (parts.length != 3) {
                return false;
            }
            try {
                int iterations = Integer.parseInt(parts[0]);
                byte[] salt = Base64.getDecoder().decode(parts[1]);
                byte[] expected = Base64.getDecoder().decode(parts[2]);
                byte[] actual = pbkdf2(password, salt, iterations);
                return MessageDigest.isEqual(expected, actual);
            } catch (RuntimeException e) {
                return false;
            }
        }
        // Legacy: SHA-256 hex без соли — сравнение в постоянном времени.
        String candidate = sha256Hex(password);
        return MessageDigest.isEqual(
                candidate.getBytes(StandardCharsets.UTF_8),
                stored.toLowerCase().getBytes(StandardCharsets.UTF_8));
    }

    public static boolean needsUpgrade(String stored) {
        return stored == null || !stored.startsWith("$2");
    }

    /** Случайный пароль для функции «сбросить пароль» в панели админа. */
    public static String generateRandomPassword() {
        String alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
        StringBuilder sb = new StringBuilder(12);
        for (int i = 0; i < 12; i++) {
            sb.append(alphabet.charAt(RANDOM.nextInt(alphabet.length())));
        }
        return sb.toString();
    }

    private static String sha256Hex(String password) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] encoded = digest.digest(password.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : encoded) {
                String h = Integer.toHexString(0xff & b);
                if (h.length() == 1) {
                    hex.append('0');
                }
                hex.append(h);
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 недоступен", e);
        }
    }

    private static byte[] pbkdf2(String password, byte[] salt, int iterations) {
        try {
            PBEKeySpec spec = new PBEKeySpec(
                    password.toCharArray(), salt, iterations, KEY_BITS);
            SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            return factory.generateSecret(spec).getEncoded();
        } catch (Exception e) {
            throw new IllegalStateException("Ошибка хеширования пароля (PBKDF2)", e);
        }
    }
}
