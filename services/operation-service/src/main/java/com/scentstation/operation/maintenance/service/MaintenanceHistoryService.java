package com.scentstation.operation.maintenance.service;

import com.scentstation.operation.maintenance.dto.response.MaintenanceHistoryResponse;
import com.scentstation.operation.maintenance.dto.response.MaintenanceMachineHistoryResponse;
import com.scentstation.operation.maintenance.entity.MaintenanceTicket;
import com.scentstation.operation.maintenance.exception.MaintenanceNotFoundException;
import com.scentstation.operation.maintenance.mapper.MaintenanceChecklistMapper;
import com.scentstation.operation.maintenance.mapper.MaintenanceRepairLogMapper;
import com.scentstation.operation.maintenance.mapper.MaintenanceTicketMapper;
import com.scentstation.operation.maintenance.mapper.PostMaintenanceTestMapper;
import com.scentstation.operation.maintenance.repository.MaintenanceChecklistRepository;
import com.scentstation.operation.maintenance.repository.MaintenanceRepairLogRepository;
import com.scentstation.operation.maintenance.repository.MaintenanceTicketRepository;
import com.scentstation.operation.maintenance.repository.PostMaintenanceTestRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class MaintenanceHistoryService {

    private final MaintenanceTicketRepository ticketRepository;
    private final MaintenanceChecklistRepository checklistRepository;
    private final MaintenanceRepairLogRepository repairLogRepository;
    private final PostMaintenanceTestRepository postTestRepository;
    private final MaintenanceTicketMapper ticketMapper;
    private final MaintenanceChecklistMapper checklistMapper;
    private final MaintenanceRepairLogMapper repairLogMapper;
    private final PostMaintenanceTestMapper postTestMapper;

    // Tổng hợp lịch sử xử lý của một ticket trong đúng tenant.
    @Transactional(readOnly = true)
    public MaintenanceHistoryResponse getTicketHistory(Long tenantId, Long ticketId) {
        MaintenanceTicket ticket = ticketRepository
                .findByIdAndTenantId(ticketId, tenantId)
                .orElseThrow(() -> new MaintenanceNotFoundException(ticketId));

        MaintenanceHistoryResponse.AlertLinkResponse alertLink = ticket.getSourceAlertId() == null
                ? null
                : MaintenanceHistoryResponse.AlertLinkResponse.builder()
                        .sourceAlertId(ticket.getSourceAlertId())
                        .alertType(ticket.getCategory())
                        .machineId(ticket.getMachineId())
                        .occurredAt(ticket.getCreatedAt())
                        .build();

        return MaintenanceHistoryResponse.builder()
                .ticket(ticketMapper.toResponse(ticket))
                .assignmentHistory(List.of())
                .checklist(checklistRepository
                        .findAllByTenantIdAndTicketIdOrderByIdAsc(tenantId, ticketId)
                        .stream()
                        .map(checklistMapper::toResponse)
                        .toList())
                .repairLogs(repairLogRepository
                        .findAllByTenantIdAndTicketIdOrderByCreatedAtAscIdAsc(tenantId, ticketId)
                        .stream()
                        .map(repairLogMapper::toResponse)
                        .toList())
                .postMaintenanceTests(postTestRepository
                        .findAllByTenantIdAndTicketIdOrderByRequestedAtAscIdAsc(tenantId, ticketId)
                        .stream()
                        .map(postTestMapper::toResponse)
                        .toList())
                .alertLink(alertLink)
                .build();
    }

    // Lấy danh sách ticket của machine theo thứ tự mới nhất.
    @Transactional(readOnly = true)
    public MaintenanceMachineHistoryResponse getMachineHistory(Long tenantId, Long machineId) {
        return MaintenanceMachineHistoryResponse.builder()
                .tenantId(tenantId)
                .machineId(machineId)
                .tickets(ticketRepository
                        .findAllByTenantIdAndMachineIdOrderByCreatedAtDescIdDesc(tenantId, machineId)
                        .stream()
                        .map(ticketMapper::toResponse)
                        .toList())
                .build();
    }
}
