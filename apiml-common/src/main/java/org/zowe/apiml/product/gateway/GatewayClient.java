/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.product.gateway;

import lombok.Setter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.zowe.apiml.product.instance.ServiceAddress;

/**
 * Container object for {@link ServiceAddress} of the Gateway of this API ML.
 * <p>
 * It holds two addresses:
 * <ul>
 *     <li><b>external address</b> ({@link #getGatewayConfigProperties()}) - the host and port the clients use (e.g.
 *     DVIPA) taken from {@code apiml.service.externalUrl}. It is used to build URLs handed out to the clients (links,
 *     redirects, server URLs in API documentation). Its scheme is the one the Gateway is called with by API ML
 *     ({@code http} with AT-TLS client enabled); the code building URLs for the clients sets {@code https} where
 *     needed.</li>
 *     <li><b>internal address</b> ({@link #getInternalGatewayConfigProperties()}) - the address of a Gateway instance
 *     as registered in Discovery Service (instance hostname and port, e.g. LPAR). It is set by
 *     {@link GatewayInstanceInitializer} in the services of the microservice deployment that call the Gateway with
 *     it. When it is not set, the external address is used instead.</li>
 * </ul>
 */
@Component
@SuppressWarnings("squid:S3077")
public class GatewayClient {

    /**
     * External address of the Gateway, see {@link #getGatewayConfigProperties()}.
     */
    @Setter
    private volatile ServiceAddress gatewayConfigProperties;

    /**
     * Internal address of the Gateway, see {@link #getInternalGatewayConfigProperties()}.
     */
    @Setter
    private volatile ServiceAddress internalGatewayConfigProperties;

    public GatewayClient(@Autowired(required = false) ServiceAddress gatewayConfigProperties) {
        this.gatewayConfigProperties = gatewayConfigProperties;
    }

    /**
     * Retrieves the external address of the Gateway (e.g. DVIPA), which is used by the clients of API ML. Use it to
     * build URLs handed out to the clients.
     * When the address is not available (or not discovered yet), GatewayNotAvailableException is thrown
     *
     * @return external address of the Gateway
     */
    public ServiceAddress getGatewayConfigProperties() {
        if (gatewayConfigProperties == null) {
            throw new GatewayNotAvailableException("No Gateway Instance is available at the moment");
        }

        return gatewayConfigProperties;
    }

    /**
     * Retrieves the internal address of the Gateway, a Gateway instance as registered in Discovery Service (e.g. LPAR
     * hostname). To build URLs handed out to the clients use {@link #getGatewayConfigProperties()}.
     * <p>
     * When the internal address is not set, the external address is returned.
     * When no address is available (or not discovered yet), GatewayNotAvailableException is thrown
     *
     * @return internal address of the Gateway
     */
    public ServiceAddress getInternalGatewayConfigProperties() {
        ServiceAddress internal = internalGatewayConfigProperties;
        if (internal != null) {
            return internal;
        }
        return getGatewayConfigProperties();
    }

    /**
     * Check whether the GatewayClient contains GatewayConfigProperties instance
     *
     * @return true when GatewayConfigProperties are initialized
     */
    public boolean isInitialized() {
        return gatewayConfigProperties != null;
    }
}
