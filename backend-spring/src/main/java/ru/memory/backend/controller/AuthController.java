package ru.memory.backend.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.memory.backend.dto.AuthDto;
import ru.memory.backend.security.UserPrincipal;
import ru.memory.backend.service.AuthService;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/register")
    public ResponseEntity<AuthDto.Session> register(@Valid @RequestBody AuthDto.Register body) {
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(authService.register(body));
    }

    @PostMapping("/login")
    public ResponseEntity<AuthDto.Session> login(@Valid @RequestBody AuthDto.Login body, HttpServletRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(authService.login(body, request.getRemoteAddr()));
    }

    @PostMapping("/refresh")
    public ResponseEntity<AuthDto.Session> refresh(@Valid @RequestBody AuthDto.Refresh body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(authService.refresh(body));
    }

    @PostMapping("/logout")
    public Map<String, String> logout(@Valid @RequestBody AuthDto.Refresh body) {
        authService.logout(body);
        return Map.of("message", "Выход выполнен");
    }

    @PostMapping("/password")
    public ResponseEntity<AuthDto.Session> changePassword(@AuthenticationPrincipal UserPrincipal principal,
                                                         @Valid @RequestBody AuthDto.PasswordChange body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(authService.changePassword(principal.getUser(), body));
    }

    @GetMapping("/me")
    public Map<String, Object> me(@AuthenticationPrincipal UserPrincipal principal) {
        return authService.me(principal.getUser());
    }
}
