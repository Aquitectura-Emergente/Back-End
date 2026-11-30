package com.emsafe.aiforecasting.infrastructure.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Autentica la petición con el JWT de EMSafe sin llamar a IAM: la firma (secreto compartido) y la
 * caducidad bastan para saber <em>quién</em> es. <em>Qué puede ver</em> lo decide después
 * {@code ForecastingAccessPolicy}, que sí consulta al monolito (y así una cuenta desactivada deja
 * de entrar).
 *
 * <p>El nombre de la autenticación es el {@code sub} del token: el correo del usuario, o
 * {@code service:<nombre>} para otro servicio. La autoridad es {@code ROLE_<role>}.</p>
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final ServiceJwt jwt;

    public JwtAuthenticationFilter(ServiceJwt jwt) {
        this.jwt = jwt;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            jwt.verify(header.substring(7)).ifPresent(p -> {
                if (p.subject() == null || p.role() == null) return;
                // Un token con role=SERVICE solo cuenta como servicio si además su sujeto lo es.
                if (ServiceJwt.SERVICE_ROLE.equals(p.role()) && !p.isService()) return;
                UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                        p.subject(), null, List.of(new SimpleGrantedAuthority("ROLE_" + p.role())));
                SecurityContextHolder.getContext().setAuthentication(auth);
            });
        }
        chain.doFilter(request, response);
    }
}
