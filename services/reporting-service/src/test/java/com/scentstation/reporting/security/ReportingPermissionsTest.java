package com.scentstation.reporting.security;

import com.scentstation.reporting.dto.integration.IdentityActor;
import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class ReportingPermissionsTest {
    @Test
    void permissionsComeOnlyFromVerifiedIdentityGrants() {
        var actor = new IdentityActor(1L, "user", 12L, Set.of("BRAND_ADMIN"),
                Set.of("REPORT_READ", "REPORT_EXPORT"), Set.of(), Set.of());
        assertTrue(ReportingPermissions.has(actor, ReportingPermissions.READ));
        assertTrue(ReportingPermissions.has(actor, ReportingPermissions.EXPORT));
        assertFalse(ReportingPermissions.has(actor, ReportingPermissions.PLATFORM));
    }
    @Test
    void reportingTrustsIntrospectedGrantContractInsteadOfRebuildingRoleMatrix() {
        var actor = new IdentityActor(1L, "user", 12L, Set.of("TECHNICIAN"),
                Set.of("REPORT_READ", "REPORT_EXPORT", "PLATFORM_REPORT_READ"), Set.of(), Set.of());
        assertTrue(ReportingPermissions.has(actor, ReportingPermissions.READ));
        assertTrue(ReportingPermissions.has(actor, ReportingPermissions.EXPORT));
        assertFalse(ReportingPermissions.has(actor, ReportingPermissions.PLATFORM));
    }
}
