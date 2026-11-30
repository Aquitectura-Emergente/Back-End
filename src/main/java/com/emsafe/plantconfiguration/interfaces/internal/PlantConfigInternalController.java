package com.emsafe.plantconfiguration.interfaces.internal;

import com.emsafe.plantconfiguration.application.JobPositionService;
import com.emsafe.plantconfiguration.interfaces.rest.dto.JobPositionDto;
import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

/** Catálogo de puestos para otros servicios (AI Forecasting). Solo con token de servicio. */
@Hidden
@RestController
@RequestMapping("/internal/plant-config")
@RequiredArgsConstructor
public class PlantConfigInternalController {

    private final JobPositionService positions;

    /** {@code id → nombre} de los puestos de la organización. */
    @GetMapping("/organizations/{organizationId}/position-names")
    public Map<Long, String> positionNames(@PathVariable Long organizationId) {
        Map<Long, String> names = new HashMap<>();
        for (JobPositionDto p : positions.listFor(organizationId, null)) {
            if (p != null && p.id() != null && p.name() != null) {
                names.put(p.id(), p.name());
            }
        }
        return names;
    }
}
