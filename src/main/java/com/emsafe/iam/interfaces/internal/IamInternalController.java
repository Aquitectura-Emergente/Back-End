package com.emsafe.iam.interfaces.internal;

import com.emsafe.iam.domain.model.AppUser;
import com.emsafe.iam.infrastructure.persistence.UserRepository;
import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Lecturas de IAM para otros servicios (hoy, AI Forecasting). Solo con token de servicio
 * ({@code /internal/**}). Devuelve lo mínimo: nunca el hash de la clave ni datos de contacto.
 */
@Hidden
@RestController
@RequestMapping("/internal/iam")
@RequiredArgsConstructor
public class IamInternalController {

    private final UserRepository users;

    /**
     * Cuenta que hizo una petición al otro servicio. {@code enabled} reproduce lo que hace
     * {@code JwtAuthFilter} aquí: un token de una cuenta desactivada deja de valer al momento,
     * aunque no haya caducado.
     */
    public record UserSummary(Long id, String role, String clientType, Long organizationId, boolean enabled) {
    }

    @GetMapping("/users/by-email")
    @Transactional(readOnly = true)
    public ResponseEntity<UserSummary> byEmail(@RequestParam String email) {
        return users.findByEmail(email)
                .map(u -> ResponseEntity.ok(new UserSummary(u.getId(), u.getRole().name(), u.getClientType(),
                        u.getOrganizationId(),
                        // La misma regla que UserDetailsServiceImpl (null = cuenta antigua activa).
                        u.getStatus() == null || "active".equalsIgnoreCase(u.getStatus()))))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Nombres de operarios de una organización ({@code users.organization_id}) con nombre no
     * vacío. Los ids de otra organización se omiten sin error.
     */
    @GetMapping("/organizations/{organizationId}/worker-names")
    @Transactional(readOnly = true)
    public Map<Long, String> workerNames(@PathVariable Long organizationId, @RequestParam Set<Long> ids) {
        Map<Long, String> names = new HashMap<>();
        if (ids == null || ids.isEmpty()) return names;
        for (AppUser u : users.findAllById(ids)) {
            if (Objects.equals(u.getOrganizationId(), organizationId) && u.getName() != null
                    && !u.getName().isBlank()) {
                names.put(u.getId(), u.getName().trim());
            }
        }
        return names;
    }
}
