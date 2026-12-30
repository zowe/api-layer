/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.config;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.zowe.apiml.product.gateway.GatewayClient;
import org.zowe.apiml.product.instance.ServiceAddress;

import java.net.URI;
import java.net.URISyntaxException;

/**
 * Address of the Gateway for the URLs the API Catalog hands out to the clients (links and server URLs in the API
 * documentation, home pages of the services).
 * <p>
 * The clients, including the API Catalog web page in the browser, reach the Gateway via the external URL of API ML
 * (e.g. DVIPA), so the host and port are taken from {@code apiml.service.externalUrl}. The scheme is taken from
 * {@link GatewayClient}. When the external URL is not configured or not valid, the address from
 * {@link GatewayClient} is used as it is.
 * <p>
 * It does not change {@link GatewayClient}, which is shared with the other components.
 */
@Slf4j
@Component
public class ExternalGatewayAddress {

    private final GatewayClient gatewayClient;
    private final String externalHostname;

    /**
     * {@link GatewayClient} returning the address of {@link #get()}, for the classes that need a
     * {@link GatewayClient} to build the URLs for the clients. It is not a Spring bean.
     */
    @Getter
    private final GatewayClient gatewayClientForClients;

    public ExternalGatewayAddress(
        GatewayClient gatewayClient,
        @Value("${apiml.service.externalUrl:#{null}}") String externalUrl
    ) {
        this.gatewayClient = gatewayClient;
        this.externalHostname = toHostname(externalUrl);
        this.gatewayClientForClients = new GatewayClient(null) {
            @Override
            public ServiceAddress getGatewayConfigProperties() {
                return get();
            }

            @Override
            public boolean isInitialized() {
                return gatewayClient.isInitialized();
            }
        };
    }

    /**
     * @return the address of the Gateway for the URLs handed out to the clients: the scheme from
     * {@link GatewayClient}, the host and port from {@code apiml.service.externalUrl}
     * @throws org.zowe.apiml.product.gateway.GatewayNotAvailableException when the Gateway is not available yet
     */
    public ServiceAddress get() {
        ServiceAddress gatewayAddress = gatewayClient.getGatewayConfigProperties();
        if (externalHostname == null) {
            return gatewayAddress;
        }

        return ServiceAddress.builder()
            .scheme(gatewayAddress.getScheme())
            .hostname(externalHostname)
            .build();
    }

    private static String toHostname(String externalUrl) {
        if (externalUrl == null || externalUrl.isBlank()) {
            return null;
        }

        try {
            URI uri = new URI(externalUrl.trim());
            if (uri.getHost() == null) {
                log.debug("apiml.service.externalUrl {} has no host, the Gateway address is used", externalUrl);
                return null;
            }
            return uri.getPort() < 0 ? uri.getHost() : uri.getHost() + ":" + uri.getPort();
        } catch (URISyntaxException e) {
            log.debug("apiml.service.externalUrl {} is not valid, the Gateway address is used", externalUrl);
            return null;
        }
    }

}
