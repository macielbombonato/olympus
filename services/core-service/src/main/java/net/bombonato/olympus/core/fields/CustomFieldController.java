package net.bombonato.olympus.core.fields;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;

import net.bombonato.olympus.common.security.CurrentUser;

@RestController
@RequestMapping("/custom-fields")
public class CustomFieldController {

    private final CustomFieldService service;

    public CustomFieldController(CustomFieldService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public List<CustomFieldResponse> list() {
        return service.list(CurrentUser.get());
    }

    @PostMapping
    @PreAuthorize("@perm.has('CUSTOM_FIELD_MANAGE')")
    public ResponseEntity<CustomFieldResponse> create(@Valid @RequestBody CustomFieldRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(CurrentUser.get(), request));
    }

    @PutMapping("/{id}")
    @PreAuthorize("@perm.has('CUSTOM_FIELD_MANAGE')")
    public CustomFieldResponse update(@PathVariable UUID id, @Valid @RequestBody CustomFieldRequest request) {
        return service.update(CurrentUser.get(), id, request);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("@perm.has('CUSTOM_FIELD_MANAGE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        service.delete(CurrentUser.get(), id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/values/{userId}")
    @PreAuthorize("@perm.selfOr(#userId, 'USER_VIEW')")
    public List<FieldValueResponse> readValues(@PathVariable UUID userId) {
        return service.readValues(CurrentUser.get(), userId);
    }

    @PutMapping("/values/{userId}")
    @PreAuthorize("@perm.selfOr(#userId, 'USER_EDIT')")
    public List<FieldValueResponse> writeValues(@PathVariable UUID userId, @Valid @RequestBody List<@Valid FieldValueInput> values) {
        return service.writeValues(CurrentUser.get(), userId, values);
    }
}
