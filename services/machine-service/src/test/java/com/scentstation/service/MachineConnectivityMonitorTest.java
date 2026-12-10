package com.scentstation.service;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scentstation.entity.DeviceRegistrationStatus;
import com.scentstation.entity.Machine;
import com.scentstation.entity.MachineAlertSeverity;
import com.scentstation.entity.MachineAlertSource;
import com.scentstation.entity.MachineAlertType;
import com.scentstation.entity.MachineOperationalStatus;
import com.scentstation.repository.MachineRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

class MachineConnectivityMonitorTest {
    @Test
    void marksStaleOnlineMachineOfflineAndRaisesAlert() {
        Instant now = Instant.parse("2026-11-24T08:00:00Z");
        MachineRepository machines = mock(MachineRepository.class);
        MachineAlertService alerts = mock(MachineAlertService.class);
        Machine unstableMachine = mock(Machine.class);
        Machine offlineMachine = mock(Machine.class);
        when(machines.findMachinesToMarkUnstable(
                DeviceRegistrationStatus.ACTIVE,
                MachineOperationalStatus.ONLINE,
                now.minusSeconds(20),
                now.minusSeconds(40))).thenReturn(List.of(unstableMachine));
        when(machines.findMachinesToMarkOffline(
                DeviceRegistrationStatus.ACTIVE,
                List.of(MachineOperationalStatus.ONLINE, MachineOperationalStatus.UNSTABLE),
                now.minusSeconds(40))).thenReturn(List.of(offlineMachine));

        new MachineConnectivityMonitor(machines, alerts, 20_000, 40_000,
            Clock.fixed(now, ZoneOffset.UTC)).markTimedOutMachinesOffline();

        verify(unstableMachine).setOperationalStatus(MachineOperationalStatus.UNSTABLE);
        verify(machines).save(unstableMachine);
        verify(offlineMachine).setOperationalStatus(MachineOperationalStatus.OFFLINE);
        verify(machines).save(offlineMachine);
        verify(alerts).record(offlineMachine, MachineAlertType.MACHINE_OFFLINE, MachineAlertSeverity.HIGH,
            MachineAlertSource.MONITOR, null, "Machine heartbeat timed out", now);
    }
}
