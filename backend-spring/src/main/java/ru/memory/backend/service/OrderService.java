package ru.memory.backend.service;

import ru.memory.backend.error.ApiError;

import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import ru.memory.backend.dto.OrderDto;
import ru.memory.backend.domain.Client;
import ru.memory.backend.domain.Comment;
import ru.memory.backend.domain.Order;
import ru.memory.backend.domain.OrderItem;
import ru.memory.backend.domain.User;
import ru.memory.backend.filter.OrderQuery;
import ru.memory.backend.repository.ClientRepository;
import ru.memory.backend.repository.CommentRepository;
import ru.memory.backend.repository.OrderRepository;
import ru.memory.backend.repository.ServiceRepository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@org.springframework.stereotype.Service
public class OrderService {
    public static final Set<String> STATUSES = Set.of("NEW", "IN_PROGRESS", "COMPLETED", "CANCELLED");
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter[] CSV_DATE_FORMATS = {
            DATE_FORMAT, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
            DateTimeFormatter.ISO_LOCAL_DATE_TIME};

    private final OrderRepository orders;
    private final ClientRepository clients;
    private final CommentRepository comments;
    private final ServiceRepository services;
    private final AuditService audit;
    private final TransactionTemplate transactions;

    public OrderService(OrderRepository orders, ClientRepository clients, CommentRepository comments,
                        ServiceRepository services, AuditService audit, PlatformTransactionManager transactionManager) {
        this.orders = orders;
        this.clients = clients;
        this.comments = comments;
        this.services = services;
        this.audit = audit;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> list(User actor, OrderQuery query) {
        var result = orders.findAll(query.specification(actor.isStaff() ? null : actor.getId(), false),
                PageRequest.of(query.page() - 1, query.limit(), query.sort()));
        return Map.of("data", result.map(order -> view(order, false)).getContent(), "page", query.page(),
                "limit", query.limit(), "total", result.getTotalElements(), "totalPages", result.getTotalPages());
    }

    @Transactional(readOnly = true)
    public OrderDto.View detail(User actor, String id) {
        return view(accessible(actor, id), true);
    }

    @Transactional
    public OrderDto.View create(User actor, OrderDto.Create body) {
        Client client;
        if (actor.isStaff()) {
            if (body.clientId() == null) throw ApiError.badRequest("Укажите clientId клиента");
            client = client(body.clientId());
        } else {
            client = clients.findByUserId(actor.getId())
                    .orElseThrow(() -> ApiError.badRequest("У учётной записи нет профиля клиента"));
        }
        Order order = new Order(client, Order.STATUS_NEW, BigDecimal.ZERO);
        replaceItems(order, body.items());
        applyDetails(order, body.description(), body.urgent(), body.tags());
        if (body.externalCode() != null && !body.externalCode().isBlank()) {
            order.setExternalCode(body.externalCode().trim());
        }
        orders.saveAndFlush(order);
        auditOrder(actor, "CREATE_ORDER", order, "Создан заказ №" + order.getId());
        return view(order, true);
    }

    @Transactional
    public OrderDto.View update(User actor, String id, OrderDto.Update body) {
        Order order = accessible(actor, id);
        return update(actor, id, order, body);
    }

    @Transactional
    public OrderDto.View status(User actor, String id, OrderDto.Status body) {
        requireAdmin(actor);
        return update(actor, id, accessible(actor, id),
                new OrderDto.Update(null, body.status(), null, body.version(), null, null, null));
    }

    private OrderDto.View update(User actor, String id, Order order, OrderDto.Update body) {
        requireActive(order);
        if (body.version() == null && id.length() == 36) {
            throw ApiError.badRequest("Для изменения заказа по UUID укажите version");
        }
        if (body.version() != null && !body.version().equals(order.getVersion())) {
            throw ApiError.conflict("Заказ уже изменён. Обновите данные.");
        }

        String status = body.status() == null ? null : body.status().trim();
        boolean hasItems = body.items() != null;
        if (!actor.isStaff()) {
            if (body.clientId() != null) throw ApiError.forbidden("Сменить клиента может сотрудник бюро");
            if (status != null && !Order.STATUS_CANCELLED.equals(status)) {
                throw ApiError.forbidden("Клиент может только отменить заказ (status=CANCELLED)");
            }
            if (hasItems && !Order.STATUS_NEW.equals(order.getStatus())) {
                throw ApiError.badRequest("Состав заказа можно менять только в статусе NEW");
            }
            if (Order.STATUS_CANCELLED.equals(status) && Order.STATUS_COMPLETED.equals(order.getStatus())) {
                throw ApiError.badRequest("Выполненный заказ нельзя отменить");
            }
        }
        if (status == null && body.clientId() == null && !hasItems && body.description() == null
                && body.urgent() == null && body.tags() == null) {
            throw ApiError.badRequest("Передайте хотя бы одно изменяемое поле");
        }
        if (status != null) {
            requireStatus(status);
            order.setStatus(status);
        }
        if (body.clientId() != null) order.setClient(client(body.clientId()));
        if (hasItems) replaceItems(order, body.items());
        applyDetails(order, body.description(), body.urgent(), body.tags());
        order.touch();
        orders.saveAndFlush(order);
        auditOrder(actor, "UPDATE_ORDER", order, "Изменён заказ №" + order.getId());
        return view(order, true);
    }

    @Transactional
    public Map<String, Object> archive(User actor, String id) {
        Order order = accessible(actor, id);
        requireAdmin(actor);
        changeArchive(order, true);
        auditOrder(actor, "ARCHIVE_ORDER", order, "Заказ перенесён в архив");
        return result(order, "Заказ перенесён в архив");
    }

    @Transactional
    public Map<String, Object> restore(User actor, String id) {
        requireAdmin(actor);
        Order order = find(id);
        changeArchive(order, false);
        auditOrder(actor, "RESTORE_ORDER", order, "Заказ восстановлен");
        return result(order, "Заказ восстановлен");
    }

    @Transactional
    public Map<String, Object> delete(User actor, String id) {
        requireAdmin(actor);
        Order order = find(id);
        orders.delete(order);
        auditOrder(actor, "DELETE_ORDER", order, "Заказ удалён окончательно");
        return result(order, "Заказ удалён");
    }

    @Transactional(readOnly = true)
    public Map<String, Object> listComments(User actor, String id) {
        Order order = accessible(actor, id);
        var data = comments.findByOrderIdOrderByPinnedDescCreatedAtAscIdAsc(order.getId())
                .stream().map(OrderService::noteView).toList();
        return Map.of("data", data, "total", data.size());
    }

    @Transactional
    public OrderDto.NoteView addComment(User actor, String id, OrderDto.Note body) {
        Order order = accessible(actor, id);
        requireActive(order);
        if (Boolean.TRUE.equals(body.pinned()) && !actor.isStaff()) {
            throw ApiError.forbidden("Закреплять заметки может сотрудник бюро");
        }
        Comment comment = new Comment(order, actor, body.text().trim());
        comment.setPinned(Boolean.TRUE.equals(body.pinned()));
        comments.save(comment);
        auditOrder(actor, "ADD_COMMENT", order, "Добавлена заметка №" + comment.getId());
        return noteView(comment);
    }

    @Transactional
    public OrderDto.NoteView editComment(User actor, String id, Integer commentId, OrderDto.Note body) {
        Order order = accessible(actor, id);
        requireActive(order);
        Comment comment = requireComment(actor, order, commentId);
        if (body.pinned() != null && !actor.isStaff()) {
            throw ApiError.forbidden("Закреплять заметки может сотрудник бюро");
        }
        comment.setBody(body.text().trim());
        if (body.pinned() != null) comment.setPinned(body.pinned());
        comment.touch();
        auditOrder(actor, "UPDATE_COMMENT", order, "Изменена заметка №" + commentId);
        return noteView(comment);
    }

    @Transactional
    public Map<String, Object> deleteComment(User actor, String id, Integer commentId) {
        Order order = accessible(actor, id);
        Comment comment = requireComment(actor, order, commentId);
        comments.delete(comment);
        auditOrder(actor, "DELETE_COMMENT", order, "Удалена заметка №" + commentId);
        return Map.of("message", "Комментарий удалён", "id", commentId);
    }

    public Map<String, Object> bulk(User actor, OrderDto.Bulk body) {
        requireAdmin(actor);
        String action = body.action();
        String status = body.status();
        String tag = body.tag() == null ? null : body.tag().trim();
        switch (action) {
            case "archive", "restore", "delete" -> {}
            case "setStatus" -> requireStatus(status);
            case "addTag", "removeTag" -> {
                if (tag == null || tag.isBlank()) throw ApiError.badRequest("Укажите tag");
            }
            default -> throw ApiError.badRequest("Недопустимая массовая операция");
        }
        var keys = new LinkedHashSet<>(body.ids());
        List<Object> success = new ArrayList<>();
        List<Map<String, Object>> failed = new ArrayList<>();
        for (String id : keys) {
            Object key = id.matches("[0-9]{1,9}") ? Integer.valueOf(id) : id;
            try {
                transactions.executeWithoutResult(transaction -> {
                    Order order = find(id);
                    switch (action) {
                        case "archive" -> changeArchive(order, true);
                        case "restore" -> changeArchive(order, false);
                        case "delete" -> orders.delete(order);
                        case "setStatus" -> {
                            if (status.equals(order.getStatus())) throw ApiError.conflict("Статус уже установлен");
                            order.setStatus(status);
                        }
                        case "addTag" -> {
                            if (!order.getTags().contains(tag) && order.getTags().size() >= 20) {
                                throw ApiError.badRequest("Не более 20 тегов");
                            }
                            order.getTags().add(tag);
                        }
                        case "removeTag" -> order.getTags().remove(tag);
                        default -> throw new IllegalStateException(action);
                    }
                    if (!"delete".equals(action)) order.touch();
                    auditOrder(actor, "BULK_ORDER", order, action);
                });
                success.add(key);
            } catch (ApiError e) {
                failed.add(Map.of("id", key, "error", e.getMessage()));
            } catch (OptimisticLockingFailureException e) {
                failed.add(Map.of("id", key, "error", "Заказ уже изменён"));
            }
        }
        audit.log(actor.getId(), "BULK_OPERATION", "ORDER", null, action + ": " + success.size() + " из " + keys.size());
        return Map.of("action", action, "requested", keys.size(), "successCount", success.size(),
                "failedCount", failed.size(), "success", success, "failed", failed);
    }

    private Comment requireComment(User actor, Order order, Integer commentId) {
        Comment comment = comments.findById(commentId)
                .filter(row -> row.getOrder().getId().equals(order.getId()))
                .orElseThrow(() -> ApiError.notFound("Комментарий не найден"));
        if (!actor.isAdmin() && !comment.getAuthor().getId().equals(actor.getId())) {
            throw ApiError.forbidden("Изменить комментарий может его автор или администратор");
        }
        return comment;
    }

    private Order find(String id) {
        try {
            var order = id.length() == 36 ? orders.findByUuid(UUID.fromString(id))
                    : orders.findById(Integer.valueOf(id));
            return order.orElseThrow(() -> ApiError.notFound("Заказ не найден"));
        } catch (IllegalArgumentException e) {
            throw ApiError.badRequest("Укажите UUID или числовой номер заказа");
        }
    }

    private Order accessible(User actor, String id) {
        Order order = find(id);
        if (!actor.isStaff() && (order.isArchived()
                || !Objects.equals(order.getClient().getUser().getId(), actor.getId()))) {
            throw ApiError.notFound("Заказ не найден");
        }
        return order;
    }

    private Client client(Integer id) {
        return clients.findById(id).orElseThrow(() -> ApiError.badRequest("Клиент с ID " + id + " не найден"));
    }

    private void replaceItems(Order order, List<OrderDto.Item> items) {
        order.getItems().clear();
        BigDecimal total = BigDecimal.ZERO;
        for (OrderDto.Item item : items) {
            var service = services.findById(item.serviceId()).filter(ru.memory.backend.domain.Service::isActive)
                    .orElseThrow(() -> ApiError.badRequest("Услуга с ID " + item.serviceId() + " недоступна"));
            order.getItems().add(new OrderItem(order, service, item.quantity(), service.getPrice()));
            total = total.add(service.getPrice().multiply(BigDecimal.valueOf(item.quantity())));
        }
        if (total.compareTo(new BigDecimal("9999999999.99")) > 0) {
            throw ApiError.badRequest("Сумма заказа превышает допустимую");
        }
        order.setTotalCost(total);
    }

    private void applyDetails(Order order, String description, Boolean urgent, Collection<String> tags) {
        if (description != null) order.setDescription(description.trim());
        if (urgent != null) order.setUrgent(urgent);
        if (tags != null) {
            order.getTags().clear();
            tags.stream().map(String::trim).forEach(order.getTags()::add);
        }
    }

    private void changeArchive(Order order, boolean archived) {
        if (order.isArchived() == archived) {
            throw ApiError.conflict(archived ? "Заказ уже в архиве" : "Заказ не в архиве");
        }
        order.setArchived(archived);
        order.setArchivedAt(archived ? LocalDateTime.now() : null);
        order.touch();
    }

    private void auditOrder(User actor, String action, Order order, String details) {
        audit.log(actor.getId(), action, "ORDER", order.getId(), order.getUuid(), details);
    }

    private static Map<String, Object> result(Order order, String message) {
        return Map.of("message", message, "id", order.getId(), "uuid", order.getUuid());
    }

    private static void requireAdmin(User actor) {
        if (!actor.isAdmin()) throw ApiError.forbidden("Действие доступно только администратору");
    }

    private static void requireActive(Order order) {
        if (order.isArchived()) throw ApiError.conflict("Заказ в архиве: сначала восстановите его");
    }

    public static void requireStatus(String status) {
        if (status == null || !STATUSES.contains(status)) throw ApiError.badRequest("Недопустимый статус заказа");
    }

    private static OrderDto.View view(Order order, boolean detail) {
        Client client = order.getClient();
        var items = detail ? order.getItems().stream().map(item -> new OrderDto.ItemView(item.getId(),
                item.getService().getId(), item.getService().getName(), item.getQuantity(), item.getPrice())).toList() : null;
        return new OrderDto.View(order.getId(), order.getUuid(), order.getExternalCode(), order.getVersion(),
                client.getId(), client.getFullName(), client.getPhone(), format(order.getCreatedAt()),
                format(order.getUpdatedAt()), order.getStatus(), order.getTotalCost(), order.isArchived(),
                format(order.getArchivedAt()), order.getDescription(), order.isUrgent(), order.getPriority(),
                Set.copyOf(order.getTags()), order.getComments().size(), items);
    }

    private static OrderDto.NoteView noteView(Comment comment) {
        User author = comment.getAuthor();
        return new OrderDto.NoteView(comment.getId(), comment.getOrder().getId(), author.getId(), author.getFullName(),
                author.getRole(), comment.getBody(), format(comment.getCreatedAt()),
                format(comment.getUpdatedAt()), comment.isPinned());
    }

    static String format(LocalDateTime time) {
        return time == null ? null : time.format(DATE_FORMAT);
    }

    static String str(Object value) {
        return value instanceof String text ? text : null;
    }

    /** Разбор даты из CSV: ГГГГ-ММ-ДД или с временем. */
    static LocalDateTime parseCsvDateTime(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        try {
            return LocalDate.parse(trimmed).atStartOfDay();
        } catch (DateTimeParseException ignored) {
        }
        for (DateTimeFormatter formatter : CSV_DATE_FORMATS) {
            try {
                return LocalDateTime.parse(trimmed, formatter);
            } catch (DateTimeParseException ignored) {
            }
        }
        throw ApiError.badRequest(
                "Некорректная дата: '" + value + "' (ожидается ГГГГ-ММ-ДД[ ЧЧ:мм:сс])");
    }
}
