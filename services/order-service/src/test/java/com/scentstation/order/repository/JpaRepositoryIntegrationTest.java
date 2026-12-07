package com.scentstation.order.repository;

import com.scentstation.order.entity.DispensingCommand;
import com.scentstation.order.entity.DispensingStatus;
import com.scentstation.order.entity.Order;
import com.scentstation.order.entity.OrderItem;
import com.scentstation.order.entity.OrderStatus;
import com.scentstation.order.entity.Payment;
import com.scentstation.order.entity.PaymentCallbackEvent;
import com.scentstation.order.entity.PaymentStatus;
import com.scentstation.order.entity.TransactionReview;
import com.scentstation.order.repository.jpa.DispenseEventOutboxRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Transactional
class JpaRepositoryIntegrationTest {

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private DispensingRepository dispensingRepository;

    @Autowired
    private TransactionReviewRepository transactionReviewRepository;

    @Autowired
    private DispenseEventOutboxRepository dispenseEventOutboxRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private javax.sql.DataSource dataSource;

    @Test
    void orderAndItemsPersistWithExpectedAuditFields() {
        Order order = new Order(
                "TENANT-001",
                7L,
                "MACHINE-001",
                "SLOT-01",
                List.of(new OrderItem(3L, "Scent Sample", new BigDecimal("25.50"), 2, new BigDecimal("51.00"))),
                new BigDecimal("51.00"),
                "VND",
                LocalDateTime.now().plusMinutes(30)
        );
        order.setStatus(OrderStatus.PENDING);

        Order saved = orderRepository.save(order);

        assertNotNull(saved.getId());
        assertEquals("TENANT-001", saved.getTenantId());
        assertEquals(1, saved.getItems().size());
        assertEquals(new BigDecimal("51.00"), saved.getTotalAmount());

        Order reloaded = orderRepository.findById(saved.getId()).orElseThrow();
        assertEquals(saved.getId(), reloaded.getId());
        assertEquals("SLOT-01", reloaded.getSlotId());
        assertEquals(OrderStatus.PENDING, reloaded.getStatus());
    }

    @Test
    void saveIfAbsentPreventsDuplicatePaymentAndDispensingRecord() {
        Order order = new Order(
                "TENANT-001",
                8L,
                "MACHINE-002",
                "SLOT-02",
                List.of(new OrderItem(10L, "Lotion", new BigDecimal("12.00"), 1, new BigDecimal("12.00"))),
                new BigDecimal("12.00"),
                "VND",
                LocalDateTime.now().plusMinutes(15)
        );
        order.setStatus(OrderStatus.CONFIRMED);
        Order savedOrder = orderRepository.save(order);

        Payment firstPayment = new Payment(
                "PAY-UNIQUE-1",
                savedOrder.getId(),
                new BigDecimal("12.00"),
                "VND",
                "http://localhost:3000/mock-payment/PAY-UNIQUE-1",
                LocalDateTime.now(),
                LocalDateTime.now().plusMinutes(15)
        );
        firstPayment.markPaid();
        paymentRepository.saveIfAbsent(firstPayment);

        Payment duplicatePayment = new Payment(
                "PAY-UNIQUE-2",
                savedOrder.getId(),
                new BigDecimal("12.00"),
                "VND",
                "http://localhost:3000/mock-payment/PAY-UNIQUE-2",
                LocalDateTime.now(),
                LocalDateTime.now().plusMinutes(15)
        );
        Payment storedPayment = paymentRepository.saveIfAbsent(duplicatePayment);

        assertEquals(firstPayment.getReference(), storedPayment.getReference());
        assertEquals(1, paymentRepository.findAll().stream()
                .filter(payment -> payment.getOrderId().equals(savedOrder.getId()))
                .count());

        DispensingCommand firstCommand = new DispensingCommand(
                "CMD-100",
                savedOrder.getId(),
                firstPayment.getReference(),
                "MACHINE-002",
                "SLOT-02"
        );
        dispensingRepository.saveIfAbsent(firstCommand);

        DispensingCommand duplicateCommand = new DispensingCommand(
                "CMD-101",
                savedOrder.getId(),
                firstPayment.getReference(),
                "MACHINE-002",
                "SLOT-02"
        );
        DispensingCommand storedCommand = dispensingRepository.saveIfAbsent(duplicateCommand);

        assertEquals(firstCommand.getCommandId(), storedCommand.getCommandId());
        assertEquals(1, dispensingRepository.findByOrderId(savedOrder.getId()).stream().count());
    }

