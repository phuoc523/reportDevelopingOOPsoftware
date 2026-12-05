package com.scentstation.identity.tenant;

// TV1 [P1-01/P1-11] Trừu tượng hóa hợp đồng cache hồ sơ tenant; implementation có thể thay thế qua interface.
public interface TenantProfileCache {
    TenantProfileSnapshot get(Long tenantId);

    void put(Long tenantId, TenantProfileSnapshot profile);

    void evict(Long tenantId);
}
