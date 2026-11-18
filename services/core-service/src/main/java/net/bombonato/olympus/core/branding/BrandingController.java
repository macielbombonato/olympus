package net.bombonato.olympus.core.branding;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;

import net.bombonato.olympus.common.security.CurrentUser;

@RestController
@RequestMapping("/branding")
public class BrandingController {

    private final BrandingService service;

    public BrandingController(BrandingService service) {
        this.service = service;
    }

    /**
     * Public at the filter ({@code olympus.public-get-paths}) so the login page and the browser tab can be
     * branded before sign-in. Exposes only the display name and the palette id.
     */
    @GetMapping
    public BrandingResponse get() {
        return service.get();
    }

    @PutMapping
    @PreAuthorize("@perm.has('BRANDING_MANAGE')")
    public BrandingResponse update(@Valid @RequestBody BrandingRequest request) {
        return service.update(CurrentUser.get(), request);
    }
}
