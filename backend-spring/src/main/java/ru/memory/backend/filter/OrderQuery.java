package ru.memory.backend.filter;

import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import ru.memory.backend.domain.Client;
import ru.memory.backend.domain.Order;
import ru.memory.backend.domain.OrderItem;
import ru.memory.backend.error.ApiError;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Фильтры и порядок одинаковы для списка и CSV. */
public record OrderQuery(String search, String status, Integer clientId, LocalDate dateFrom, LocalDate dateTo,
                         BigDecimal minCost, BigDecimal maxCost, String archived, String sortBy, String sortDir,
                         Integer serviceId, Boolean urgent, String priority, String tag, int page, int limit) {

    public OrderQuery {
        status = blankToNull(status);
        priority = blankToNull(priority);
        archived = blankToNull(archived);
        tag = blankToNull(tag);
        search = blankToNull(search);
        if (status != null && !Set.of("NEW", "IN_PROGRESS", "COMPLETED", "CANCELLED").contains(status)) {
            throw ApiError.badRequest("Недопустимый статус заказа");
        }
        if (priority != null && !Set.of("NORMAL", "HIGH", "URGENT").contains(priority)) {
            throw ApiError.badRequest("priority должен быть NORMAL, HIGH или URGENT");
        }
        if (archived != null && !Set.of("true", "false", "all").contains(archived)) {
            throw ApiError.badRequest("archived должен быть true, false или all");
        }
        if (dateFrom != null && dateTo != null && dateFrom.isAfter(dateTo)) {
            throw ApiError.badRequest("dateFrom не может быть позже dateTo");
        }
        if (minCost != null && maxCost != null && minCost.compareTo(maxCost) > 0) {
            throw ApiError.badRequest("minCost не может быть больше maxCost");
        }
        if (!"ASC".equalsIgnoreCase(sortDir) && !"DESC".equalsIgnoreCase(sortDir)) {
            throw ApiError.badRequest("sortDir должен быть ASC или DESC");
        }
        if (page < 1 || limit < 1 || limit > 100) {
            throw ApiError.badRequest("page должен быть не меньше 1, limit от 1 до 100");
        }
        if (search != null && search.length() > 200 || tag != null && tag.length() > 40) {
            throw ApiError.badRequest("Слишком длинное значение search или tag");
        }
    }

    public Sort sort() {
        String field = switch (sortBy) {
            case "id" -> "id";
            case "status" -> "status";
            case "total_cost", "totalCost" -> "totalCost";
            case "client_name", "client" -> "client.fullName";
            case "updated_at", "updatedAt" -> "updatedAt";
            case "created_at", "createdAt" -> "createdAt";
            default -> throw ApiError.badRequest("Недопустимое поле сортировки");
        };
        Sort primary = Sort.by(Sort.Direction.fromString(sortDir), field);
        return "id".equals(field) ? primary : primary.and(Sort.by(Sort.Direction.ASC, "id"));
    }

    public Specification<Order> specification(Integer ownerId, boolean export) {
        return (order, query, cb) -> {
            List<Predicate> filters = new ArrayList<>();
            var client = order.<Order, Client>join("client", JoinType.INNER);
            if (ownerId != null) {
                filters.add(cb.equal(client.get("user").get("id"), ownerId));
                filters.add(cb.isFalse(order.get("archived")));
            } else {
                if (clientId != null) filters.add(cb.equal(client.get("id"), clientId));
                if (archived == null && !export || "false".equals(archived)) {
                    filters.add(cb.isFalse(order.get("archived")));
                } else if ("true".equals(archived)) {
                    filters.add(cb.isTrue(order.get("archived")));
                }
            }
            if (status != null) filters.add(cb.equal(order.get("status"), status));
            if (dateFrom != null) filters.add(cb.greaterThanOrEqualTo(order.get("createdAt"), dateFrom.atStartOfDay()));
            if (dateTo != null) filters.add(cb.lessThan(order.get("createdAt"), dateTo.plusDays(1).atStartOfDay()));
            if (minCost != null) filters.add(cb.ge(order.get("totalCost"), minCost));
            if (maxCost != null) filters.add(cb.le(order.get("totalCost"), maxCost));
            if (urgent != null) filters.add(cb.equal(order.get("urgent"), urgent));
            if (tag != null) filters.add(cb.isMember(tag, order.get("tags")));
            if (serviceId != null) {
                var item = query.subquery(Integer.class);
                var row = item.from(OrderItem.class);
                item.select(cb.literal(1)).where(cb.equal(row.get("order"), order),
                        cb.equal(row.get("service").get("id"), serviceId));
                filters.add(cb.exists(item));
            }
            if (priority != null) {
                filters.add(switch (priority) {
                    case "URGENT" -> cb.isTrue(order.get("urgent"));
                    case "HIGH" -> cb.and(cb.isFalse(order.get("urgent")),
                            cb.ge(order.get("totalCost"), Order.HIGH_PRIORITY_COST));
                    default -> cb.and(cb.isFalse(order.get("urgent")),
                            cb.lt(order.get("totalCost"), Order.HIGH_PRIORITY_COST));
                });
            }
            if (search != null) {
                String pattern = "%" + search.toLowerCase(Locale.ROOT)
                        .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
                List<Predicate> matches = new ArrayList<>(List.of(
                        cb.like(cb.lower(client.get("fullName")), pattern, '\\'),
                        cb.like(cb.lower(client.get("phone")), pattern, '\\'),
                        cb.like(cb.lower(client.get("email")), pattern, '\\'),
                        cb.like(cb.lower(order.get("status")), pattern, '\\'),
                        cb.like(cb.lower(order.get("description")), pattern, '\\'),
                        cb.like(cb.lower(order.get("externalCode")), pattern, '\\')));
                try {
                    matches.add(cb.equal(order.get("id"), Integer.parseInt(search)));
                } catch (NumberFormatException ignored) {
                    // Текстовое совпадение не требует числового номера.
                }
                filters.add(cb.or(matches.toArray(Predicate[]::new)));
            }
            return cb.and(filters.toArray(Predicate[]::new));
        };
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
