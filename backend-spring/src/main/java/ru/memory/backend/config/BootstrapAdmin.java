package ru.memory.backend.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ru.memory.backend.domain.User;
import ru.memory.backend.repository.UserRepository;
import ru.memory.backend.util.PasswordUtils;

@Component
public class BootstrapAdmin implements ApplicationRunner {
    private final UserRepository users;
    private final String login;
    private final String password;

    public BootstrapAdmin(UserRepository users, @Value("${app.bootstrap.login}") String login,
                          @Value("${app.bootstrap.password}") String password) {
        this.users = users;
        this.login = login;
        this.password = password;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (login.isEmpty() && password.isEmpty()) {
            return;
        }
        if (!login.matches("[A-Za-z0-9_]{3,50}") || password.isBlank()) {
            throw new IllegalStateException("Укажите допустимые BOOTSTRAP_ADMIN_LOGIN и BOOTSTRAP_ADMIN_PASSWORD");
        }
        if (!users.existsByLogin(login)) {
            User admin = new User(login, PasswordUtils.hashNewPassword(password), "Администратор", User.ROLE_ADMIN);
            admin.setMustChangePassword(true);
            users.save(admin);
        }
    }
}
