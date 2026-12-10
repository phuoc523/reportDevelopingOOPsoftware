package com.scentstation;

import com.scentstation.entity.Location;
import com.scentstation.entity.Machine;
import com.scentstation.entity.MachineSlot;
import com.scentstation.repository.LocationRepository;
import com.scentstation.repository.MachineSlotRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.LinkedHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MachineOperationsIntegrationTest extends MachineServiceIntegrationTestBase {
    @Autowired
    private EntityManager entityManager;

    @Autowired
    private LocationRepository locations;

    @Autowired
    private MachineSlotRepository slots;

    @Test
    @Transactional
    void machineEntityLoadsLocationAndChildAssociations() {
        String tenantId = uniqueId("tenant");
        Location location = locations.save(new Location(
            uniqueId("location"), tenantId, "Test location", "Test address"));

        Machine machine = new Machine();
        machine.setSerialNumber(uniqueId("serial"));
        machine.setDeviceIdentity(uniqueId("device"));
        machine.setTenantId(tenantId);
        machine.setLocationId(location.getLocationId());
        machine.setName("Test machine");
        machine = machineRepository.save(machine);

        MachineSlot slot = new MachineSlot();
        slot.setMachineId(machine.getId());
        slot.setSlotNumber(1);
        slot.setSlotCode(uniqueId("slot"));
        slots.save(slot);

        entityManager.flush();
        entityManager.clear();
        Machine loaded = machineRepository.findById(machine.getId()).orElseThrow();

        assertEquals(location.getLocationId(), loaded.getLocation().getLocationId());
        assertEquals(1, loaded.getSlots().size());
        assertEquals(loaded.getId(), loaded.getSlots().get(0).getMachine().getId());

        MachineSlot orphan = new MachineSlot();
        orphan.setMachineId(Long.MAX_VALUE);
        orphan.setSlotNumber(2);
        orphan.setSlotCode(uniqueId("orphan-slot"));
        assertThrows(DataIntegrityViolationException.class, () -> slots.saveAndFlush(orphan));
    }

    @Test
    void disabledMachineMustUseControlEndpointToReEnable() {
        Long machineId = createMachine("1");
        assertEquals(HttpStatus.OK, patchJson(
            "/api/machines/" + machineId + "/operational-status",
            Map.of("status", "DISABLED")
        ).getStatusCode());

        ResponseEntity<Map<String, Object>> bypass = patchJson(
            "/api/machines/" + machineId + "/operational-status",
            Map.of("status", "ONLINE")
        );
        assertEquals(HttpStatus.BAD_REQUEST, bypass.getStatusCode());

        ResponseEntity<Map<String, Object>> enabled = patchJson(
            "/api/machines/" + machineId + "/control",
            Map.of("action", "ENABLE")
        );
        assertEquals(HttpStatus.OK, enabled.getStatusCode());
        assertEquals("OFFLINE", requireBody(enabled).get("operationalStatus"));
    }

    @Test
    void maintenanceCannotBeCompletedWithoutChecklistAndPostTest() {
        Long machineId = createMachine("1");
        ResponseEntity<Map<String, Object>> maintenance = patchJson(
            "/api/machines/" + machineId + "/control",
            Map.of("action", "ENTER_MAINTENANCE")
        );
        assertEquals(HttpStatus.OK, maintenance.getStatusCode());

        ResponseEntity<Map<String, Object>> incomplete = postJson(
            "/api/machines/" + machineId + "/maintenance-completion",
            Map.of("checklistItems", java.util.List.of("HARDWARE_INSPECTION"),
                   "postMaintenanceTestPassed", false)
        );
        assertEquals(HttpStatus.BAD_REQUEST, incomplete.getStatusCode());

        ResponseEntity<Map<String, Object>> complete = postJson(
            "/api/machines/" + machineId + "/maintenance-completion",
            Map.of("checklistItems", java.util.List.of("HARDWARE_INSPECTION", "CLEANING", "CALIBRATION_CHECK"),
                   "postMaintenanceTestPassed", true)
        );
        assertEquals(HttpStatus.OK, complete.getStatusCode());

        ResponseEntity<Map<String, Object>> enabled = patchJson(
            "/api/machines/" + machineId + "/control",
            Map.of("action", "ENABLE")
        );
        assertEquals(HttpStatus.OK, enabled.getStatusCode());
        assertEquals("OFFLINE", requireBody(enabled).get("operationalStatus"));
        assertEquals(true, requireBody(enabled).get("maintenanceChecklistComplete"));
        assertEquals(true, requireBody(enabled).get("postMaintenanceTestPassed"));
    }

    @Test
    void operatingHoursCanBeClearedToAllowAllDayAvailability() {
        Long machineId = createMachine("1");
        ResponseEntity<Map<String, Object>> configured = putJson(
            "/api/machines/" + machineId + "/operating-hours",
            Map.of("startTime", "08:00:00", "endTime", "17:00:00")
        );
        assertEquals(HttpStatus.OK, configured.getStatusCode());

        Map<String, Object> clearRequest = new LinkedHashMap<>();
        clearRequest.put("startTime", null);
        clearRequest.put("endTime", null);
        ResponseEntity<Map<String, Object>> cleared = putJson(
            "/api/machines/" + machineId + "/operating-hours",
            clearRequest
        );

        assertEquals(HttpStatus.OK, cleared.getStatusCode());
        assertNull(requireBody(cleared).get("operatingHoursStart"));
        assertNull(requireBody(cleared).get("operatingHoursEnd"));
    }

}
