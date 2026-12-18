/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.zaas.zaas;

import jakarta.servlet.http.HttpServletRequest;
import org.zowe.apiml.mcp.McpDelegation;
import org.zowe.apiml.security.common.filter.CategorizeCertsFilter;

import java.security.cert.X509Certificate;

/**
 * Recognition of the internal MCP marker of the Gateway to ZAAS scheme call (decision G4 of
 * #5108). The marker asks for the actor claim in the Zowe JWT minted for the call, so it is
 * honoured only when the call arrived over the client-certificate channel of the Gateway: the
 * request was authenticated with a client certificate issued by API ML, which is how the Gateway
 * authenticates its scheme calls. A marker sent by any other caller is ignored.
 */
public final class McpDelegationRequest {

    private McpDelegationRequest() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * @param request request of the ZAAS scheme endpoint
     * @return {@code true} when the request carries the internal MCP marker and was
     *     authenticated with the client certificate of the Gateway
     */
    public static boolean isTrustedRouteMarker(HttpServletRequest request) {
        if (request == null) {
            return false;
        }
        if (!McpDelegation.ROUTE_HEADER_VALUE.equalsIgnoreCase(request.getHeader(McpDelegation.ROUTE_HEADER))) {
            return false;
        }
        if (!(request.getAttribute(CategorizeCertsFilter.ATTR_NAME_JAKARTA_SERVLET_REQUEST_X509_CERTIFICATE)
            instanceof X509Certificate[] certificates)) {
            return false;
        }
        return certificates.length > 0;
    }

}
