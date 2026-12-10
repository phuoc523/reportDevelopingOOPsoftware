package com.scentstation.identity.dto.response;

import com.scentstation.identity.entity.AccountStatus;
import com.scentstation.identity.entity.Role;
import java.util.Set;

public record AuthResponse(
    String token, String tokenType, Long userId, String username, String role,
    Set<Role> roles, AccountStatus status, Long tenantId
) {}
