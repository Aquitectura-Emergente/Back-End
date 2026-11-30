package com.emsafe.aiforecasting;

import com.emsafe.aiforecasting.application.ForecastingActor;
import com.emsafe.aiforecasting.application.ForecastingActorDirectory;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;

import java.util.Date;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Las cuentas con las que se prueban los permisos. Antes los tests hacían {@code POST /api/auth/login}
 * contra el monolito con las cuentas de {@code DataInitializer}; ahora el servicio solo ve el JWT
 * (firmado con el secreto compartido) y pregunta al monolito a quién representa cada cuenta, así que
 * aquí se firman los tokens y se simula esa respuesta con los mismos datos.
 */
public final class TestActors {

    /** {@code jwt.secret} de las pruebas (el mismo que usaban con el monolito). */
    public static final String SECRET = "dGVzdC1zZWNyZXQta2V5LWZvci10ZXN0aW5nLW9ubHktbmVlZHMtMzItYnl0ZXM=";

    /** {@code ops@quantumdyn.com}: cuenta CLIENT company, su organización es su propio id. */
    public static final long COMPANY_ORG = 8;
    /** {@code facilities@harbormed.com}, otra empresa. */
    public static final long OTHER_COMPANY_ORG = 9;

    public static final String ADMIN = "admin@emsafe.com";
    public static final String COMPANY = "ops@quantumdyn.com";
    public static final String OTHER_COMPANY = "facilities@harbormed.com";
    public static final String TECHNICIAN = "marcus@emsafe.com";
    public static final String SSO = "sso@quantumdyn.com";
    public static final String WORKER = "operario1@quantumdyn.com";

    private TestActors() {
    }

    /** Lo que respondería IAM para las cuentas sembradas; cualquier otra es desconocida. */
    public static void seed(ForecastingActorDirectory directory) {
        when(directory.findByUsername(anyString())).thenReturn(Optional.empty());
        register(directory, ADMIN, new ForecastingActor(1L, true, null));
        register(directory, COMPANY, new ForecastingActor(COMPANY_ORG, false, COMPANY_ORG));
        register(directory, OTHER_COMPANY, new ForecastingActor(OTHER_COMPANY_ORG, false, OTHER_COMPANY_ORG));
        register(directory, TECHNICIAN, new ForecastingActor(2L, false, null));
        register(directory, SSO, new ForecastingActor(14L, false, COMPANY_ORG));
        register(directory, WORKER, new ForecastingActor(15L, false, null));
    }

    public static void register(ForecastingActorDirectory directory, String email, ForecastingActor actor) {
        when(directory.findByUsername(email)).thenReturn(Optional.of(actor));
    }

    /** Token de usuario como el que emite IAM ({@code sub} = correo, {@code role}). */
    public static String token(String email, String role) {
        return Jwts.builder().subject(email).claim("role", role).claim("userId", 1L)
                .issuedAt(new Date()).expiration(new Date(System.currentTimeMillis() + 3_600_000))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET))).compact();
    }

    /** Token del monolito (relay de dosimetría) entregando al inbox. */
    public static String serviceToken() {
        return Jwts.builder().subject("service:emsafe-backend").claim("role", "SERVICE")
                .issuedAt(new Date()).expiration(new Date(System.currentTimeMillis() + 3_600_000))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET))).compact();
    }
}
