package com.scentstation.operation.maintenance.client;

import com.scentstation.operation.maintenance.entity.MaintenanceTicket;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
@Slf4j
public class MaintenanceNotificationClient {
    private static final String SERVICE_PRINCIPAL_ID = "operation-service";
    private static final List<String> ADMIN_AND_OPS_ROLES = List.of(
            "PLATFORM_SUPER_ADMIN",
            "BRAND_ADMIN",
            "OPERATIONS_MANAGER"
    );

    private final RestClient identityClient;
    private final RestClient notificationClient;
    private final String internalServiceKey;

    public MaintenanceNotificationClient(
            @Value("${integration.identity.base-url:http://localhost:8081}") String identityBaseUrl,
            @Value("${integration.notification.base-url:http://localhost:8087}") String notificationBaseUrl,
            @Value("${security.internal.service-key:}") String internalServiceKey
    ) {
        this.identityClient = RestClient.builder().baseUrl(identityBaseUrl).build();
        this.notificationClient = RestClient.builder().baseUrl(notificationBaseUrl).build();
        this.internalServiceKey = internalServiceKey == null ? "" : internalServiceKey;
    }

    public void notifyMaintenanceCompleted(MaintenanceTicket ticket, String summaryNote) {
        if (internalServiceKey.isBlank() || ticket == null || ticket.getTenantId() == null) {
            return;
        }
        try {
            RoleRecipientsResponse resolved = identityClient.post()
                    .uri("/internal/notifications/resolve-role-recipients")
                    .header("X-Internal-Service-Key", internalServiceKey)
                    .header("X-Service-Principal-Id", SERVICE_PRINCIPAL_ID)
                    .header("X-Service-Principal-Credential", internalServiceKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "tenantId", String.valueOf(ticket.getTenantId()),
                            "permission", "NOTIFICATION_READ",
                            "roles", ADMIN_AND_OPS_ROLES
                    ))
                    .retrieve()
                    .body(RoleRecipientsResponse.class);

            if (resolved == null || resolved.validatedRecipientIds() == null || resolved.validatedRecipientIds().isEmpty()) {
                return;
            }

            String title = "Kỹ thuật viên đã hoàn thành bảo trì phiếu #" + ticket.getId();
            String content = "Phiếu bảo trì #" + ticket.getId()
                    + " (" + ticket.getTitle() + ") tại máy #" + ticket.getMachineId()
                    + " đã được kỹ thuật viên hoàn thành. Ghi chú: " + summaryNote
                    + ". Vui lòng kiểm tra và đóng phiếu.";

            notificationClient.post()
                    .uri("/api/notifications")
                    .header("X-Service-Principal-Id", SERVICE_PRINCIPAL_ID)
                    .header("X-Service-Principal-Credential", internalServiceKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "tenantId", String.valueOf(ticket.getTenantId()),
                            "title", title,
                            "content", content,
                            "notificationType", "SYSTEM",
                            "priority", "HIGH",
                            "source", "MAINTENANCE",
                            "sourceEventId", "maintenance-complete-" + ticket.getId() + "-" + System.currentTimeMillis(),
                            "recipientIds", resolved.validatedRecipientIds()
                    ))
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception exception) {
            log.warn("Could not send maintenance completion notification for ticket {}: {}", ticket.getId(), exception.getMessage());
        }
    }

    private record RoleRecipientsResponse(
            String callerType,
            Long userId,
            String tenantId,
            List<String> validatedRecipientIds
    ) {
    }
}
