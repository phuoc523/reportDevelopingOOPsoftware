package com.scentstation.identity.controller;

import com.scentstation.identity.dto.response.AccountResponse;
import com.scentstation.identity.service.AccountAdminService;
import com.scentstation.identity.service.AccountSearch;

import com.scentstation.identity.dto.request.AccountRequests.*;
import com.scentstation.identity.dto.response.SearchPage;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class AdminUserController {
    private final AccountAdminService service;
    public AdminUserController(AccountAdminService service) { this.service = service; }

    @PostMapping("/platform/users") @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@accessPolicy.platform()")
    public AccountResponse createPlatform(@Valid @RequestBody Create r) { return service.create(r, true); }

    @PostMapping("/brand/users") @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@accessPolicy.has('BRAND_USER_MANAGE')")
    public AccountResponse createBrand(@Valid @RequestBody Create r) { return service.create(r, false); }

    @GetMapping("/platform/users")
    @PreAuthorize("@accessPolicy.platform()")
    public List<AccountResponse> listPlatform(@RequestParam(required=false) Long tenantId) { return service.list(true, tenantId); }

    @GetMapping("/brand/users")
    @PreAuthorize("@accessPolicy.has('BRAND_USER_MANAGE')")
    public List<AccountResponse> listBrand() { return service.list(false, null); }

    @GetMapping("/brand/users/technicians")
    @PreAuthorize("@accessPolicy.platform() or @accessPolicy.has('MAINTENANCE_MANAGE') or @accessPolicy.has('BRAND_USER_MANAGE')")
    public List<AccountResponse> listBrandTechnicians(@RequestParam(required = false) Long tenantId) {
        return service.listTechnicians(tenantId);
    }

    @GetMapping("/platform/users/search")
    @PreAuthorize("@accessPolicy.platform()")
    public SearchPage<AccountResponse> searchPlatform(@RequestParam(required = false) Long tenantId,
        @ModelAttribute AccountSearch filters, @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "25") int size) {
        return service.search(true, tenantId, filters, page, size);
    }

    @GetMapping("/brand/users/search")
    @PreAuthorize("@accessPolicy.has('BRAND_USER_MANAGE')")
    public SearchPage<AccountResponse> searchBrand(@RequestParam(required = false) Long tenantId,
        @ModelAttribute AccountSearch filters, @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "25") int size) {
        return service.search(false, tenantId, filters, page, size);
    }

    @GetMapping("/platform/users/{id}")
    @PreAuthorize("@accessPolicy.platform()")
    public AccountResponse detailPlatform(@PathVariable Long id) { return service.detail(id, true); }

    @GetMapping("/brand/users/{id}")
    @PreAuthorize("@accessPolicy.has('BRAND_USER_MANAGE')")
    public AccountResponse detailBrand(@PathVariable Long id) { return service.detail(id, false); }

    @PatchMapping("/platform/users/{id}")
    @PreAuthorize("@accessPolicy.platform()")
    public AccountResponse updatePlatform(@PathVariable Long id, @Valid @RequestBody Profile r) {
        return service.updateProfile(id, r, true);
    }

    @PatchMapping("/brand/users/{id}")
    @PreAuthorize("@accessPolicy.has('BRAND_USER_MANAGE')")
    public AccountResponse updateBrand(@PathVariable Long id, @Valid @RequestBody Profile r) {
        return service.updateProfile(id, r, false);
    }

    @PatchMapping("/platform/users/{id}/roles")
    @PreAuthorize("@accessPolicy.platform()")
    public AccountResponse rolesPlatform(@PathVariable Long id, @Valid @RequestBody Roles r) { return service.roles(id, r, true); }

    @PatchMapping("/brand/users/{id}/roles")
    @PreAuthorize("@accessPolicy.has('BRAND_USER_MANAGE')")
    public AccountResponse rolesBrand(@PathVariable Long id, @Valid @RequestBody Roles r) { return service.roles(id, r, false); }

    @PatchMapping("/platform/users/{id}/grants")
    @PreAuthorize("@accessPolicy.platform()")
    public AccountResponse grantsPlatform(@PathVariable Long id, @Valid @RequestBody Grants r) { return service.grants(id, r, true); }

    @PatchMapping("/brand/users/{id}/grants")
    @PreAuthorize("@accessPolicy.has('BRAND_USER_MANAGE')")
    public AccountResponse grantsBrand(@PathVariable Long id, @Valid @RequestBody Grants r) { return service.grants(id, r, false); }

    @PatchMapping("/platform/users/{id}/status")
    @PreAuthorize("@accessPolicy.platform()")
    public AccountResponse statusPlatform(@PathVariable Long id, @Valid @RequestBody Status r) { return service.status(id, r, true); }

    @PatchMapping("/brand/users/{id}/status")
    @PreAuthorize("@accessPolicy.has('BRAND_USER_MANAGE')")
    public AccountResponse statusBrand(@PathVariable Long id, @Valid @RequestBody Status r) { return service.status(id, r, false); }

    @PatchMapping("/platform/users/{id}/scopes")
    @PreAuthorize("@accessPolicy.platform()")
    public AccountResponse scopesPlatform(@PathVariable Long id, @Valid @RequestBody Scopes r) { return service.scopes(id, r, true); }

    @PatchMapping("/brand/users/{id}/scopes")
    @PreAuthorize("@accessPolicy.has('BRAND_USER_MANAGE')")
    public AccountResponse scopesBrand(@PathVariable Long id, @Valid @RequestBody Scopes r) { return service.scopes(id, r, false); }

    @PostMapping("/platform/users/{id}/reset-password") @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@accessPolicy.platform()")
    public void resetPlatform(@PathVariable Long id, @Valid @RequestBody Password r) { service.resetPassword(id, r, true); }

    @PostMapping("/brand/users/{id}/reset-password") @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@accessPolicy.has('BRAND_USER_MANAGE')")
    public void resetBrand(@PathVariable Long id, @Valid @RequestBody Password r) { service.resetPassword(id, r, false); }

    @PostMapping("/platform/users/{id}/approve")
    @PreAuthorize("@accessPolicy.platform()")
    public AccountResponse approvePlatform(@PathVariable Long id) { return service.approveRegistration(id, true); }

    @PostMapping("/brand/users/{id}/approve")
    @PreAuthorize("@accessPolicy.has('BRAND_USER_MANAGE')")
    public AccountResponse approveBrand(@PathVariable Long id) { return service.approveRegistration(id, false); }

    @PostMapping("/platform/users/{id}/reject")
    @PreAuthorize("@accessPolicy.platform()")
    public AccountResponse rejectPlatform(@PathVariable Long id) { return service.rejectRegistration(id, true); }

    @PostMapping("/brand/users/{id}/reject")
    @PreAuthorize("@accessPolicy.has('BRAND_USER_MANAGE')")
    public AccountResponse rejectBrand(@PathVariable Long id) { return service.rejectRegistration(id, false); }
}
