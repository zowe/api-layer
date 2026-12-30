/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.filter;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.RequestPath;
import org.springframework.stereotype.Component;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import org.zowe.apiml.message.core.MessageService;

import java.io.IOException;
import java.util.List;
import java.util.stream.Stream;

import static org.springframework.http.HttpHeaders.CONTENT_TYPE;
import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

/**
 * Serves only the discovery paths on the internal discovery connector.
 * <p>
 * The connector exists for the registry, the HA peers and the health checks. The security chains serve
 * {@link #AUTHENTICATED_PATHS} and reads of {@link #EUREKAVERSION_PATH} to an authenticated caller; a trusted
 * client certificate is accepted only on {@code /eureka/**} and {@code /discovery/**}, which the two
 * client-certificate chains of the process decide ahead of the policy chain (the policy chain has no client
 * certificate authentication); the public dashboard paths are the only anonymous ones. The security
 * chains declare the same allow-list and deny everything else, and this filter repeats the decision in
 * front of them: the connector is reached by the HA peers and by the health checks whatever the chains
 * look like, so a chain added or reordered later cannot silently re-open the connector for the Gateway
 * and ZAAS endpoints.
 * <p>
 * The connector is identified by the port the request arrived on, never by the {@code Host} header.
 */
@Slf4j
@Component
public class DiscoveryPortGuardFilter extends PreFluxFilter {

    public static final String EUREKA_PATH = "/eureka/**";

    public static final String DISCOVERY_PATH = "/discovery/**";

    public static final String HEALTH_PATH = "/application/health";

    public static final String INFO_PATH = "/application/info";

    public static final String VERSION_PATH = "/application/version";

    /**
     * The registry version the integration startup check reads on every discovery instance to decide whether
     * the nodes have converged. Served to an authenticated caller for reads ({@code GET} and {@code HEAD})
     * only; any other method is refused like a path the connector does not serve.
     */
    public static final String EUREKAVERSION_PATH = "/application/eurekaversion";

    /**
     * The paths the internal connector serves to an authenticated caller. The registry ({@link #EUREKA_PATH})
     * and the static definitions refresh ({@link #DISCOVERY_PATH}) also accept a trusted client certificate
     * where the endpoint chain allows it; the health, info and version endpoints and the exact
     * {@code /eureka} path take basic or token credentials only, and {@link #EUREKAVERSION_PATH} takes them
     * for reads only.
     */
    public static final List<String> AUTHENTICATED_PATHS = List.of(
        EUREKA_PATH,
        DISCOVERY_PATH,
        HEALTH_PATH,
        INFO_PATH,
        VERSION_PATH
    );

    /**
     * The dashboard entry point, which {@link EurekaDashBoardRedirectFilter} forwards to {@code /eureka}, and
     * the favicon the dashboard page requests; both are public like the Eureka static assets.
     */
    private static final List<String> PUBLIC_PATHS = List.of("/", "/favicon.ico");

    private static final String FORBIDDEN_MESSAGE_KEY = "org.zowe.apiml.security.forbidden";

    private static final PathPattern EUREKAVERSION = PathPatternParser.defaultInstance.parse(EUREKAVERSION_PATH);

    private static final List<PathPattern> SERVED_PATHS = Stream.concat(AUTHENTICATED_PATHS.stream(), PUBLIC_PATHS.stream())
        .map(pattern -> PathPatternParser.defaultInstance.parse(pattern))
        .toList();

    private final MessageService messageService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    public DiscoveryPortGuardFilter(MessageService messageService) {
        super(Type.INTERNAL_ONLY);
        this.messageService = messageService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws IOException, ServletException {
        // The same segment decoding and path boundaries as the WebFlux controller mappings use.
        RequestPath path;
        try {
            path = RequestPath.parse(request.getRequestURI(), request.getContextPath());
        } catch (IllegalArgumentException e) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }

        var requestedPath = path.pathWithinApplication();
        boolean served = SERVED_PATHS.stream().anyMatch(pattern -> pattern.matches(requestedPath))
            || (isRead(request.getMethod()) && EUREKAVERSION.matches(requestedPath));
        if (served) {
            chain.doFilter(request, response);
            return;
        }

        log.debug("The internal discovery connector does not serve {} {}", request.getMethod(), requestedPath.value());
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setHeader(CONTENT_TYPE, APPLICATION_JSON_VALUE);
        response.getOutputStream().print(forbiddenMessage(requestedPath.value()));
    }

    private static boolean isRead(String method) {
        return HttpMethod.GET.matches(method) || HttpMethod.HEAD.matches(method);
    }

    private String forbiddenMessage(String path) {
        try {
            return objectMapper.writeValueAsString(
                messageService.createMessage(FORBIDDEN_MESSAGE_KEY, path).mapToView()
            );
        } catch (JsonProcessingException e) {
            log.error("Cannot serialize the message about a path the internal discovery connector does not serve", e);
            return "";
        }
    }

}
