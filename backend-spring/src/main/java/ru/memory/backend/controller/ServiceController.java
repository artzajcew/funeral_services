package ru.memory.backend.controller;

import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.memory.backend.dto.CatalogDto;
import ru.memory.backend.security.UserPrincipal;
import ru.memory.backend.service.CatalogService;

import java.util.Map;

@RestController
@RequestMapping("/api/services")
public class ServiceController {
    private final CatalogService catalog;

    public ServiceController(CatalogService catalog) {
        this.catalog = catalog;
    }

    @GetMapping
    public Map<String, Object> list(@AuthenticationPrincipal UserPrincipal principal,
                                    @RequestParam(defaultValue = "false") boolean includeInactive) {
        var entries = catalog.list(includeInactive && principal.getUser().isAdmin());
        return Map.of("data", entries, "total", entries.size());
    }

    @PostMapping
    public ResponseEntity<CatalogDto.Entry> create(@AuthenticationPrincipal UserPrincipal principal,
                                                    @Valid @RequestBody CatalogDto.Write body) {
        return ResponseEntity.status(201).body(catalog.save(principal.getUser(), null, body));
    }

    @PutMapping("/{id}")
    public CatalogDto.Entry update(@AuthenticationPrincipal UserPrincipal principal,
                                   @PathVariable Integer id, @Valid @RequestBody CatalogDto.Write body) {
        return catalog.save(principal.getUser(), id, body);
    }
}
