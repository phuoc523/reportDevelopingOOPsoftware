package com.scentstation.operation.inventory.controller;

import com.scentstation.operation.inventory.dto.request.RecordSensorReadingRequest;
import com.scentstation.operation.inventory.dto.response.SensorReconciliationResponse;
import com.scentstation.operation.inventory.service.SensorReconciliationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/inventory/reconciliations")
@RequiredArgsConstructor
public class SensorReconciliationController {

    private final SensorReconciliationService sensorReconciliationService;

    // Nhận sensor reading và trả kết quả reconciliation.
    @PostMapping
    public ResponseEntity<SensorReconciliationResponse> reconcile(
            @Valid @RequestBody RecordSensorReadingRequest request
    ) {
        return ResponseEntity.ok(
                sensorReconciliationService.reconcile(request)
        );
    }
}
