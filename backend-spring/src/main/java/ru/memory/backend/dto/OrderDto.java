package ru.memory.backend.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class OrderDto {
    private OrderDto() {}

    public record Item(@NotNull @Positive Integer serviceId,
                       @NotNull @Min(1) @Max(10000) Integer quantity) {}

    public record Create(@Positive Integer clientId, @NotEmpty @Size(max = 100) List<@NotNull @Valid Item> items,
                         @Size(max = 1000) String description, Boolean urgent,
                         @Size(max = 20) Set<@NotBlank @Size(max = 40) String> tags,
                         @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9._-]{0,79}") String externalCode) {}

    public record Update(@Positive Integer clientId, @Size(max = 30) String status,
                         @Size(min = 1, max = 100) List<@NotNull @Valid Item> items,
                         @PositiveOrZero Long version, @Size(max = 1000) String description, Boolean urgent,
                         @Size(max = 20) Set<@NotBlank @Size(max = 40) String> tags) {}

    public record Status(@NotBlank @Size(max = 30) String status,
                         @NotNull @PositiveOrZero Long version) {}

    public record Note(@NotBlank @Size(max = 2000) String text, Boolean pinned) {}

    public record Bulk(@NotBlank @Size(max = 20) String action,
                       @NotEmpty @Size(max = 1000) List<@NotBlank @Size(max = 36) String> ids,
                       @Size(max = 30) String status, @Size(max = 40) String tag) {}

    public record ItemView(Integer id, Integer serviceId, String serviceName, int quantity, BigDecimal price) {}

    public record View(Integer id, UUID uuid, String externalCode, Long version,
                       Integer clientId, String clientName, String clientPhone,
                       String createdAt, String updatedAt, String status, BigDecimal totalCost,
                       boolean archived, String archivedAt, String description, boolean urgent,
                       String priority, Set<String> tags, int commentsCount,
                       @JsonInclude(JsonInclude.Include.NON_NULL) List<ItemView> items) {}

    public record NoteView(Integer id, Integer orderId, Integer authorId, String authorName,
                           String authorRole, String text, String createdAt, String updatedAt, boolean pinned) {}
}
