package ru.memory.backend.service;

import ru.memory.backend.error.ApiError;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.commons.csv.CSVRecord;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import ru.memory.backend.domain.Order;
import ru.memory.backend.domain.User;
import ru.memory.backend.filter.OrderQuery;
import ru.memory.backend.repository.ClientRepository;
import ru.memory.backend.repository.OrderRepository;
import ru.memory.backend.security.JwtService;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class CsvService {
    public enum Mode { NEW_ONLY, UPSERT }
    private static final String[] HEADER = {"id", "client_id", "client_name", "created_at", "status",
            "total_cost", "archived", "comments_count", "uuid", "external_code", "urgent", "description", "tags"};
    private final OrderRepository orders;
    private final ClientRepository clients;
    private final AuditService audit;
    private final JwtService jwt;
    private final TransactionTemplate transactions;

    public CsvService(OrderRepository orders, ClientRepository clients, AuditService audit,
                      JwtService jwt, PlatformTransactionManager transactionManager) {
        this.orders = orders;
        this.clients = clients;
        this.audit = audit;
        this.jwt = jwt;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @Transactional(readOnly = true)
    public String exportCsv(User actor, OrderQuery query) {
        StringBuilder text = new StringBuilder("\uFEFF");
        long count = 0;
        var format = CSVFormat.DEFAULT.builder().setDelimiter(';').setHeader(HEADER).setRecordSeparator("\n").get();
        try (CSVPrinter printer = new CSVPrinter(text, format)) {
            int page = 0;
            boolean more;
            do {
                var result = orders.findAll(query.specification(null, true), PageRequest.of(page++, 100, query.sort()));
                for (Order order : result.getContent()) {
                    printer.printRecord(order.getId(), order.getClient().getId(), spreadsheetCell(order.getClient().getFullName()),
                            OrderService.format(order.getCreatedAt()), order.getStatus(), order.getTotalCost().toPlainString(),
                            order.isArchived() ? "да" : "нет", order.getComments().size(), order.getUuid(),
                            order.getExternalCode(), order.isUrgent(), spreadsheetCell(order.getDescription()),
                            spreadsheetCell(String.join("|", order.getTags())));
                    count++;
                }
                more = result.hasNext();
            } while (more);
        } catch (IOException e) {
            throw new IllegalStateException("Ошибка экспорта CSV", e);
        }
        audit.log(actor.getId(), "EXPORT_ORDERS", "ORDER", null, "Выгружено заказов: " + count);
        return text.toString();
    }

    public Map<String, Object> preview(User actor, String text, Mode mode) {
        Parsed parsed = parse(text, mode, true);
        String receipt = jwt.createCsvReceipt(actor.getId(), fingerprint(text, mode));
        return Map.of("validCount", parsed.rows().size(), "invalidCount", parsed.errors().size(),
                "errors", parsed.errors(), "previewToken", receipt);
    }

    public Map<String, Object> apply(User actor, String text, Mode mode, String receipt) {
        validateSize(text);
        if (!jwt.verifyCsvReceipt(receipt, actor.getId(), fingerprint(text, mode))) {
            throw ApiError.badRequest("Сначала проверьте этот CSV-файл в выбранном режиме");
        }
        return importRows(actor, text, mode, true);
    }

    public Map<String, Object> importCsv(User actor, String text) {
        return importRows(actor, text, Mode.NEW_ONLY, false);
    }

    private Map<String, Object> importRows(User actor, String text, Mode mode, boolean requireCode) {
        Parsed parsed = parse(text, mode, requireCode);
        List<Map<String, Object>> errors = new ArrayList<>(parsed.errors());
        int created = 0;
        int updated = 0;
        for (Row row : parsed.rows()) {
            try {
                boolean existed = Boolean.TRUE.equals(transactions.execute(transaction -> saveRow(actor, row, mode)));
                if (existed) updated++;
                else created++;
            } catch (ApiError e) {
                errors.add(error(row.record(), e.getMessage()));
            } catch (DataIntegrityViolationException | OptimisticLockingFailureException e) {
                errors.add(error(row.record(), "Строка конфликтует с существующей записью"));
            }
        }
        audit.log(actor.getId(), "IMPORT_ORDERS", "ORDER", null,
                "Создано: " + created + ", обновлено: " + updated + ", ошибок: " + errors.size());
        return Map.of("imported", created + updated, "created", created, "updated", updated,
                "failed", errors.size(), "errorsCount", errors.size(), "errors", errors);
    }

    private boolean saveRow(User actor, Row row, Mode mode) {
        var client = clients.findById(row.clientId()).orElseThrow(() -> ApiError.badRequest("Клиент не найден"));
        Order order = row.code() == null ? null : orders.findByExternalCode(row.code()).orElse(null);
        boolean existed = order != null;
        if (existed && mode == Mode.NEW_ONLY) throw ApiError.conflict("external_code уже существует");
        if (!existed) {
            order = new Order(client, row.status(), row.total());
            if (row.code() != null) order.setExternalCode(row.code());
        }
        order.setClient(client);
        order.setStatus(row.status());
        // Для заказов с позициями сумма по-прежнему определяется каталогом и зафиксированными ценами.
        if (order.getItems().isEmpty()) order.setTotalCost(row.total());
        if (!existed && row.createdAt() != null) order.setCreatedAt(row.createdAt());
        if (row.urgent() != null) order.setUrgent(row.urgent());
        if (row.description() != null) order.setDescription(row.description());
        if (row.tags() != null) {
            order.getTags().clear();
            order.getTags().addAll(row.tags());
        }
        order.touch();
        orders.saveAndFlush(order);
        audit.log(actor.getId(), existed ? "UPDATE_ORDER" : "CREATE_ORDER", "ORDER", order.getId(),
                order.getUuid(), "Импорт CSV");
        return existed;
    }

    private Parsed parse(String text, Mode mode, boolean requireCode) {
        validateSize(text);
        text = text.stripLeading();
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        String firstLine = text.lines().findFirst().orElse("");
        char delimiter = firstLine.contains(";") ? ';' : ',';
        var format = CSVFormat.DEFAULT.builder().setDelimiter(delimiter).setHeader().setSkipHeaderRecord(true)
                .setTrim(true).get();
        List<Row> rows = new ArrayList<>();
        List<Map<String, Object>> errors = new ArrayList<>();
        Set<String> codes = new HashSet<>();
        try (var parser = format.parse(new java.io.StringReader(text))) {
            if (!parser.getHeaderNames().containsAll(List.of("client_id", "total_cost"))
                    || requireCode && !parser.getHeaderNames().contains("external_code")) {
                throw ApiError.badRequest("Ожидаются колонки client_id, total_cost"
                        + (requireCode ? " и external_code" : ""));
            }
            for (CSVRecord record : parser) {
                if (record.getRecordNumber() > 2000) throw ApiError.badRequest("В CSV допустимо не более 2000 строк");
                try {
                    Row row = validateRow(record, requireCode);
                    if (row.code() != null && !codes.add(row.code())) throw ApiError.badRequest("Повтор external_code в CSV");
                    if (mode == Mode.NEW_ONLY && row.code() != null && orders.findByExternalCode(row.code()).isPresent()) {
                        throw ApiError.conflict("external_code уже существует");
                    }
                    rows.add(row);
                } catch (ApiError | IllegalArgumentException e) {
                    errors.add(error(record.getRecordNumber() + 1,
                            e instanceof ApiError ? e.getMessage() : "Некорректное число или структура строки"));
                }
            }
        } catch (IOException | java.io.UncheckedIOException | IllegalArgumentException e) {
            throw ApiError.badRequest("Некорректный формат CSV");
        }
        if (rows.isEmpty() && errors.isEmpty()) throw ApiError.badRequest("CSV не содержит строк данных");
        return new Parsed(rows, errors);
    }

    private Row validateRow(CSVRecord record, boolean requireCode) {
        if (!record.isConsistent()) throw ApiError.badRequest("Число столбцов не совпадает с заголовком");
        int clientId = Integer.parseInt(record.get("client_id"));
        if (!clients.existsById(clientId)) throw ApiError.badRequest("Клиент не найден");
        BigDecimal total = new BigDecimal(record.get("total_cost").replace(',', '.'));
        if (total.signum() < 0 || total.scale() > 2 || total.compareTo(new BigDecimal("9999999999.99")) > 0) {
            throw ApiError.badRequest("Некорректная сумма total_cost");
        }
        String status = cell(record, "status");
        status = status == null || status.isBlank() ? Order.STATUS_NEW : status.toUpperCase(Locale.ROOT);
        OrderService.requireStatus(status);
        String code = cell(record, "external_code");
        if (code != null && code.isBlank()) code = null;
        if ((requireCode && code == null) || (code != null && !code.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,79}"))) {
            throw ApiError.badRequest("Некорректный external_code");
        }
        String rawUrgent = cell(record, "urgent");
        Boolean urgent = switch (rawUrgent == null ? "" : rawUrgent.toLowerCase(Locale.ROOT)) {
            case "" -> null;
            case "true" -> true;
            case "false" -> false;
            default -> throw ApiError.badRequest("urgent должен быть true или false");
        };
        String description = cell(record, "description");
        if (description != null && description.length() > 1000) throw ApiError.badRequest("description слишком длинное");
        String rawTags = cell(record, "tags");
        Set<String> tags = null;
        if (rawTags != null) {
            tags = new HashSet<>();
            if (!rawTags.isBlank()) {
                for (String tag : rawTags.split("\\|", -1)) {
                    if (tag.isBlank() || tag.trim().length() > 40) throw ApiError.badRequest("Некорректный тег");
                    tags.add(tag.trim());
                }
            }
            if (tags.size() > 20) throw ApiError.badRequest("Не более 20 тегов");
        }
        return new Row(record.getRecordNumber() + 1, clientId, total, status, code, urgent, description, tags,
                OrderService.parseCsvDateTime(cell(record, "created_at")));
    }

    private static String cell(CSVRecord record, String column) {
        return record.isMapped(column) ? record.get(column) : null;
    }

    private static void validateSize(String text) {
        if (text.isBlank() || text.length() > 2_000_000) throw ApiError.badRequest("CSV пуст или слишком велик");
    }

    private static String fingerprint(String text, Mode mode) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return mode.name() + ":" + HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String spreadsheetCell(String text) {
        if (text == null || text.isEmpty()) return text;
        return text.stripLeading().matches("(?s)^[=+@-].*") ? "'" + text : text;
    }

    private static Map<String, Object> error(long record, String message) {
        return Map.of("row", record, "line", record, "error", message);
    }

    private record Row(long record, int clientId, BigDecimal total, String status, String code,
                       Boolean urgent, String description, Set<String> tags, LocalDateTime createdAt) {}
    private record Parsed(List<Row> rows, List<Map<String, Object>> errors) {}
}