    @Test
    void paymentStatusChangeReloadsUpdatedAtFromDatabase() {
        Order order = new Order(
                "1",
                11L,
                "101",
                "301",
                List.of(new OrderItem(13L, "Updated Payment", new BigDecimal("18.00"), 1, new BigDecimal("18.00"))),
                new BigDecimal("18.00"),
                "VND",
                LocalDateTime.now().plusMinutes(15)
        );
        order.setStatus(OrderStatus.PENDING);
        Order savedOrder = orderRepository.save(order);

        Payment payment = new Payment(
                "PAY-UPDATED-AT-1",
                savedOrder.getId(),
                new BigDecimal("18.00"),
                "VND",
                "qr-updated-at",
                LocalDateTime.now(),
                LocalDateTime.now().plusMinutes(15)
        );
        Payment saved = paymentRepository.saveIfAbsent(payment);
        assertNotNull(saved.getUpdatedAt());

        saved.markPaid();
        paymentRepository.save(saved);

        Payment reloaded = paymentRepository.findByReference(saved.getReference()).orElseThrow();
        assertEquals(PaymentStatus.PAID, reloaded.getStatus());
        assertNotNull(reloaded.getPaidAt());
        assertNotNull(reloaded.getUpdatedAt());
    }

    @Test
    void transactionReviewCanBeOpenedAndUpdatedWithoutDuplicateRecords() {
        String reference = "PAY-REVIEW-1";

        TransactionReview review = transactionReviewRepository.openOrUpdate(reference, 99L, "Mismatch detected");
        TransactionReview updated = transactionReviewRepository.openOrUpdate(reference, 99L, "Duplicate callback retry");

        assertEquals(reference, review.getReference());
        assertEquals(reference, updated.getReference());
        assertEquals("Mismatch detected; Duplicate callback retry", updated.getReason());
        assertEquals(1, transactionReviewRepository.findAll().stream()
                .filter(item -> item.getReference().equals(reference))
                .count());
    }

    @Test
    void dispensingResultCanBeRecordedAndMarkedForReview() {
        Order order = new Order(
                "TENANT-001",
                9L,
                "MACHINE-003",
                "SLOT-03",
                List.of(new OrderItem(11L, "Mist", new BigDecimal("9.00"), 1, new BigDecimal("9.00"))),
                new BigDecimal("9.00"),
                "VND",
                LocalDateTime.now().plusMinutes(15)
        );
        order.setStatus(OrderStatus.CONFIRMED);
        Order savedOrder = orderRepository.save(order);

        Payment payment = new Payment(
                "PAY-REVIEW-2",
                savedOrder.getId(),
                new BigDecimal("9.00"),
                "VND",
                "http://localhost:3000/mock-payment/PAY-REVIEW-2",
                LocalDateTime.now(),
                LocalDateTime.now().plusMinutes(15)
        );
        payment.markPaid();
        paymentRepository.save(payment);

        DispensingCommand command = new DispensingCommand(
                "CMD-200",
                savedOrder.getId(),
                payment.getReference(),
                "MACHINE-003",
                "SLOT-03"
        );
        command.recordResult(DispensingStatus.UNKNOWN, "Machine service timed out");
        dispensingRepository.save(command);

        assertEquals(DispensingStatus.UNKNOWN, command.getStatus());
        assertEquals("Machine service timed out", command.getManualReviewReason());
    }

