package com.scentstation.operation.maintenance.service;

import com.scentstation.operation.maintenance.dto.request.CompleteChecklistItemRequest;
import com.scentstation.operation.maintenance.dto.request.CreateChecklistItemRequest;
import com.scentstation.operation.maintenance.dto.response.MaintenanceChecklistItemResponse;
import com.scentstation.operation.maintenance.entity.MaintenanceChecklistItem;
import com.scentstation.operation.maintenance.entity.MaintenanceTicket;
import com.scentstation.operation.maintenance.enums.MaintenanceStatus;
import com.scentstation.operation.maintenance.exception.InvalidMaintenanceTicketException;
import com.scentstation.operation.maintenance.exception.MaintenanceChecklistNotFoundException;
import com.scentstation.operation.maintenance.exception.MaintenanceNotFoundException;
import com.scentstation.operation.maintenance.mapper.MaintenanceChecklistMapper;
import com.scentstation.operation.maintenance.repository.MaintenanceChecklistRepository;
import com.scentstation.operation.maintenance.repository.MaintenanceTicketRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class MaintenanceChecklistService {

    private final MaintenanceChecklistRepository maintenanceChecklistRepository;
    private final MaintenanceTicketRepository maintenanceTicketRepository;
    private final MaintenanceChecklistMapper maintenanceChecklistMapper;
    private MaintenanceChecklistCache checklistCache;

    @Autowired(required = false)
    public void setChecklistCache(MaintenanceChecklistCache checklistCache) {
        this.checklistCache = checklistCache;
    }

    @Transactional
    public MaintenanceChecklistItemResponse createChecklistItem(
            Long ticketId,
            CreateChecklistItemRequest request
    ) {
        MaintenanceTicket ticket = findTicketForTenant(request.getTenantId(), ticketId);
        validateTicketAllowsChecklistChanges(ticket);

        MaintenanceChecklistItem item = maintenanceChecklistMapper.toEntity(ticketId, request);
        MaintenanceChecklistItem saved = maintenanceChecklistRepository.save(item);
        evictAfterCommit(request.getTenantId(), ticketId);

        return maintenanceChecklistMapper.toResponse(saved);
    }

    @Transactional
    public MaintenanceChecklistItemResponse updateChecklistItem(
            Long ticketId,
            Long checklistItemId,
            CreateChecklistItemRequest request
    ) {
        MaintenanceChecklistItem item = maintenanceChecklistRepository
                .findByIdAndTenantId(checklistItemId, request.getTenantId())
                .orElseThrow(() -> new MaintenanceChecklistNotFoundException(checklistItemId));

        if (!item.getTicketId().equals(ticketId)) {
            throw new MaintenanceChecklistNotFoundException(checklistItemId);
        }

        MaintenanceTicket ticket = findTicketForTenant(request.getTenantId(), ticketId);
        validateTicketAllowsChecklistChanges(ticket);

        if (item.isCompleted()) {
            throw new InvalidMaintenanceTicketException("Completed checklist item cannot be edited");
        }

        item.setItemName(request.getItemName().trim());
        item.setDescription(request.getDescription());
        item.setRequired(request.isRequired());

        MaintenanceChecklistItem saved = maintenanceChecklistRepository.save(item);
        evictAfterCommit(request.getTenantId(), ticketId);

        return maintenanceChecklistMapper.toResponse(saved);
    }

    @Transactional
    public void deleteChecklistItem(Long ticketId, Long checklistItemId, Long tenantId) {
        MaintenanceChecklistItem item = maintenanceChecklistRepository
                .findByIdAndTenantId(checklistItemId, tenantId)
                .orElseThrow(() -> new MaintenanceChecklistNotFoundException(checklistItemId));

        if (!item.getTicketId().equals(ticketId)) {
            throw new MaintenanceChecklistNotFoundException(checklistItemId);
        }

        MaintenanceTicket ticket = findTicketForTenant(tenantId, ticketId);
        validateTicketAllowsChecklistChanges(ticket);

        if (item.isCompleted()) {
            throw new InvalidMaintenanceTicketException("Completed checklist item cannot be deleted");
        }

        maintenanceChecklistRepository.delete(item);
        evictAfterCommit(tenantId, ticketId);
    }

    @Transactional
    public MaintenanceChecklistItemResponse completeChecklistItem(
            Long ticketId,
            Long checklistItemId,
            CompleteChecklistItemRequest request
    ) {
        MaintenanceChecklistItem item = maintenanceChecklistRepository
                .findByIdAndTenantId(checklistItemId, request.getTenantId())
                .orElseThrow(() -> new MaintenanceChecklistNotFoundException(checklistItemId));

        if (!item.getTicketId().equals(ticketId)) {
            throw new MaintenanceChecklistNotFoundException(checklistItemId);
        }

        MaintenanceTicket ticket = findTicketForTenant(request.getTenantId(), ticketId);
        validateTicketAllowsChecklistChanges(ticket);

        if (item.isCompleted()) {
            throw new InvalidMaintenanceTicketException("Checklist item is already completed");
        }

        item.setCompleted(true);
        item.setResultNote(request.getResultNote());
        item.setCompletedByActorId(request.getCompletedByActorId());
        item.setCompletedAt(LocalDateTime.now());

        MaintenanceChecklistItem saved = maintenanceChecklistRepository.save(item);
        evictAfterCommit(request.getTenantId(), ticketId);

        return maintenanceChecklistMapper.toResponse(saved);
    }

    @Transactional(readOnly = true)
    public List<MaintenanceChecklistItemResponse> getChecklist(Long tenantId, Long ticketId) {
        findTicketForTenant(tenantId, ticketId);

        List<MaintenanceChecklistItemResponse> cached =
                checklistCache == null ? null : checklistCache.get(tenantId, ticketId);
        if (cached != null) {
            return cached;
        }

        List<MaintenanceChecklistItemResponse> result = maintenanceChecklistRepository
                .findAllByTenantIdAndTicketIdOrderByIdAsc(tenantId, ticketId)
                .stream()
                .map(maintenanceChecklistMapper::toResponse)
                .toList();
        if (checklistCache != null) {
            checklistCache.put(tenantId, ticketId, result);
        }
        return result;
    }

    @Transactional(readOnly = true)
    public boolean hasIncompleteRequiredChecklist(Long tenantId, Long ticketId) {
        findTicketForTenant(tenantId, ticketId);
        return maintenanceChecklistRepository
                .existsByTenantIdAndTicketIdAndRequiredTrueAndCompletedFalse(tenantId, ticketId);
    }

    private MaintenanceTicket findTicketForTenant(Long tenantId, Long ticketId) {
        return maintenanceTicketRepository
                .findByIdAndTenantId(ticketId, tenantId)
                .orElseThrow(() -> new MaintenanceNotFoundException(ticketId));
    }

    private void validateTicketAllowsChecklistChanges(MaintenanceTicket ticket) {
        if (ticket.getStatus() == MaintenanceStatus.COMPLETED
                || ticket.getStatus() == MaintenanceStatus.CANCELLED) {
            throw new InvalidMaintenanceTicketException(
                    "Checklist cannot be changed for completed or cancelled ticket"
            );
        }
    }

    private void evictAfterCommit(Long tenantId, Long ticketId) {
        if (checklistCache == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    checklistCache.evict(tenantId, ticketId);
                }
            });
        } else {
            checklistCache.evict(tenantId, ticketId);
        }
    }
}
