package com.scentstation.service;

import com.scentstation.entity.DeviceRegistrationStatus;
import com.scentstation.entity.MachineAlertSeverity;
import com.scentstation.entity.MachineAlertSource;
import com.scentstation.entity.MachineAlertType;
import com.scentstation.entity.MachineOperationalStatus;
import com.scentstation.repository.MachineRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnProperty(prefix = "machine.mqtt", name = "enabled", havingValue = "true")
public class MachineConnectivityMonitor {
    private final MachineRepository machines;
    private final MachineAlertService alerts;
    private final Duration unstableTimeout;
    private final Duration heartbeatTimeout;
    private final Clock clock;

    @Autowired
    public MachineConnectivityMonitor(MachineRepository machines, MachineAlertService alerts,
            @Value("${machine.mqtt.unstable-timeout-ms:20000}") long unstableTimeoutMs,
            @Value("${machine.mqtt.heartbeat-timeout-ms:40000}") long heartbeatTimeoutMs) {
        this(machines, alerts, unstableTimeoutMs, heartbeatTimeoutMs, Clock.systemUTC());
    }

    MachineConnectivityMonitor(MachineRepository machines, MachineAlertService alerts,
                               long heartbeatTimeoutMs, Clock clock) {
        this(machines, alerts, Math.max(1L, heartbeatTimeoutMs / 2L), heartbeatTimeoutMs, clock);
    }

    MachineConnectivityMonitor(MachineRepository machines, MachineAlertService alerts,
                               long unstableTimeoutMs, long heartbeatTimeoutMs, Clock clock) {
        if (heartbeatTimeoutMs <= 0) {
            throw new IllegalArgumentException("heartbeat timeout must be positive");
        }
        this.machines = machines;
        this.alerts = alerts;
        long effectiveUnstable = unstableTimeoutMs > 0 && unstableTimeoutMs < heartbeatTimeoutMs
            ? unstableTimeoutMs
            : Math.max(1L, heartbeatTimeoutMs / 2L);
        this.unstableTimeout = Duration.ofMillis(effectiveUnstable);
        this.heartbeatTimeout = Duration.ofMillis(heartbeatTimeoutMs);
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${machine.mqtt.connectivity-check-interval-ms:5000}")
    @Transactional
    public void markTimedOutMachinesOffline() {
        Instant now = clock.instant();
        Instant unstableCutoff = now.minus(unstableTimeout);
        Instant offlineCutoff = now.minus(heartbeatTimeout);

        var unstableCandidates = machines.findMachinesToMarkUnstable(
            DeviceRegistrationStatus.ACTIVE,
            MachineOperationalStatus.ONLINE,
            unstableCutoff,
            offlineCutoff);
        for (var machine : unstableCandidates) {
            machine.setOperationalStatus(MachineOperationalStatus.UNSTABLE);
            machines.save(machine);
        }

        var stale = machines.findMachinesToMarkOffline(
            DeviceRegistrationStatus.ACTIVE,
            List.of(MachineOperationalStatus.ONLINE, MachineOperationalStatus.UNSTABLE),
            offlineCutoff);
        for (var machine : stale) {
            machine.setOperationalStatus(MachineOperationalStatus.OFFLINE);
            machines.save(machine);
            alerts.record(machine, MachineAlertType.MACHINE_OFFLINE, MachineAlertSeverity.HIGH,
                MachineAlertSource.MONITOR, null, "Machine heartbeat timed out", now);
        }
    }
}
