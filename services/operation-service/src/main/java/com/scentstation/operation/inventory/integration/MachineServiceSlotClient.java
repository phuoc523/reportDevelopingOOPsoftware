package com.scentstation.operation.inventory.integration;

import com.scentstation.operation.inventory.dto.response.MachineSlotInfo;
import com.scentstation.operation.inventory.exception.MachineSlotUnavailableException;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Reads the authoritative machine/slot state owned by Machine Service. */
@Component
@Profile("!test")
public class MachineServiceSlotClient implements MachineSlotClient {
    private final RestClient client;
    private final String serviceKey;

    public MachineServiceSlotClient(
            RestClient.Builder builder,
            @Value("${machine-service.base-url:http://localhost:8084}") String baseUrl,
            @Value("${security.internal.service-key:}") String serviceKey
    ) {
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
        requestFactory.setReadTimeout(Duration.ofSeconds(3));
        this.client = builder.baseUrl(baseUrl).requestFactory(requestFactory).build();
        this.serviceKey = serviceKey;
    }

    @Override
    public MachineSlotInfo getSlot(Long tenantId, Long machineId, Long slotId) {
        try {
            MachineSlotSnapshot snapshot = client.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/internal/machines/{machineId}/slots/{slotId}")
                            .queryParam("tenantId", tenantId)
                            .build(machineId, slotId))
                    .header("X-Internal-Service-Key", serviceKey)
                    .retrieve()
                    .body(MachineSlotSnapshot.class);

            if (snapshot == null
                    || !machineId.equals(snapshot.machineId())
                    || !slotId.equals(snapshot.slotId())
                    || !tenantId.toString().equals(snapshot.tenantId())) {
                throw new MachineSlotUnavailableException(machineId, slotId);
            }

            Long productId = parseProductId(snapshot.productId(), machineId, slotId);
            boolean maintenance = isMaintenanceReason(snapshot.reason());
            boolean blockedForInstall = isBlockedForInstallReason(snapshot.reason());
            boolean installable = (snapshot.machineAvailable() && snapshot.slotAvailable())
                    || (!maintenance && !blockedForInstall);
            return MachineSlotInfo.builder()
                    .tenantId(tenantId)
                    .machineId(machineId)
                    .slotId(slotId)
                    .productId(productId)
                    .active(installable)
                    .maintenanceMode(maintenance)
                    .build();
        } catch (RestClientException | IllegalArgumentException exception) {
            throw new MachineSlotUnavailableException(machineId, slotId);
        }
    }

    @Override
    public void setSlotEnabled(Long machineId, Long slotId, boolean enabled) {
        if (machineId == null || slotId == null) {
            return;
        }
        client.patch()
                .uri("/internal/machines/{machineId}/slots/{slotId}/enabled", machineId, slotId)
                .header("X-Internal-Service-Key", serviceKey)
                .body(java.util.Map.of("enabled", enabled))
                .retrieve()
                .toBodilessEntity();
    }

    private static Long parseProductId(String productId, Long machineId, Long slotId) {
        if (productId == null || productId.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(productId.trim());
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(
                    "Invalid product reference on machine " + machineId + " slot " + slotId,
                    exception);
        }
    }

    private static boolean isMaintenanceReason(String reason) {
        return reason != null && reason.toLowerCase(java.util.Locale.ROOT).contains("maintenance");
    }

    private static boolean isBlockedForInstallReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return false;
        }
        String lower = reason.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("revoked")
                || lower.contains("disabled")
                || lower.contains("error");
    }

    private record MachineSlotSnapshot(
            Long machineId,
            String tenantId,
            Long slotId,
            String productId,
            boolean machineAvailable,
            boolean slotAvailable,
            String reason
    ) {
    }
}
