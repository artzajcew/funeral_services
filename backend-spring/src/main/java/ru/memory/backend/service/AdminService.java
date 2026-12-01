package ru.memory.backend.service;

import ru.memory.backend.error.ApiError;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import jakarta.persistence.criteria.Predicate;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ru.memory.backend.domain.AuditEntry;
import ru.memory.backend.repository.AuditRepository;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Административные разделы: аналитика по заказам и журнал аудита.
 * Оба доступны только администратору (см. SecurityConfig).
 */
@Service
public class AdminService {

    private final ru.memory.backend.repository.AnalyticsRepository analyticsRepository;
    private final AuditRepository auditRepository;

    public AdminService(ru.memory.backend.repository.AnalyticsRepository analyticsRepository,
                        AuditRepository auditRepository) {
        this.analyticsRepository = analyticsRepository;
        this.auditRepository = auditRepository;
    }

    // ================== Аналитика ==================

    @Transactional(readOnly = true)
    public Map<String, Object> analytics(LocalDate from, LocalDate to, Integer topLimit) {
        if (from == null) {
            from = LocalDate.now().minusMonths(12).withDayOfMonth(1);
        }
        if (to == null) {
            to = LocalDate.now();
        }
        if (from.isAfter(to)) {
            throw ApiError.badRequest("Дата начала не может быть позже даты окончания");
        }
        int limit = topLimit == null ? 10 : Math.max(1, topLimit);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("period", Map.of("from", from.toString(), "to", to.toString()));
        var overview = analyticsRepository.overview(from, to);
        var priority = new LinkedHashMap<>(Map.of("NORMAL", 0L, "HIGH", 0L, "URGENT", 0L));
        var start = from.atStartOfDay();
        var end = to.plusDays(1).atStartOfDay();
        for (Object[] row : analyticsRepository.priorityRows(start, end)) {
            String key = Boolean.TRUE.equals(row[0]) ? "URGENT" : Boolean.TRUE.equals(row[1]) ? "HIGH" : "NORMAL";
            priority.merge(key, ((Number) row[2]).longValue(), Long::sum);
        }
        overview.put("activeCount", ((Number) overview.get("orderCount")).longValue()
                - ((Number) overview.get("archivedCount")).longValue());
        overview.put("urgentCount", priority.get("URGENT"));
        result.put("overview", overview);
        result.put("byPriority", priority);
        result.put("byService", analyticsRepository.orderCountsByService(start, end).stream()
                .map(row -> Map.of("serviceId", row[0], "serviceName", row[1], "orderCount", row[2])).toList());
        result.put("byStatus", analyticsRepository.byStatus(from, to));
        result.put("byMonth", analyticsRepository.byMonth(from, to));
        result.put("topServices", analyticsRepository.topServices(from, to, limit));
        result.put("users", analyticsRepository.usersByRole());
        return result;
    }

    // ================== Журнал аудита ==================

    @Transactional(readOnly = true)
    public Map<String, Object> audit(Integer userId, String action, String entityType,
                                     LocalDate dateFrom, LocalDate dateTo,
                                     String search, String sortBy, String sortDir, int page, int limit) {
        if (dateFrom != null && dateTo != null && dateFrom.isAfter(dateTo)) {
            throw ApiError.badRequest("dateFrom не может быть позже dateTo");
        }
        if (!Set.of("createdAt", "id", "action", "entityType").contains(sortBy)
                || !Set.of("ASC", "DESC").contains(sortDir.toUpperCase(Locale.ROOT))) {
            throw ApiError.badRequest("Некорректная сортировка журнала");
        }
        if (search != null && search.length() > 200) throw ApiError.badRequest("Слишком длинная строка поиска");
        Sort sort = Sort.by(Sort.Direction.fromString(sortDir), sortBy);
        if (!"id".equals(sortBy)) sort = sort.and(Sort.by(Sort.Direction.DESC, "id"));
        Pageable pageable = PageRequest.of(page - 1, limit, sort);
        Page<AuditEntry> result = auditRepository.findAll((entry, query, cb) -> {
            List<Predicate> filters = new ArrayList<>();
            var user = entry.join("user", jakarta.persistence.criteria.JoinType.LEFT);
            if (userId != null) filters.add(cb.equal(user.get("id"), userId));
            if (action != null && !action.isBlank()) filters.add(cb.equal(entry.get("action"), action.trim()));
            if (entityType != null && !entityType.isBlank()) filters.add(cb.equal(entry.get("entityType"), entityType.trim()));
            if (dateFrom != null) filters.add(cb.greaterThanOrEqualTo(entry.get("createdAt"), dateFrom.atStartOfDay()));
            if (dateTo != null) filters.add(cb.lessThan(entry.get("createdAt"), dateTo.plusDays(1).atStartOfDay()));
            if (search != null && !search.isBlank()) {
                String pattern = "%" + search.trim().toLowerCase(Locale.ROOT)
                        .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
                filters.add(cb.or(cb.like(cb.lower(entry.get("details")), pattern, '\\'),
                        cb.like(cb.lower(entry.get("action")), pattern, '\\'),
                        cb.like(cb.lower(user.get("login")), pattern, '\\')));
            }
            return cb.and(filters.toArray(Predicate[]::new));
        }, pageable);

        List<Map<String, Object>> items = new ArrayList<>();
        for (AuditEntry entry : result.getContent()) {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", entry.getId());
            json.put("userId", entry.getUser() == null ? null : entry.getUser().getId());
            json.put("userLogin", entry.getUser() == null ? null : entry.getUser().getLogin());
            json.put("action", entry.getAction());
            json.put("entityType", entry.getEntityType());
            json.put("entityId", entry.getEntityId());
            json.put("entityUuid", entry.getEntityUuid());
            json.put("correlationId", entry.getCorrelationId());
            json.put("details", entry.getDetails());
            json.put("createdAt", OrderService.format(entry.getCreatedAt()));
            items.add(json);
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("data", items);
        response.put("page", page);
        response.put("limit", limit);
        response.put("total", result.getTotalElements());
        response.put("totalPages", result.getTotalPages());
        return response;
    }

    /** Список типов действий для фильтров интерфейса админа. */
    @Transactional(readOnly = true)
    public List<String> auditActions() {
        return auditRepository.distinctActions();
    }
}
