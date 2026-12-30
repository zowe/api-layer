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
import org.springframework.http.server.RequestPath;
import org.springframework.stereotype.Component;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import org.zowe.apiml.message.core.MessageService;

import java.io.IOException;

import static org.springframework.http.HttpHeaders.CONTENT_TYPE;
import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

/**
 * Hides Eureka endpoints on the external gateway port.
 */
@Component
public class HideInternalEndpointsFilter extends PreFluxFilter {

    private static final PathPattern DISCOVERY_PATH = PathPatternParser.defaultInstance.parse("/eureka/**");

    private final String error404Message;

    public HideInternalEndpointsFilter(MessageService messageService) throws JsonProcessingException {
        super(Type.EXTERNAL_ONLY);
        error404Message = new ObjectMapper().writeValueAsString(
            messageService.createMessage("org.zowe.apiml.common.notFound").mapToView()
        );
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws IOException, ServletException {
        // Use the same segment decoding and path boundaries as WebFlux controller mappings.
        RequestPath path;
        try {
            path = RequestPath.parse(request.getRequestURI(), request.getContextPath());
        } catch (IllegalArgumentException e) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }
        if (DISCOVERY_PATH.matches(path.pathWithinApplication())) {
            response.addHeader(CONTENT_TYPE, APPLICATION_JSON_VALUE);
            response.getOutputStream().print(error404Message);
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        } else {
            chain.doFilter(request, response);
        }
    }

}
