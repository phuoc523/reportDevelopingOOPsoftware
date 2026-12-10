package com.scentstation.order.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinColumns;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(
        name = "dispensing_commands",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_dispensing_commands_order_id",
                        columnNames = "order_id"
                ),
                @UniqueConstraint(
                        name = "uk_dispensing_commands_payment_reference",
                        columnNames = "payment_reference"
                )
        }
)
public class DispensingCommand {

    @Id
    @Column(name = "command_id", length = 36)
    private String commandId;
    @Column(name = "order_id", nullable = false)
    private Long orderId;
    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(
            name = "order_id",
            insertable = false,
            updatable = false,
            nullable = false,
            foreignKey = @ForeignKey(name = "fk_dispensing_order")
    )
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Order order;
    @Column(name = "payment_reference", nullable = false, length = 64)
    private String paymentReference;
    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumns(
            value = {
                    @JoinColumn(
                            name = "payment_reference",
                            referencedColumnName = "reference",
                            insertable = false,
                            updatable = false,
                            nullable = false
                    ),
                    @JoinColumn(
                            name = "order_id",
                            referencedColumnName = "order_id",
                            insertable = false,
                            updatable = false,
                            nullable = false
                    )
            },
            foreignKey = @ForeignKey(name = "fk_dispensing_payment_order")
    )
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Payment payment;
    @Column(name = "machine_id", nullable = false, length = 100)
    private String machineId;
    @Column(name = "slot_id", nullable = false, length = 100)
    private String slotId;
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private DispensingStatus status;
    @Column(name = "result_received_at")
    private LocalDateTime resultReceivedAt;
    @Column(name = "manual_review_required", nullable = false)
    private boolean manualReviewRequired;
    @Column(name = "manual_review_reason", length = 1000)
    private String manualReviewReason;
    @OneToMany(mappedBy = "command", fetch = FetchType.LAZY)
    private List<DispenseEventOutbox> outboxEvents = new ArrayList<>();

    protected DispensingCommand() {
    }

    public DispensingCommand(
            String commandId,
            Long orderId,
            String paymentReference,
            String machineId,
            String slotId
    ) {
        this(commandId, orderId, paymentReference, machineId, slotId, LocalDateTime.now(),
                DispensingStatus.REQUESTED, null, false, null);
    }

    public DispensingCommand(
            String commandId,
            Long orderId,
            String paymentReference,
            String machineId,
            String slotId,
            LocalDateTime createdAt,
            DispensingStatus status,
            LocalDateTime resultReceivedAt,
            boolean manualReviewRequired,
            String manualReviewReason
    ) {
        this.commandId = commandId;
        this.orderId = orderId;
        this.paymentReference = paymentReference;
        this.machineId = machineId;
        this.slotId = slotId;
        this.createdAt = createdAt;
        this.status = status;
        this.resultReceivedAt = resultReceivedAt;
        this.manualReviewRequired = manualReviewRequired;
        this.manualReviewReason = manualReviewReason;
    }

    public String getCommandId() {
        return commandId;
    }

    public Long getOrderId() {
        return orderId;
    }

    public String getPaymentReference() {
        return paymentReference;
    }

    public String getMachineId() {
        return machineId;
    }

    public String getSlotId() {
        return slotId;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public synchronized DispensingStatus getStatus() {
        return status;
    }

    public synchronized LocalDateTime getResultReceivedAt() {
        return resultReceivedAt;
    }

    public synchronized boolean isManualReviewRequired() {
        return manualReviewRequired;
    }

    public synchronized String getManualReviewReason() {
        return manualReviewReason;
    }

    public synchronized void recordResult(DispensingStatus result, String reason) {
        if (status == DispensingStatus.DISPENSED || status == DispensingStatus.FAILED) {
            return;
        }
        if (status == DispensingStatus.PROCESSING && result == DispensingStatus.ACCEPTED) {
            return;
        }
        status = result;
        resultReceivedAt = LocalDateTime.now();
        manualReviewRequired = result == DispensingStatus.UNKNOWN || result == DispensingStatus.FAILED;
        manualReviewReason = manualReviewRequired ? reason : null;
    }
}
