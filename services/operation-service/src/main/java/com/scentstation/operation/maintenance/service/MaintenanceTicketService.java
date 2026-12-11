package com.scentstation.operation.maintenance.service;

import com.scentstation.operation.inventory.integration.MachineSlotClient;
import com.scentstation.operation.maintenance.client.MaintenanceNotificationClient;
import com.scentstation.operation.maintenance.dto.request.ApproveMaintenanceTicketRequest;
import com.scentstation.operation.maintenance.dto.request.CloseMaintenanceTicketRequest;
import com.scentstation.operation.maintenance.dto.request.CreateMaintenanceTicketRequest;
import com.scentstation.operation.maintenance.dto.request.ReopenMaintenanceTicketRequest;
import com.scentstation.operation.maintenance.dto.request.ReportMaintenanceCompleteRequest;
import com.scentstation.operation.maintenance.dto.request.UpdateMaintenanceTicketRequest;
import com.scentstation.operation.maintenance.dto.response.MaintenanceTicketResponse;
import com.scentstation.operation.maintenance.entity.MaintenanceRepairLog;
import com.scentstation.operation.maintenance.entity.MaintenanceTicket;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class MaintenanceTicketService {

    private static final Logger log = LoggerFactory.getLogger(MaintenanceTicketService.class);

    private final MaintenanceTicketRepository maintenanceTicketRepository;
    private MachineSlotClient machineSlotClient;

    @Autowired(required = false)
    public void setMachineSlotClient(MachineSlotClient machineSlotClient) {
        this.machineSlotClient = machineSlotClient;
    }

    private final MaintenanceChecklistRepository maintenanceChecklistRepository;
    private final MaintenanceRepairLogRepository maintenanceRepairLogRepository;
    private final PostMaintenanceTestRepository postMaintenanceTestRepository;
    private final MaintenanceTicketMapper maintenanceTicketMapper;

    @Autowired(required = false)
    private MaintenanceNotificationClient maintenanceNotificationClient;

    @Transactional
    public MaintenanceTicketResponse createTicket(CreateMaintenanceTicketRequest request) {
        return createTicket(request, null, null);
    }

    @Transactional
    public MaintenanceTicketResponse createTicket(
            CreateMaintenanceTicketRequest request,
            Long autoAssignActorId
    ) {
        return createTicket(request, autoAssignActorId, null);
    }

    @Transactional
    public MaintenanceTicketResponse createTicket(
            CreateMaintenanceTicketRequest request,
            Long autoAssignActorId,
            Long autoApproveActorId
    ) {
        MaintenanceTicket ticket = maintenanceTicketMapper.toEntity(request);
        if (autoAssignActorId != null) {
            ticket.setAssignedToActorId(autoAssignActorId);
            ticket.setStatus(MaintenanceStatus.IN_PROGRESS);
        }
        if (autoApproveActorId != null) {
            ticket.setApproved(true);
            ticket.setApprovedByActorId(autoApproveActorId);
            ticket.setApprovedAt(LocalDateTime.now());
        }
        MaintenanceTicket saved = maintenanceTicketRepository.save(ticket);
        return maintenanceTicketMapper.toResponse(saved);
    }

    @Transactional(readOnly = true)
    public MaintenanceTicketResponse getTicketById(Long tenantId, Long ticketId) {
        return maintenanceTicketMapper.toResponse(findTicketForTenant(tenantId, ticketId));
    }

    @Transactional(readOnly = true)
    public List<MaintenanceTicketResponse> getTickets(Long tenantId) {
        return maintenanceTicketRepository.findAllByTenantId(tenantId)
                .stream()
                .map(maintenanceTicketMapper::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<MaintenanceTicketResponse> getTicketsByStatus(Long tenantId, MaintenanceStatus status) {
        return maintenanceTicketRepository.findAllByTenantIdAndStatus(tenantId, status)
                .stream()
                .map(maintenanceTicketMapper::toResponse)
                .toList();
    }

    @Transactional
    public MaintenanceTicketResponse updateTicket(
            Long tenantId,
            Long ticketId,
            UpdateMaintenanceTicketRequest request
    ) {
        MaintenanceTicket ticket = findTicketForTenant(tenantId, ticketId);
        ticket.setTitle(request.getTitle());
        ticket.setDescription(request.getDescription());
        ticket.setCategory(request.getCategory());
        if (request.getPriority() != null) {
            ticket.setPriority(request.getPriority());
        }
        MaintenanceTicket saved = maintenanceTicketRepository.save(ticket);
        return maintenanceTicketMapper.toResponse(saved);
    }

    @Transactional
    public MaintenanceTicketResponse approveTicket(Long ticketId, ApproveMaintenanceTicketRequest request) {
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
        return maintenanceTicketMapper.toResponse(saved);
    }

    @Transactional
    public MaintenanceTicketResponse reportComplete(
            Long ticketId,
            ReportMaintenanceCompleteRequest request
    ) {
        MaintenanceTicket ticket = findTicketForTenant(request.getTenantId(), ticketId);
        validateQuickClose(ticket);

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
                .build());

        if (maintenanceNotificationClient != null) {
            maintenanceNotificationClient.notifyMaintenanceCompleted(saved, summaryNote);
        }

        return maintenanceTicketMapper.toResponse(saved);
    }

    @Transactional
    public MaintenanceTicketResponse closeTicket(Long ticketId, CloseMaintenanceTicketRequest request) {
        MaintenanceTicket ticket = findTicketForTenant(request.getTenantId(), ticketId);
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
                        .build());
            }
        } else {
            validateClose(ticket);
        }

        ticket.setStatus(MaintenanceStatus.COMPLETED);
        ticket.setClosedAt(LocalDateTime.now());
        MaintenanceTicket saved = maintenanceTicketRepository.save(ticket);

        if (machineSlotClient != null && saved.getMachineId() != null && saved.getSlotId() != null) {
            try {
                machineSlotClient.setSlotEnabled(saved.getMachineId(), saved.getSlotId(), true);
            } catch (RuntimeException ex) {
                log.warn("Unable to auto-enable slot {} on machine {} after closing ticket {}: {}",
                        saved.getSlotId(), saved.getMachineId(), saved.getId(), ex.getMessage());
            }
        }
        return maintenanceTicketMapper.toResponse(saved);
    }

    @Transactional
    public MaintenanceTicketResponse reopenTicket(Long ticketId, ReopenMaintenanceTicketRequest request) {
        MaintenanceTicket ticket = findTicketForTenant(request.getTenantId(), ticketId);
        if (ticket.getStatus() != MaintenanceStatus.COMPLETED) {
            throw new InvalidMaintenanceTicketException("Only completed maintenance ticket can be reopened");
        }
        ticket.setStatus(
                ticket.getAssignedToActorId() == null
                        ? MaintenanceStatus.OPEN
                        : MaintenanceStatus.IN_PROGRESS
        );
        ticket.setClosedAt(null);
        MaintenanceTicket saved = maintenanceTicketRepository.save(ticket);
        return maintenanceTicketMapper.toResponse(saved);
    }

    private void validateQuickClose(MaintenanceTicket ticket) {
        if (ticket.getStatus() == MaintenanceStatus.COMPLETED) {
            throw new InvalidMaintenanceTicketException("Maintenance ticket is already completed");
        }
        if (ticket.getStatus() == MaintenanceStatus.CANCELLED) {
            throw new InvalidMaintenanceTicketException("Cancelled maintenance ticket cannot be closed");
        }
    }

    private void validateClose(MaintenanceTicket ticket) {
        if (ticket.getStatus() == MaintenanceStatus.COMPLETED) {
            throw new InvalidMaintenanceTicketException("Maintenance ticket is already completed");
        }
        if (ticket.getStatus() == MaintenanceStatus.CANCELLED) {
            throw new InvalidMaintenanceTicketException("Cancelled maintenance ticket cannot be closed");
        }
        if (maintenanceChecklistRepository
                .existsByTenantIdAndTicketIdAndRequiredTrueAndCompletedFalse(ticket.getTenantId(), ticket.getId())) {
            throw new InvalidMaintenanceTicketException("Required maintenance checklist is incomplete");
        }
        if (!maintenanceRepairLogRepository.existsByTenantIdAndTicketId(ticket.getTenantId(), ticket.getId())) {
            throw new InvalidMaintenanceTicketException("Maintenance ticket requires a repair result");
        }
        boolean hasPassedTest = postMaintenanceTestRepository
                .existsByTenantIdAndTicketIdAndStatus(ticket.getTenantId(), ticket.getId(), PostMaintenanceTestStatus.PASSED);
        if (!hasPassedTest || postMaintenanceTestRepository
                .findFirstByTenantIdAndTicketIdOrderByRequestedAtDescIdDesc(ticket.getTenantId(), ticket.getId())
                .filter(test -> test.getStatus() == PostMaintenanceTestStatus.PASSED)
                .isEmpty()) {
            throw new InvalidMaintenanceTicketException("Latest post-maintenance test must be PASSED");
        }
    }

    private MaintenanceTicket findTicketForTenant(Long tenantId, Long ticketId) {
        return maintenanceTicketRepository
                .findByIdAndTenantId(ticketId, tenantId)
                .orElseThrow(() -> new MaintenanceNotFoundException(ticketId));
    }
}
