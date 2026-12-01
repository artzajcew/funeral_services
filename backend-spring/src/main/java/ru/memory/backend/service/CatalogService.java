package ru.memory.backend.service;

import ru.memory.backend.error.ApiError;

import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.memory.backend.dto.CatalogDto;
import ru.memory.backend.domain.User;
import ru.memory.backend.repository.ServiceRepository;

import java.util.List;

@Service
public class CatalogService {
    private final ServiceRepository services;
    private final AuditService audit;

    public CatalogService(ServiceRepository services, AuditService audit) {
        this.services = services;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<CatalogDto.Entry> list(boolean includeInactive) {
        return services.findAll(Sort.by("id")).stream()
                .filter(service -> includeInactive || service.isActive())
                .map(CatalogService::dto).toList();
    }

    @Transactional
    public CatalogDto.Entry save(User actor, Integer id, CatalogDto.Write body) {
        String name = body.name().trim();
        var service = id == null
                ? new ru.memory.backend.domain.Service(name, body.price())
                : services.findById(id).orElseThrow(() -> ApiError.notFound("Услуга не найдена"));
        services.findByName(name).filter(existing -> !existing.getId().equals(id)).ifPresent(existing -> {
            throw ApiError.conflict("Услуга с таким названием уже существует");
        });
        service.setName(name);
        service.setPrice(body.price());
        if (body.active() != null) {
            service.setActive(body.active());
        }
        services.save(service);
        audit.log(actor.getId(), id == null ? "CREATE_SERVICE" : "UPDATE_SERVICE", "SERVICE",
                service.getId(), service.getUuid(), name);
        return dto(service);
    }

    private static CatalogDto.Entry dto(ru.memory.backend.domain.Service service) {
        return new CatalogDto.Entry(service.getId(), service.getName(), service.getPrice(), service.isActive());
    }
}
