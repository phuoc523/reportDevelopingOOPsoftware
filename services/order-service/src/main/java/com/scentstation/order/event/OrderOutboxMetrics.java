package com.scentstation.order.event;

import com.scentstation.order.repository.jpa.DispenseEventOutboxRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import org.springframework.stereotype.Component;

@Component
public class OrderOutboxMetrics {
    public OrderOutboxMetrics(
            MeterRegistry registry,
            DispenseEventOutboxRepository dispenseOutbox
    ) {
        registry.gauge("scentstation.order.outbox.pending", Tags.of("event", "dispense"),
            dispenseOutbox, repository -> repository.count());
    }
}
