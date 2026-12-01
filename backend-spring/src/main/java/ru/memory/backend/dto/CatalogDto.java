package ru.memory.backend.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public final class CatalogDto {
    private CatalogDto() {}

    public record Write(@NotBlank @Size(max = 150) String name,
                        @NotNull @DecimalMin("0") @Digits(integer = 8, fraction = 2) BigDecimal price,
                        Boolean active) {}

    public record Entry(Integer id, String name, BigDecimal price, boolean active) {}
}
