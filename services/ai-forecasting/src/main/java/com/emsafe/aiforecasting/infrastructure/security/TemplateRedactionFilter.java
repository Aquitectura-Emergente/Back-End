package com.emsafe.aiforecasting.infrastructure.security;

import com.emsafe.aiforecasting.application.TemplateOnlyRedaction;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Lleva {@link TemplateOnlyRedaction} a través de HTTP.
 *
 * <p>Cuando AI Forecasting vivía en el monolito, la semilla de demo envolvía el drenaje del relay en
 * {@code TemplateOnlyRedaction.run(...)} y, como el inbox se procesaba en el mismo hilo, las
 * evaluaciones del historial se redactaban con la plantilla en vez de con Gemini (el arreglo del
 * PR #31). Un {@code ThreadLocal} no cruza la red, así que el monolito manda la cabecera
 * {@value #HEADER}{@code : template} y este filtro abre el mismo ámbito para la petición.</p>
 *
 * <p>Solo se hace caso a la cabecera si quien llama es otro servicio: un usuario no puede apagar el
 * LLM de una evaluación en vivo.</p>
 */
public class TemplateRedactionFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Emsafe-Redaction";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if ("template".equalsIgnoreCase(request.getHeader(HEADER)) && fromService()) {
            IOException[] io = new IOException[1];
            ServletException[] servlet = new ServletException[1];
            TemplateOnlyRedaction.run(() -> {
                try {
                    chain.doFilter(request, response);
                } catch (IOException e) {
                    io[0] = e;
                } catch (ServletException e) {
                    servlet[0] = e;
                }
            });
            if (io[0] != null) throw io[0];
            if (servlet[0] != null) throw servlet[0];
            return;
        }
        chain.doFilter(request, response);
    }

    private static boolean fromService() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_SERVICE".equals(a.getAuthority()));
    }
}
