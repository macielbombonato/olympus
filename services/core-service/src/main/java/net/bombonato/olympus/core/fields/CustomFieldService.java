package net.bombonato.olympus.core.fields;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.config.OlympusProperties;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ApiException;

@Service
public class CustomFieldService {

    private final CustomFieldRepository fields;
    private final CustomFieldValueRepository values;
    private final AuditPublisher audit;
    private final OlympusProperties olympus;

    public CustomFieldService(
            CustomFieldRepository fields,
            CustomFieldValueRepository values,
            AuditPublisher audit,
            OlympusProperties olympus) {
        this.fields = fields;
        this.values = values;
        this.audit = audit;
        this.olympus = olympus;
    }

    @Transactional(readOnly = true)
    public List<CustomFieldResponse> list(OlympusPrincipal caller) {
        return fields.findByTenantKeyOrderBySortOrderAscNameAsc(caller.tenantKey()).stream()
                .map(CustomFieldResponse::from)
                .toList();
    }

    @Transactional
    public CustomFieldResponse create(OlympusPrincipal caller, CustomFieldRequest request) {
        List<String> options = prepare(request);
        if (fields.existsByTenantKeyAndName(caller.tenantKey(), request.name())) {
            throw ApiException.conflict("A custom field named '" + request.name() + "' already exists");
        }
        Instant now = Instant.now();
        CustomFieldEntity row = new CustomFieldEntity();
        row.setId(UUID.randomUUID());
        row.setTenantKey(caller.tenantKey());
        apply(row, request, options, now);
        row.setCreatedAt(now);
        CustomFieldEntity saved = fields.save(row);
        audit.record(olympus.getServiceName(), "custom-field", saved.getId(), "CREATE", saved.getName());
        return CustomFieldResponse.from(saved);
    }

    @Transactional
    public CustomFieldResponse update(OlympusPrincipal caller, UUID id, CustomFieldRequest request) {
        CustomFieldEntity row = fields.findByIdAndTenantKey(id, caller.tenantKey())
                .orElseThrow(() -> ApiException.notFound("Custom field"));
        List<String> options = prepare(request);
        if (fields.existsByTenantKeyAndNameAndIdNot(caller.tenantKey(), request.name(), id)) {
            throw ApiException.conflict("A custom field named '" + request.name() + "' already exists");
        }
        apply(row, request, options, Instant.now());
        CustomFieldEntity saved = fields.save(row);
        audit.record(olympus.getServiceName(), "custom-field", saved.getId(), "UPDATE", saved.getName());
        return CustomFieldResponse.from(saved);
    }

    @Transactional
    public void delete(OlympusPrincipal caller, UUID id) {
        CustomFieldEntity row = fields.findByIdAndTenantKey(id, caller.tenantKey())
                .orElseThrow(() -> ApiException.notFound("Custom field"));
        fields.delete(row);
        audit.record(olympus.getServiceName(), "custom-field", id, "DELETE", row.getName());
    }

    @Transactional(readOnly = true)
    public List<FieldValueResponse> readValues(OlympusPrincipal caller, UUID userId) {
        Map<UUID, CustomFieldEntity> byId = index(caller.tenantKey());
        return values.findByUserIdAndField_TenantKey(userId, caller.tenantKey()).stream()
                .filter(row -> byId.containsKey(row.getField().getId()))
                .sorted((a, b) -> {
                    CustomFieldEntity left = byId.get(a.getField().getId());
                    CustomFieldEntity right = byId.get(b.getField().getId());
                    int order = Integer.compare(left.getSortOrder(), right.getSortOrder());
                    return order != 0 ? order : left.getName().compareTo(right.getName());
                })
                .map(row -> new FieldValueResponse(row.getField().getId(), row.getValue()))
                .toList();
    }

    @Transactional
    public List<FieldValueResponse> writeValues(OlympusPrincipal caller, UUID userId, List<FieldValueInput> inputs) {
        if (inputs == null) {
            throw ApiException.badRequest("values are required");
        }
        List<CustomFieldEntity> defined = fields.findByTenantKeyOrderBySortOrderAscNameAsc(caller.tenantKey());
        Map<UUID, CustomFieldEntity> byId = new HashMap<>();
        for (CustomFieldEntity field : defined) {
            byId.put(field.getId(), field);
        }
        Map<UUID, String> merged = new HashMap<>();
        for (CustomFieldValueEntity existing : values.findByUserIdAndField_TenantKey(userId, caller.tenantKey())) {
            merged.put(existing.getField().getId(), existing.getValue());
        }
        Set<UUID> seen = new HashSet<>();
        for (FieldValueInput input : inputs) {
            if (input.fieldId() == null || !seen.add(input.fieldId())) {
                throw ApiException.badRequest("duplicate or missing fieldId");
            }
            CustomFieldEntity field = byId.get(input.fieldId());
            if (field == null) {
                throw ApiException.badRequest("Unknown custom field");
            }
            String normalized = CustomFieldValueValidator.normalize(
                    field.getType(), optionsOf(field), false, input.value());
            if (normalized == null) {
                merged.remove(field.getId());
            } else {
                merged.put(field.getId(), normalized);
            }
        }
        for (CustomFieldEntity field : defined) {
            String checked = CustomFieldValueValidator.normalize(
                    field.getType(), optionsOf(field), field.isRequired(), merged.get(field.getId()));
            if (checked == null) {
                merged.remove(field.getId());
            } else {
                merged.put(field.getId(), checked);
            }
        }
        for (CustomFieldEntity field : defined) {
            String desired = merged.get(field.getId());
            var existing = values.findByField_IdAndUserId(field.getId(), userId);
            if (desired == null) {
                existing.ifPresent(values::delete);
            } else if (existing.isEmpty()) {
                CustomFieldValueEntity row = new CustomFieldValueEntity();
                row.setId(UUID.randomUUID());
                row.setField(field);
                row.setUserId(userId);
                row.setValue(desired);
                values.save(row);
            } else if (!desired.equals(existing.get().getValue())) {
                existing.get().setValue(desired);
                values.save(existing.get());
            }
        }
        audit.record(olympus.getServiceName(), "custom-field-value", userId, "UPDATE",
                "fields=" + merged.size());
        return defined.stream()
                .filter(field -> merged.get(field.getId()) != null)
                .map(field -> new FieldValueResponse(field.getId(), merged.get(field.getId())))
                .toList();
    }

    private static List<String> prepare(CustomFieldRequest request) {
        CustomFieldValueValidator.validateDefinition(
                request.name(), request.label(), request.type(), request.defaultValue(), request.options());
        return CustomFieldValueValidator.cleanOptions(request.type(), request.options());
    }

    private static void apply(CustomFieldEntity row, CustomFieldRequest request, List<String> options, Instant now) {
        row.setName(request.name());
        row.setLabel(request.label().trim());
        row.setType(request.type());
        row.setDefaultValue(blankToNull(request.defaultValue()));
        row.setRequired(request.required());
        row.setSortOrder(request.sortOrder() == null ? 0 : request.sortOrder());
        row.setOptions(options.isEmpty() ? null : options);
        row.setUpdatedAt(now);
    }

    private static List<String> optionsOf(CustomFieldEntity field) {
        return field.getOptions() == null ? List.of() : field.getOptions();
    }

    private Map<UUID, CustomFieldEntity> index(String tenantKey) {
        Map<UUID, CustomFieldEntity> byId = new HashMap<>();
        for (CustomFieldEntity field : fields.findByTenantKeyOrderBySortOrderAscNameAsc(tenantKey)) {
            byId.put(field.getId(), field);
        }
        return byId;
    }

    private static String blankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
