package ru.memory.backend.security;

import org.springframework.stereotype.Component;
import ru.memory.backend.error.ApiError;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

@Component
public class LoginThrottle {
    private record Attempts(int count, Instant expiresAt) {}
    private final Map<String, Attempts> accounts = new HashMap<>();
    private final Map<String, Attempts> addresses = new HashMap<>();

    public synchronized void check(String address, String login) {
        Instant now = Instant.now();
        accounts.values().removeIf(attempt -> !attempt.expiresAt().isAfter(now));
        addresses.values().removeIf(attempt -> !attempt.expiresAt().isAfter(now));
        if (count(accounts, login) >= 5 || count(addresses, address) >= 30) {
            throw new ApiError(429, "Слишком много попыток входа. Повторите позже.");
        }
    }

    public synchronized void failure(String address, String login) {
        increment(addresses, address);
        increment(accounts, login);
    }

    public synchronized void success(String login) {
        accounts.remove(login);
    }

    private int count(Map<String, Attempts> attempts, String key) {
        Attempts current = attempts.get(key);
        return current == null ? 0 : current.count();
    }

    private void increment(Map<String, Attempts> attempts, String key) {
        attempts.compute(key, (k, current) -> current == null
                ? new Attempts(1, Instant.now().plusSeconds(600))
                : new Attempts(current.count() + 1, current.expiresAt()));
    }
}