    @Test
    void paymentAndSuccessfulDispenseRemainPersistedWithoutPaymentOutbox() {
        Order order = new Order(
                "1", 10L, "101", "201",
                List.of(new OrderItem(12L, "Sample", new BigDecimal("15.00"), 1, new BigDecimal("15.00"))),
                new BigDecimal("15.00"), "VND", LocalDateTime.now().plusMinutes(15));
        order.setStatus(OrderStatus.CONFIRMED);
        Order savedOrder = orderRepository.save(order);

        Payment payment = new Payment(
                "PAY-OUTBOX-1", savedOrder.getId(), new BigDecimal("15.00"), "VND",
                "qr", LocalDateTime.now(), LocalDateTime.now().plusMinutes(15));
        payment.markPaid();
        paymentRepository.save(payment);

        DispensingCommand command = new DispensingCommand(
                "00000000-0000-0000-0000-000000000001", savedOrder.getId(),
                payment.getReference(), "101", "201");
        dispensingRepository.saveIfAbsent(command);
        command.recordResult(DispensingStatus.DISPENSED, null);
        dispensingRepository.save(command);

        var event = dispenseEventOutboxRepository
                .findById("dispense:00000000-0000-0000-0000-000000000001").orElseThrow();
        assertEquals(1L, event.getTenantId());
        assertEquals(101L, event.getMachineId());
        assertEquals(201L, event.getSlotId());
    }

    @Test
    void paymentCanHaveMultipleReviewsAndCallbackEvents() {
        Order order = new Order(
                "TENANT-001", 12L, "MACHINE-004", "SLOT-04",
                List.of(new OrderItem(14L, "Sample", new BigDecimal("10.00"), 1, new BigDecimal("10.00"))),
                new BigDecimal("10.00"), "VND", LocalDateTime.now().plusMinutes(15));
        Order savedOrder = orderRepository.save(order);
        Payment payment = paymentRepository.save(new Payment(
                "PAY-MULTIPLE-1", savedOrder.getId(), new BigDecimal("10.00"), "VND",
                "qr", LocalDateTime.now(), LocalDateTime.now().plusMinutes(15)));

        TransactionReview firstReview = new TransactionReview("REVIEW-1", savedOrder.getId(), "First");
        firstReview.associateWithPayment(payment);
        TransactionReview secondReview = new TransactionReview("REVIEW-2", savedOrder.getId(), "Second");
        secondReview.associateWithPayment(payment);
        transactionReviewRepository.save(firstReview);
        transactionReviewRepository.save(secondReview);

        paymentRepository.saveCallbackEvent(new PaymentCallbackEvent(
                "EVENT-MULTIPLE-1", payment.getReference(), savedOrder.getId(), payment.getAmount(),
                payment.getCurrency(), "PAID", PaymentCallbackEvent.Outcome.ACCEPTED, 200,
                "First callback", LocalDateTime.now()));
        paymentRepository.saveCallbackEvent(new PaymentCallbackEvent(
                "EVENT-MULTIPLE-2", payment.getReference(), savedOrder.getId(), payment.getAmount(),
                payment.getCurrency(), "PAID", PaymentCallbackEvent.Outcome.ACCEPTED, 200,
                "Second callback", LocalDateTime.now()));
        entityManager.flush();

        assertEquals(2, transactionReviewRepository.findAll().size());
        assertNotNull(paymentRepository.findCallbackEvent("EVENT-MULTIPLE-1").orElseThrow());
        assertNotNull(paymentRepository.findCallbackEvent("EVENT-MULTIPLE-2").orElseThrow());
    }

