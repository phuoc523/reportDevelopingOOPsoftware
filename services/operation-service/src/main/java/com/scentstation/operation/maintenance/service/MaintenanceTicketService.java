package com.scentstation.operation.maintenance.service;

import com.scentstation.operation.maintenance.client.MaintenanceNotificationClient;
import com.scentstation.operation.maintenance.dto.request.ApproveMaintenanceTicketRequest;
import com.scentstation.operation.maintenance.dto.request.CloseMaintenanceTicketRequest;
import com.scentstation.operation.maintenance.dto.request.CreateMaintenanceTicketRequest;
import com.scentstation.operation.maintenance.dto.request.ReopenMaintenanceTicketRequest;
import com.scentstation.operation.maintenance.dto.request.ReportMaintenanceCompleteRequest;
import com.scentstation.operation.maintenance.dto.request.UpdateMaintenanceTicketRequest;
import com.scentstation.operation.maintenance.dto.response.MaintenanceTicketResponse;
import com.scentstation.operation.maintenance.entity.MaintenanceAuditEvent;
import com.scentstation.operation.maintenance.entity.MaintenanceRepairLog;
import com.scentstation.operation.maintenance.entity.MaintenanceTicket;
import com.scentstation.operation.maintenance.enums.MaintenanceAuditAction;
import com.scentstation.operation.maintenance.enums.MaintenanceRepairResult;
import com.scentstation.operation.maintenance.enums.MaintenanceStatus;
import com.scentstation.operation.maintenance.enums.PostMaintenanceTestStatus;
import com.scentstation.operation.maintenance.exception.InvalidMaintenanceTicketException;
import com.scentstation.operation.maintenance.exception.MaintenanceNotFoundException;
import com.scentstation.operation.maintenance.mapper.MaintenanceTicketMapper;
import com.scentstation.operation.maintenance.repository.MaintenanceChecklistRepository;
import com.scentstation.operation.maintenance.repository.MaintenanceRepairLogRepository;
import com.scentstation.operation.maintenance.repository.MaintenanceTicketRepository;
import com.scentstation.operation.maintenance.repository.PostMaintenanceTestRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class MaintenanceTicketService {

    private final MaintenanceTicketRepository maintenanceTicketRepository;
    private final MaintenanceChecklistRepository maintenanceChecklistRepository;
    private final MaintenanceRepairLogRepository maintenanceRepairLogRepository;
    private final PostMaintenanceTestRepository postMaintenanceTestRepository;
    private final MaintenanceTicketMapper maintenanceTicketMapper;
    private final MaintenanceAuditService maintenanceAuditService;

    @Autowired(required = false)
    private MaintenanceNotificationClient maintenanceNotificationClient;

    // Tạo maintenance ticket mới với trạng thái OPEN mặc định.
    @Transactional
    public MaintenanceTicketResponse createTicket(
            CreateMaintenanceTicketRequest request
    ) {
        return createTicket(request, null, null);
    }

    // Tạo maintenance ticket mới; nếu autoAssignActorId != null (Kỹ thuật viên tự tạo), tự gán người đó xử lý luôn (IN_PROGRESS).
    @Transactional
    public MaintenanceTicketResponse createTicket(
            CreateMaintenanceTicketRequest request,
            Long autoAssignActorId
    ) {
        return createTicket(request, autoAssignActorId, null);
    }

    // Tạo maintenance ticket mới; nếu autoApproveActorId != null (Ops/Admin tạo), phiếu được chấp nhận sẵn.
    @Transactional
    public MaintenanceTicketResponse createTicket(
            CreateMaintenanceTicketRequest request,
            Long autoAssignActorId,
            Long autoApproveActorId
    ) {
        MaintenanceTicket ticket =
                maintenanceTicketMapper.toEntity(request);

        if (autoAssignActorId != null) {
            ticket.setAssignedToActorId(autoAssignActorId);
            ticket.setStatus(MaintenanceStatus.IN_PROGRESS);
        }
        if (autoApproveActorId != null) {
            ticket.setApproved(true);
            ticket.setApprovedByActorId(autoApproveActorId);
            ticket.setApprovedAt(LocalDateTime.now());
        }

        MaintenanceTicket saved =
                maintenanceTicketRepository.save(ticket);

        recordTicketAudit(
                saved,
                MaintenanceAuditAction.TICKET_CREATED,
                saved.getReportedByActorId(),
                null,
                "status=" + saved.getStatus()
                        + (autoAssignActorId != null ? ";assignedTo=" + autoAssignActorId : "")
                        + (autoApproveActorId != null ? ";approved=true" : "")
        );

        return maintenanceTicketMapper.toResponse(saved);
    }

    // Lấy maintenance ticket theo id trong đúng tenant.
    @Transactional(readOnly = true)
    public MaintenanceTicketResponse getTicketById(
            Long tenantId,
            Long ticketId
    ) {
        MaintenanceTicket ticket =
                findTicketForTenant(tenantId, ticketId);

        return maintenanceTicketMapper.toResponse(ticket);
    }

    // Lấy toàn bộ maintenance ticket của tenant.
    @Transactional(readOnly = true)
    public List<MaintenanceTicketResponse> getTickets(
            Long tenantId
    ) {
        return maintenanceTicketRepository
                .findAllByTenantId(tenantId)
                .stream()
                .map(maintenanceTicketMapper::toResponse)
                .toList();
    }

    // Lọc maintenance ticket của tenant theo trạng thái.
    @Transactional(readOnly = true)
    public List<MaintenanceTicketResponse> getTicketsByStatus(
            Long tenantId,
            MaintenanceStatus status
    ) {
        return maintenanceTicketRepository
                .findAllByTenantIdAndStatus(
                        tenantId,
                        status
                )
                .stream()
                .map(maintenanceTicketMapper::toResponse)
                .toList();
    }

    // Cập nhật thông tin mô tả của ticket nhưng chưa thay đổi workflow trạng thái.
    @Transactional
    public MaintenanceTicketResponse updateTicket(
            Long tenantId,
            Long ticketId,
            UpdateMaintenanceTicketRequest request
    ) {
        MaintenanceTicket ticket =
                findTicketForTenant(tenantId, ticketId);

        String beforeState = ticketMetadata(ticket);

        ticket.setTitle(request.getTitle());
        ticket.setDescription(request.getDescription());
        ticket.setCategory(request.getCategory());

        if (request.getSeverity() != null) {
            ticket.setSeverity(request.getSeverity());
        }

        if (request.getPriority() != null) {
            ticket.setPriority(request.getPriority());
        }

        ticket.setDueAt(request.getDueAt());

        MaintenanceTicket saved =
                maintenanceTicketRepository.save(ticket);

        recordTicketAudit(
                saved,
                MaintenanceAuditAction.TICKET_UPDATED,
                null,
                beforeState,
                ticketMetadata(saved)
        );

        return maintenanceTicketMapper.toResponse(saved);
    }

    // Chấp nhận / duyệt phiếu bảo trì để đưa vào triển khai.
    @Transactional
    public MaintenanceTicketResponse approveTicket(
            Long ticketId,
            ApproveMaintenanceTicketRequest request
    ) {
        MaintenanceTicket ticket = findTicketForTenant(request.getTenantId(), ticketId);
        if (ticket.getStatus() == MaintenanceStatus.COMPLETED || ticket.getStatus() == MaintenanceStatus.CANCELLED) {
            throw new InvalidMaintenanceTicketException("Cannot approve a completed or cancelled maintenance ticket");
        }
        if (ticket.isApproved()) {
            return maintenanceTicketMapper.toResponse(ticket);
        }
        ticket.setApproved(true);
        ticket.setApprovedByActorId(request.getApprovedByActorId());
        ticket.setApprovedAt(LocalDateTime.now());
        MaintenanceTicket saved = maintenanceTicketRepository.save(ticket);
        recordTicketAudit(
                saved,
                MaintenanceAuditAction.TICKET_APPROVED,
                request.getApprovedByActorId(),
                "approved=false",
                "approved=true" + (request.getNote() != null && !request.getNote().isBlank() ? ";note=" + request.getNote().trim() : "")
        );
        return maintenanceTicketMapper.toResponse(saved);
    }

    // Kỹ thuật viên báo cáo đã hoàn thành bảo trì để Ops và Admin kiểm tra rồi đóng phiếu.
    @Transactional
    public MaintenanceTicketResponse reportComplete(
            Long ticketId,
            ReportMaintenanceCompleteRequest request
    ) {
        MaintenanceTicket ticket = findTicketForTenant(
                request.getTenantId(),
                ticketId
        );
        validateQuickClose(ticket);

        MaintenanceStatus beforeStatus = ticket.getStatus();
        ticket.setStatus(MaintenanceStatus.READY_FOR_TEST);
        MaintenanceTicket saved = maintenanceTicketRepository.save(ticket);

        String summaryNote = (request.getNote() != null && !request.getNote().isBlank())
                ? request.getNote().trim()
                : "Kỹ thuật viên đã hoàn thành bảo trì";
        maintenanceRepairLogRepository.save(MaintenanceRepairLog.builder()
                .tenantId(ticket.getTenantId())
                .ticketId(ticket.getId())
                .diagnosedByActorId(request.getCompletedByActorId())
                .diagnosticResult(ticket.getTitle())
                .correctiveAction(summaryNote)
                .repairResult(MaintenanceRepairResult.SUCCESS)
                .note(summaryNote)
                .build());

        recordTicketAudit(
                saved,
                MaintenanceAuditAction.TICKET_UPDATED,
                request.getCompletedByActorId(),
                "status=" + beforeStatus,
                "status=" + saved.getStatus() + ";note=" + summaryNote
        );

        if (maintenanceNotificationClient != null) {
            maintenanceNotificationClient.notifyMaintenanceCompleted(saved, summaryNote);
        }

        return maintenanceTicketMapper.toResponse(saved);
    }

    // Đóng ticket khi checklist, repair result và bài test mới nhất đều hợp lệ.
    @Transactional
    public MaintenanceTicketResponse closeTicket(
            Long ticketId,
            CloseMaintenanceTicketRequest request
    ) {
        MaintenanceTicket ticket = findTicketForTenant(
                request.getTenantId(),
                ticketId
        );

        if (Boolean.TRUE.equals(request.getQuickComplete())) {
            validateQuickClose(ticket);
            if (!maintenanceRepairLogRepository.existsByTenantIdAndTicketId(ticket.getTenantId(), ticket.getId())) {
                String summaryNote = (request.getCloseNote() != null && !request.getCloseNote().isBlank())
                        ? request.getCloseNote().trim()
                        : "Hoàn thành bảo trì bởi kỹ thuật viên";
                maintenanceRepairLogRepository.save(MaintenanceRepairLog.builder()
                        .tenantId(ticket.getTenantId())
                        .ticketId(ticket.getId())
                        .diagnosedByActorId(request.getClosedByActorId())
                        .diagnosticResult(ticket.getTitle())
                        .correctiveAction(summaryNote)
                        .repairResult(MaintenanceRepairResult.SUCCESS)
                        .note(summaryNote)
                        .build());
            }
        } else {
            validateClose(ticket);
        }
        MaintenanceStatus beforeStatus = ticket.getStatus();
        ticket.setStatus(MaintenanceStatus.COMPLETED);
        ticket.setClosedAt(LocalDateTime.now());

        MaintenanceTicket saved = maintenanceTicketRepository.save(ticket);
        recordTicketAudit(
                saved,
                MaintenanceAuditAction.TICKET_CLOSED,
                request.getClosedByActorId(),
                "status=" + beforeStatus,
                "status=" + saved.getStatus()
        );

        return maintenanceTicketMapper.toResponse(saved);
    }

    // Mở lại ticket COMPLETED để tiếp tục xử lý mà không xóa dữ liệu cũ.
    @Transactional
    public MaintenanceTicketResponse reopenTicket(
            Long ticketId,
            ReopenMaintenanceTicketRequest request
    ) {
        MaintenanceTicket ticket = findTicketForTenant(
                request.getTenantId(),
                ticketId
        );

        if (ticket.getStatus() != MaintenanceStatus.COMPLETED) {
            throw new InvalidMaintenanceTicketException(
                    "Only completed maintenance ticket can be reopened"
            );
        }

        MaintenanceStatus beforeStatus = ticket.getStatus();
        ticket.setStatus(
                ticket.getAssignedToActorId() == null
                        ? MaintenanceStatus.OPEN
                        : MaintenanceStatus.IN_PROGRESS
        );
        ticket.setClosedAt(null);

        MaintenanceTicket saved = maintenanceTicketRepository.save(ticket);
        recordTicketAudit(
                saved,
                MaintenanceAuditAction.TICKET_REOPENED,
                request.getReopenedByActorId(),
                "status=" + beforeStatus,
                "status=" + saved.getStatus()
        );

        return maintenanceTicketMapper.toResponse(saved);
    }

    private void validateQuickClose(MaintenanceTicket ticket) {
        if (ticket.getStatus() == MaintenanceStatus.COMPLETED) {
            throw new InvalidMaintenanceTicketException(
                    "Maintenance ticket is already completed"
            );
        }
        if (ticket.getStatus() == MaintenanceStatus.CANCELLED) {
            throw new InvalidMaintenanceTicketException(
                    "Cancelled maintenance ticket cannot be closed"
            );
        }
    }

    // Kiểm tra toàn bộ điều kiện nghiệp vụ trước khi đóng ticket.
    private void validateClose(MaintenanceTicket ticket) {
        if (ticket.getStatus() == MaintenanceStatus.COMPLETED) {
            throw new InvalidMaintenanceTicketException(
                    "Maintenance ticket is already completed"
            );
        }

        if (ticket.getStatus() == MaintenanceStatus.CANCELLED) {
            throw new InvalidMaintenanceTicketException(
                    "Cancelled maintenance ticket cannot be closed"
            );
        }

        if (maintenanceChecklistRepository
                .existsByTenantIdAndTicketIdAndRequiredTrueAndCompletedFalse(
                        ticket.getTenantId(),
                        ticket.getId()
                )) {
            throw new InvalidMaintenanceTicketException(
                    "Required maintenance checklist is incomplete"
            );
        }

        if (!maintenanceRepairLogRepository.existsByTenantIdAndTicketId(
                ticket.getTenantId(),
                ticket.getId()
        )) {
            throw new InvalidMaintenanceTicketException(
                    "Maintenance ticket requires a repair result"
            );
        }

        boolean hasPassedTest = postMaintenanceTestRepository
                .existsByTenantIdAndTicketIdAndStatus(
                        ticket.getTenantId(),
                        ticket.getId(),
                        PostMaintenanceTestStatus.PASSED
                );

        if (!hasPassedTest || postMaintenanceTestRepository
                .findFirstByTenantIdAndTicketIdOrderByRequestedAtDescIdDesc(
                        ticket.getTenantId(),
                        ticket.getId()
                )
                .filter(test -> test.getStatus() == PostMaintenanceTestStatus.PASSED)
                .isEmpty()) {
            throw new InvalidMaintenanceTicketException(
                    "Latest post-maintenance test must be PASSED"
            );
        }
    }

    // Tìm ticket trong đúng tenant để ngăn truy cập chéo tenant.
    private MaintenanceTicket findTicketForTenant(
            Long tenantId,
            Long ticketId
    ) {
        return maintenanceTicketRepository
                .findByIdAndTenantId(
                        ticketId,
                        tenantId
                )
                .orElseThrow(() ->
                        new MaintenanceNotFoundException(ticketId)
                );
    }

    // Ghi audit ticket bằng dữ liệu scalar để không lưu object graph.
    private void recordTicketAudit(
            MaintenanceTicket ticket,
            MaintenanceAuditAction action,
            Long actorId,
            String beforeState,
            String afterState
    ) {
        maintenanceAuditService.record(
                MaintenanceAuditEvent.builder()
                        .tenantId(ticket.getTenantId())
                        .action(action)
                        .entityType("TICKET")
                        .entityId(ticket.getId())
                        .actorId(actorId)
                        .ticketId(ticket.getId())
                        .machineId(ticket.getMachineId())
                        .beforeState(beforeState)
                        .afterState(afterState)
                        .source("MAINTENANCE")
                        .build()
        );
    }

    // Tóm tắt metadata cần thiết cho audit update ticket.
    private String ticketMetadata(MaintenanceTicket ticket) {
        return "title=" + ticket.getTitle()
                + ",category=" + ticket.getCategory()
                + ",severity=" + ticket.getSeverity()
                + ",priority=" + ticket.getPriority()
                + ",dueAt=" + ticket.getDueAt();
    }
}
