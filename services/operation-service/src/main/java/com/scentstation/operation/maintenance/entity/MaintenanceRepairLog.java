package com.scentstation.operation.maintenance.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.scentstation.operation.maintenance.enums.MaintenanceRepairResult;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@Entity
@Table(
        name = "maintenance_repair_logs",
        indexes = {
                @Index(
                        name = "idx_repair_log_ticket",
                        columnList = "tenant_id,ticket_id"
                )
        }
)
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MaintenanceRepairLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    @Column(name = "ticket_id", nullable = false)
    private Long ticketId;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(
            name = "ticket_id",
            insertable = false,
            updatable = false,
            foreignKey = @ForeignKey(name = "fk_maintenance_repair_logs_ticket")
    )
    private MaintenanceTicket ticket;

    @Column(name = "diagnosed_by_actor_id", nullable = false)
    private Long diagnosedByActorId;

    @Column(name = "diagnostic_result", nullable = false, length = 2000)
    private String diagnosticResult;

    @Column(name = "corrective_action", nullable = false, length = 2000)
    private String correctiveAction;

    @Column(name = "replaced_part", length = 500)
    private String replacedPart;

    @Enumerated(EnumType.STRING)
    @Column(name = "repair_result", nullable = false, length = 20)
    private MaintenanceRepairResult repairResult;

    @Column(name = "created_at", nullable = false, updatable = false)
    @Setter(AccessLevel.NONE)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }
}
