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

import com.netflix.appinfo.InstanceInfo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.cloud.client.discovery.event.HeartbeatEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.zowe.apiml.message.log.ApimlLogger;
import org.zowe.apiml.product.constants.CoreService;
import org.zowe.apiml.product.instance.InstanceInitializationException;
import org.zowe.apiml.product.instance.ServiceAddress;
import org.zowe.apiml.product.instance.lookup.InstanceLookupExecutor;
import org.zowe.apiml.product.logging.annotations.InjectApimlLogger;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Map;

import static org.zowe.apiml.constants.EurekaMetadataDefinition.SERVICE_EXTERNAL_URL;

/**
 * GatewayInstanceInitializer takes care about starting the lookup for Gateway instance after the context is started
 * Its meant to be created as a bean, as it is for example by SecurityServiceConfiguration in security-service-client-spring
 * <p>
 * It is used only when the Gateway runs in a separate process (microservice deployment). In the modulith, the Gateway
 * addresses are known from the configuration and this initializer is not created.
 * <p>
 * It sets both addresses of {@link GatewayClient}:
 * <ul>
 *     <li>external address - the host and port from the Gateway's metadata {@code apiml.service.externalUrl} (the
 *     address the clients use, e.g. DVIPA), with a fallback to the instance's home page URL. The scheme is taken from
 *     the home page URL.</li>
 *     <li>internal address - from the instance's home page URL (instance hostname and port, e.g. LPAR).</li>
 * </ul>
 *
 * @deprecated used only in the microservice deployment, which is deprecated. In the modulith, the Gateway addresses
 * are known from the configuration. It will be removed in v4 together with the microservice deployment.
 */
@Slf4j
@RequiredArgsConstructor
@Deprecated(since = "3.6.15", forRemoval = true)
public class GatewayInstanceInitializer {

    private final InstanceLookupExecutor instanceLookupExecutor;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final GatewayClient gatewayClient;

    @InjectApimlLogger
    private final ApimlLogger apimlLog = ApimlLogger.empty();

    /**
     * @return external address of the Gateway, see {@link GatewayClient#getGatewayConfigProperties()}
     */
    ServiceAddress processExternal(InstanceInfo instanceInfo) {
        ServiceAddress instanceAddress = processInternal(instanceInfo);
        String externalUrl = getExternalUrl(instanceInfo);
        if (externalUrl == null) {
            log.debug("Gateway externalUrl is not available, using homePageUrl: {}", instanceInfo.getHomePageUrl());
            return instanceAddress;
        }

        log.debug("Gateway externalUrl: {}", externalUrl);
        String externalHost = getHost(externalUrl);
        if (externalHost == null) {
            log.debug("Gateway externalUrl {} has no valid host, using homePageUrl: {}", externalUrl, instanceInfo.getHomePageUrl());
            return instanceAddress;
        }

        // the scheme is the one the Gateway registered with, as for the internal address
        return ServiceAddress.builder()
            .scheme(instanceAddress.getScheme())
            .hostname(externalHost)
            .build();
    }

    /**
     * @return internal address of the Gateway, see {@link GatewayClient#getInternalGatewayConfigProperties()}
     */
    ServiceAddress processInternal(InstanceInfo instanceInfo) {
        log.debug("Gateway homePageUrl: {}", instanceInfo.getHomePageUrl());
        return toServiceAddress(instanceInfo.getHomePageUrl());
    }

    private String getExternalUrl(InstanceInfo instanceInfo) {
        Map<String, String> metadata = instanceInfo.getMetadata();
        if (metadata == null) {
            return null;
        }
        return StringUtils.trimToNull(metadata.get(SERVICE_EXTERNAL_URL));
    }

    /**
     * @return {@code host:port} of the URL, or {@code null} if the URL is not valid or has no host
     */
    private String getHost(String url) {
        try {
            URI uri = new URI(url);
            return uri.getHost() == null ? null : uri.getHost() + ":" + uri.getPort();
        } catch (URISyntaxException e) {
            return null;
        }
    }

    private ServiceAddress toServiceAddress(String url) {
        try {
            URI uri = new URI(url);
            return ServiceAddress.builder()
                .scheme(uri.getScheme())
                .hostname(uri.getHost() + ":" + uri.getPort())
                .build();
        } catch (Exception e) {
            throw new InstanceInitializationException(e.getMessage());
        }
    }

    @EventListener({HeartbeatEvent.class, ApplicationReadyEvent.class})
    @SuppressWarnings("removal") // GatewayLookupCompleteEvent is deprecated for removal together with this class
    public void init() {

        log.debug("GatewayInstanceInitializer starting asynchronous initialization of Gateway configuration");

        instanceLookupExecutor.run(
            CoreService.GATEWAY.getServiceId(),
            instance -> {
                ServiceAddress internal = processInternal(instance);
                ServiceAddress external = processExternal(instance);

                log.debug(
                    "GatewayInstanceInitializer has been initialized with Gateway instance on url: {}://{} (internal url: {}://{})",
                    external.getScheme(),
                    external.getHostname(),
                    internal.getScheme(),
                    internal.getHostname()
                );

                // internal address first, the availability of the Gateway is checked via the external one
                gatewayClient.setInternalGatewayConfigProperties(internal);
                gatewayClient.setGatewayConfigProperties(external);
                applicationEventPublisher.publishEvent(new GatewayLookupCompleteEvent(this));
            },
            (exception, isStopped) -> {
                if (Boolean.TRUE.equals(isStopped)) {
                    apimlLog.log("org.zowe.apiml.common.gatewayInstanceInitializerStopped", exception.getMessage());
                }
            }
        );
    }
}
