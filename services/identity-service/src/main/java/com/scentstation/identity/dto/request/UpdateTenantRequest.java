package com.scentstation.identity.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

public record UpdateTenantRequest(@Size(max=160) String name, @Valid TenantProfile profile) {}
