package ru.memory.backend.controller;

import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.memory.backend.dto.OrderDto;
import ru.memory.backend.filter.OrderQuery;
import ru.memory.backend.security.UserPrincipal;
import ru.memory.backend.service.CsvService;
import ru.memory.backend.service.OrderService;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

@RestController
@RequestMapping("/api/orders")
public class OrderController {
    private final OrderService orders;
    private final CsvService csv;

    public OrderController(OrderService orders, CsvService csv) {
        this.orders = orders;
        this.csv = csv;
    }

    @GetMapping
    public Map<String, Object> list(
            @AuthenticationPrincipal UserPrincipal principal,
            @RequestParam(required = false) String search, @RequestParam(required = false) String status,
            @RequestParam(required = false) Integer clientId, @RequestParam(required = false) LocalDate dateFrom,
            @RequestParam(required = false) LocalDate dateTo, @RequestParam(required = false) BigDecimal minCost,
            @RequestParam(required = false) BigDecimal maxCost, @RequestParam(required = false) String archived,
            @RequestParam(defaultValue = "created_at") String sortBy, @RequestParam(defaultValue = "DESC") String sortDir,
            @RequestParam(required = false) Integer serviceId, @RequestParam(required = false) Boolean urgent,
            @RequestParam(required = false) String priority, @RequestParam(required = false) String tag,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "10") int limit) {
        return orders.list(principal.getUser(), new OrderQuery(search, status, clientId, dateFrom, dateTo,
                minCost, maxCost, archived, sortBy, sortDir, serviceId, urgent, priority, tag, page, limit));
    }

    @GetMapping("/{id}")
    public OrderDto.View detail(@AuthenticationPrincipal UserPrincipal principal, @PathVariable String id) {
        return orders.detail(principal.getUser(), id);
    }

    @PostMapping
    public ResponseEntity<OrderDto.View> create(@AuthenticationPrincipal UserPrincipal principal,
                                               @Valid @RequestBody OrderDto.Create body) {
        return ResponseEntity.status(201).body(orders.create(principal.getUser(), body));
    }

    @PutMapping("/{id}")
    public OrderDto.View update(@AuthenticationPrincipal UserPrincipal principal, @PathVariable String id,
                                @Valid @RequestBody OrderDto.Update body) {
        return orders.update(principal.getUser(), id, body);
    }

    @PatchMapping("/{id}/status")
    public OrderDto.View status(@AuthenticationPrincipal UserPrincipal principal, @PathVariable String id,
                                @Valid @RequestBody OrderDto.Status body) {
        return orders.status(principal.getUser(), id, body);
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> archive(@AuthenticationPrincipal UserPrincipal principal, @PathVariable String id) {
        return orders.archive(principal.getUser(), id);
    }

    @PostMapping("/{id}/archive")
    public Map<String, Object> archiveLegacy(@AuthenticationPrincipal UserPrincipal principal, @PathVariable String id) {
        return orders.archive(principal.getUser(), id);
    }

    @PostMapping("/{id}/restore")
    public Map<String, Object> restore(@AuthenticationPrincipal UserPrincipal principal, @PathVariable String id) {
        return orders.restore(principal.getUser(), id);
    }

    @DeleteMapping("/{id}/permanent")
    public Map<String, Object> permanent(@AuthenticationPrincipal UserPrincipal principal, @PathVariable String id) {
        return orders.delete(principal.getUser(), id);
    }

    @GetMapping({"/{id}/notes", "/{id}/comments"})
    public Map<String, Object> listNotes(@AuthenticationPrincipal UserPrincipal principal, @PathVariable String id) {
        return orders.listComments(principal.getUser(), id);
    }

    @PostMapping({"/{id}/notes", "/{id}/comments"})
    public ResponseEntity<OrderDto.NoteView> addNote(@AuthenticationPrincipal UserPrincipal principal,
                                                     @PathVariable String id, @Valid @RequestBody OrderDto.Note body) {
        return ResponseEntity.status(201).body(orders.addComment(principal.getUser(), id, body));
    }

    @PutMapping({"/{id}/notes/{noteId}", "/{id}/comments/{noteId}"})
    public OrderDto.NoteView editNote(@AuthenticationPrincipal UserPrincipal principal,
                                      @PathVariable String id, @PathVariable Integer noteId,
                                      @Valid @RequestBody OrderDto.Note body) {
        return orders.editComment(principal.getUser(), id, noteId, body);
    }

    @DeleteMapping({"/{id}/notes/{noteId}", "/{id}/comments/{noteId}"})
    public Map<String, Object> deleteNote(@AuthenticationPrincipal UserPrincipal principal,
                                          @PathVariable String id, @PathVariable Integer noteId) {
        return orders.deleteComment(principal.getUser(), id, noteId);
    }

    @PostMapping("/bulk")
    public Map<String, Object> bulk(@AuthenticationPrincipal UserPrincipal principal,
                                    @Valid @RequestBody OrderDto.Bulk body) {
        return orders.bulk(principal.getUser(), body);
    }

    @GetMapping("/export")
    public ResponseEntity<String> export(
            @AuthenticationPrincipal UserPrincipal principal,
            @RequestParam(required = false) String search, @RequestParam(required = false) String status,
            @RequestParam(required = false) Integer clientId, @RequestParam(required = false) LocalDate dateFrom,
            @RequestParam(required = false) LocalDate dateTo, @RequestParam(required = false) BigDecimal minCost,
            @RequestParam(required = false) BigDecimal maxCost, @RequestParam(required = false) String archived,
            @RequestParam(defaultValue = "id") String sortBy, @RequestParam(defaultValue = "ASC") String sortDir,
            @RequestParam(required = false) Integer serviceId, @RequestParam(required = false) Boolean urgent,
            @RequestParam(required = false) String priority, @RequestParam(required = false) String tag) {
        var query = new OrderQuery(search, status, clientId, dateFrom, dateTo, minCost, maxCost,
                archived, sortBy, sortDir, serviceId, urgent, priority, tag, 1, 100);
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=orders_export.csv")
                .contentType(MediaType.parseMediaType("text/csv; charset=utf-8"))
                .body(csv.exportCsv(principal.getUser(), query));
    }

    @PostMapping("/import")
    public Map<String, Object> importLegacy(@AuthenticationPrincipal UserPrincipal principal,
                                             @RequestBody String text) {
        return csv.importCsv(principal.getUser(), text);
    }

    @PostMapping("/import/preview")
    public Map<String, Object> preview(@AuthenticationPrincipal UserPrincipal principal,
                                        @RequestParam(defaultValue = "NEW_ONLY") CsvService.Mode mode,
                                        @RequestBody String text) {
        return csv.preview(principal.getUser(), text, mode);
    }

    @PostMapping("/import/apply")
    public Map<String, Object> apply(@AuthenticationPrincipal UserPrincipal principal,
                                      @RequestParam(defaultValue = "NEW_ONLY") CsvService.Mode mode,
                                      @RequestHeader("X-CSV-Preview") String preview, @RequestBody String text) {
        return csv.apply(principal.getUser(), text, mode, preview);
    }
}
