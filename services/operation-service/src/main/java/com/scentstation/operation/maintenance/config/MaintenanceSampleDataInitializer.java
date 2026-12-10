package com.scentstation.operation.maintenance.config;

import com.scentstation.operation.maintenance.entity.MaintenanceChecklistItem;
import com.scentstation.operation.maintenance.entity.MaintenanceRepairLog;
import com.scentstation.operation.maintenance.entity.MaintenanceTicket;
import com.scentstation.operation.maintenance.entity.PostMaintenanceTest;
import com.scentstation.operation.maintenance.enums.MaintenancePriority;
import com.scentstation.operation.maintenance.enums.MaintenanceRepairResult;
import com.scentstation.operation.maintenance.enums.MaintenanceStatus;
import com.scentstation.operation.maintenance.enums.PostMaintenanceTestStatus;
import com.scentstation.operation.maintenance.repository.MaintenanceChecklistRepository;
import com.scentstation.operation.maintenance.repository.MaintenanceRepairLogRepository;
import com.scentstation.operation.maintenance.repository.MaintenanceTicketRepository;
import com.scentstation.operation.maintenance.repository.PostMaintenanceTestRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Component
@Profile("local")
@RequiredArgsConstructor
public class MaintenanceSampleDataInitializer implements ApplicationRunner {

    public static final Long TENANT_A = 1001L;
    public static final String TENANT_A_MARKER = "Demo - Máy rò nước";

    private static final Long MANAGER_ID = 5001L;
    private static final Long TECHNICIAN_A_ID = 5101L;

    private final MaintenanceTicketRepository ticketRepository;
    private final MaintenanceChecklistRepository checklistRepository;
    private final MaintenanceRepairLogRepository repairRepository;
    private final PostMaintenanceTestRepository postTestRepository;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (ticketRepository.existsByTenantIdAndTitle(TENANT_A, TENANT_A_MARKER)) {
            return;
        }
        MaintenanceTicket open = ticketRepository.save(MaintenanceTicket.builder()
                .tenantId(TENANT_A)
                .machineId(101L)
                .title(TENANT_A_MARKER)
                .description("Phiếu mẫu kiểm tra bảo trì")
                .category("HARDWARE")
                .priority(MaintenancePriority.HIGH)
                .status(MaintenanceStatus.OPEN)
                .reportedByActorId(MANAGER_ID)
                .build());

        checklistRepository.save(MaintenanceChecklistItem.builder()
                .tenantId(TENANT_A)
                .ticketId(open.getId())
                .itemName("Kiểm tra phần cứng & nguồn")
                .description("Kiểm tra nguồn điện và đường dẫn")
                .required(true)
                .completed(false)
                .build());

        MaintenanceTicket completed = ticketRepository.save(MaintenanceTicket.builder()
                .tenantId(TENANT_A)
                .machineId(101L)
                .title("Demo - Bảo trì hoàn tất")
                .description("Đã vệ sinh đầu phun và kiểm thử đạt")
                .category("HARDWARE")
                .priority(MaintenancePriority.MEDIUM)
                .status(MaintenanceStatus.COMPLETED)
                .reportedByActorId(MANAGER_ID)
                .assignedToActorId(TECHNICIAN_A_ID)
                .acknowledgedAt(LocalDateTime.now().minusDays(2))
                .approved(true)
                .approvedByActorId(MANAGER_ID)
                .approvedAt(LocalDateTime.now().minusDays(2))
                .closedAt(LocalDateTime.now().minusDays(1))
                .build());

        repairRepository.save(MaintenanceRepairLog.builder()
                .tenantId(TENANT_A)
                .ticketId(completed.getId())
                .diagnosedByActorId(TECHNICIAN_A_ID)
                .diagnosticResult("Đầu phun bị cặn nhẹ")
                .correctiveAction("Vệ sinh và hiệu chuẩn lại 1500ms")
                .replacedPart("Gioăng cao su")
                .repairResult(MaintenanceRepairResult.SUCCESS)
                .build());

        postTestRepository.save(PostMaintenanceTest.builder()
                .tenantId(TENANT_A)
                .ticketId(completed.getId())
                .machineId(101L)
                .requestedByActorId(TECHNICIAN_A_ID)
                .status(PostMaintenanceTestStatus.PASSED)
                .externalTestId("DEMO-TEST-1001-001")
                .resultMessage("Phun thử đạt chuẩn")
                .completedAt(LocalDateTime.now().minusDays(1))
                .build());
    }
}