    @Test
    void dispensingCommandCannotReferencePaymentFromAnotherOrder() {
        Order firstOrder = orderRepository.save(new Order(
                "TENANT-001", 13L, "MACHINE-005", "SLOT-05",
                List.of(new OrderItem(15L, "Sample", new BigDecimal("11.00"), 1, new BigDecimal("11.00"))),
                new BigDecimal("11.00"), "VND", LocalDateTime.now().plusMinutes(15)));
        Order secondOrder = orderRepository.save(new Order(
                "TENANT-001", 14L, "MACHINE-006", "SLOT-06",
                List.of(new OrderItem(16L, "Sample", new BigDecimal("12.00"), 1, new BigDecimal("12.00"))),
                new BigDecimal("12.00"), "VND", LocalDateTime.now().plusMinutes(15)));
        Payment secondOrderPayment = paymentRepository.save(new Payment(
                "PAY-CROSS-ORDER", secondOrder.getId(), new BigDecimal("12.00"), "VND",
                "qr", LocalDateTime.now(), LocalDateTime.now().plusMinutes(15)));

        dispensingRepository.save(new DispensingCommand(
                "CMD-CROSS-ORDER", firstOrder.getId(), secondOrderPayment.getReference(),
                "MACHINE-005", "SLOT-05"));

        assertThrows(PersistenceException.class, () -> entityManager.flush());
    }

    @Test
    void generatedSchemaContainsRelationshipForeignKeysAndCardinalityConstraints() throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            assertTrue(hasForeignKey(connection, "order_items", "fk_order_items_order"));
            assertTrue(hasForeignKey(connection, "payments", "fk_payments_order"));
            assertTrue(hasForeignKey(connection, "dispensing_commands", "fk_dispensing_order"));
            assertTrue(hasForeignKey(connection, "dispensing_commands", "fk_dispensing_payment_order"));
            assertTrue(hasForeignKey(connection, "transaction_reviews", "fk_transaction_reviews_payment"));
            assertTrue(hasForeignKey(connection, "payment_callback_events", "fk_callback_events_payment"));
            assertTrue(hasForeignKey(connection, "dispense_event_outbox", "fk_dispense_outbox_command"));

            assertTrue(hasUniqueIndex(connection, "payments", Set.of("order_id")));
            assertTrue(hasUniqueIndex(connection, "payments", Set.of("reference", "order_id")));
            assertTrue(hasUniqueIndex(connection, "dispensing_commands", Set.of("order_id")));
            assertTrue(hasUniqueIndex(connection, "dispensing_commands", Set.of("payment_reference")));

            assertFalse(hasUniqueIndex(connection, "order_items", Set.of("order_id")));
            assertFalse(hasUniqueIndex(connection, "transaction_reviews", Set.of("payment_reference")));
            assertFalse(hasUniqueIndex(connection, "payment_callback_events", Set.of("payment_reference")));
            assertFalse(hasUniqueIndex(connection, "dispense_event_outbox", Set.of("command_id")));
        }
    }

    private boolean hasForeignKey(Connection connection, String table, String expectedName) throws SQLException {
        try (ResultSet keys = connection.getMetaData().getImportedKeys(
                connection.getCatalog(), null, table)) {
            while (keys.next()) {
                if (expectedName.equalsIgnoreCase(keys.getString("FK_NAME"))) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean hasUniqueIndex(Connection connection, String table, Set<String> expectedColumns)
            throws SQLException {
        Map<String, Set<String>> columnsByIndex = new HashMap<>();
        try (ResultSet indexes = connection.getMetaData().getIndexInfo(
                connection.getCatalog(), null, table, true, false)) {
            while (indexes.next()) {
                String indexName = indexes.getString("INDEX_NAME");
                String columnName = indexes.getString("COLUMN_NAME");
                if (indexName != null && columnName != null) {
                    columnsByIndex.computeIfAbsent(indexName, ignored -> new HashSet<>())
                            .add(columnName.toLowerCase(java.util.Locale.ROOT));
                }
            }
        }
        return columnsByIndex.values().stream()
                .anyMatch(columns -> columns.equals(expectedColumns));
    }
}
