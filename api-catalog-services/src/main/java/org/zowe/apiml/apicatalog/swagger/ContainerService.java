/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.swagger;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.ArrayUtils;
import org.apache.commons.lang3.BooleanUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.ServiceInstance;
import org.zowe.apiml.registry.model.DiscoveryMetadata;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.stereotype.Service;
import org.zowe.apiml.apicatalog.config.ApiLayerServices;
import org.zowe.apiml.apicatalog.model.APIContainer;
import org.zowe.apiml.apicatalog.model.APIService;
import org.zowe.apiml.apicatalog.model.CustomStyleConfig;
import org.zowe.apiml.auth.Authentication;
import org.zowe.apiml.auth.AuthenticationScheme;
import org.zowe.apiml.config.ApiInfo;
import org.zowe.apiml.eurekaservice.client.util.EurekaMetadataParser;
import org.zowe.apiml.message.log.ApimlLogger;
import org.zowe.apiml.product.logging.annotations.InjectApimlLogger;
import org.zowe.apiml.product.routing.RoutedServices;
import org.zowe.apiml.product.routing.ServiceType;
import org.zowe.apiml.product.routing.transform.TransformService;
import org.zowe.apiml.product.routing.transform.URLTransformationException;
import org.zowe.apiml.util.EurekaUtils;

import java.net.URI;
import java.util.*;
import java.util.stream.Collectors;

import static org.zowe.apiml.constants.EurekaMetadataDefinition.*;
import static org.zowe.apiml.product.constants.CoreService.GATEWAY;

/**
 * Initialize the API catalog with the running instances.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ContainerService {

    private static final String DEFAULT_APIINFO_KEY = "default";

    private final EurekaMetadataParser metadataParser = new EurekaMetadataParser();

    private final DiscoveryClient discoveryClient;
    private final TransformService transformService;
    private final CustomStyleConfig customStyleConfig;

    @Value("${apiml.catalog.hide.serviceInfo:false}")
    private boolean hideServiceInfo;

    @Value("${server.attlsClient.enabled:false}")
    private boolean isClientAttlsEnabled;

    @InjectApimlLogger
    private final ApimlLogger apimlLog = ApimlLogger.empty();

    private Set<String> getProductIds() {
        return discoveryClient.getServices().stream()
            .map(discoveryClient::getInstances)
            .flatMap(List::stream)
            .map(ServiceInstance::getMetadata)
            .map(metadata -> metadata.get(CATALOG_ID))
            .collect(Collectors.toSet());
    }

    /**
     * Return all cached service instances
     *
     * @return instances
     */
    public Collection<APIContainer> getAllContainers() {
        return getProductIds().stream()
            .map(this::getContainerById)
            .filter(Objects::nonNull)
            .toList();
    }

    private boolean isSso(ServiceInstance serviceInstance) {
        Map<String, String> eurekaMetadata = serviceInstance.getMetadata();
        return Authentication.builder()
            .scheme(AuthenticationScheme.fromString(eurekaMetadata.get(AUTHENTICATION_SCHEME)))
            .supportsSso(BooleanUtils.toBooleanObject(eurekaMetadata.get(AUTHENTICATION_SSO)))
            .build()
            .supportsSso();
    }

    /**
     * The service's advertised home page.
     * <p>
     * Read from the reserved metadata key the registry adapters populate, because Spring Cloud's
     * {@code ServiceInstance} has nowhere to carry it and {@code getUri()} loses the path - a catalog tile
     * linking to {@code https://host:port} instead of {@code https://host:port/myservice/} is a broken link.
     * Falls back to the URI for any discovery client that does not supply it.
     */
    private String getHomePageUrl(ServiceInstance serviceInstance) {
        String advertised = serviceInstance.getMetadata() == null
            ? null
            : serviceInstance.getMetadata().get(DiscoveryMetadata.HOME_PAGE_URL);
        if (advertised != null && !advertised.isBlank()) {
            return advertised;
        }

        return serviceInstance.getUri().toString();
    }

    /**
     * Whether the instance is up.
     * <p>
     * Reads the effective status from the reserved metadata key the registry adapters populate, defaulting to up
     * when a discovery client does not supply it.
     * <p>
     * Note this path is normally unreachable: a {@code DiscoveryClient} only reports instances available for
     * traffic, and Spring Cloud's Eureka client filtered to UP by default too
     * ({@code eureka.client.filter-only-up-instances}), so the previous check against the Netflix instance status
     * could only ever have returned true in production. Kept working rather than replaced with a constant, so
     * that a container genuinely reports DOWN if a client is ever configured to return non-UP instances.
     */
    private boolean isUp(ServiceInstance serviceInstance) {
        var metadata = serviceInstance.getMetadata();
        if (metadata == null) {
            return true;
        }
        String status = metadata.get(DiscoveryMetadata.INSTANCE_STATUS);
        return status == null || InstanceStatus.UP.name().equals(status);
    }

    private boolean hasHomePage(ServiceInstance serviceInstance) {
        String instanceHomePage = getHomePageUrl(serviceInstance);
        return instanceHomePage != null
            && !instanceHomePage.isEmpty();
    }

    /**
     * Try to transform the service homepage url and return it. If it fails,
     * return the original homepage url
     *
     * @param serviceInstance the service instance
     * @return the transformed homepage url
     */
    private String getInstanceHomePageUrl(ServiceInstance serviceInstance) {
        String serviceId = StringUtils.lowerCase(serviceInstance.getServiceId());
        String instanceHomePage = getHomePageUrl(serviceInstance);

        //Gateway homePage is used to hold DVIPA address and must not be modified
        if (hasHomePage(serviceInstance) && !GATEWAY.getServiceId().equals(serviceId)) {
            instanceHomePage = instanceHomePage.trim();
            RoutedServices routes = metadataParser.parseRoutes(serviceInstance.getMetadata());
            try {
                instanceHomePage = transformService.transformURL(
                    ServiceType.UI,
                    serviceId,
                    instanceHomePage,
                    routes,
                    isClientAttlsEnabled);
            } catch (URLTransformationException | IllegalArgumentException e) {
                if (!ApiLayerServices.isApiLayerService(serviceId)) {
                    apimlLog.log("org.zowe.apiml.apicatalog.homePageTransformFailed", serviceId, e.getMessage());
                }
            }
        }

        log.debug("Homepage URL for {} service is: {}", serviceId, instanceHomePage);
        return instanceHomePage;
    }

    /**
     * Rewrite the GraphQL URL an API advertises from the instance address to the service's own Gateway route,
     * the same way the home page is rewritten.
     * <p>
     * A service that already advertises the Gateway form ({@code <gateway>/<serviceId>/...}) is left as it is,
     * so the service id is not prefixed twice. When the advertised value cannot be transformed (the Gateway is
     * not known yet, no route matches the path, the value is not a valid URI) the advertised value is kept and
     * the rewrite is attempted again on the next read - nothing is remembered between reads.
     *
     * @param apiInfo   the API whose GraphQL URL is rewritten
     * @param serviceId the service id as the catalog reports it (the apimlId for an additional gateway
     *                  registration)
     * @param routes    the routes parsed from the instance metadata
     */
    private void transformGraphqlUrl(ApiInfo apiInfo, String serviceId, RoutedServices routes) {
        String advertised = apiInfo.getGraphqlUrl();
        if (StringUtils.isBlank(advertised)) {
            return;
        }

        String graphqlUrl = advertised.trim();
        if (isGatewayRouteForm(graphqlUrl, serviceId)) {
            apiInfo.setGraphqlUrl(graphqlUrl);
            log.debug("GraphQL URL for {} service is already a Gateway route: {}", serviceId, graphqlUrl);
            return;
        }

        try {
            String transformed = transformService.transformURL(ServiceType.API, serviceId, graphqlUrl, routes, isClientAttlsEnabled);
            apiInfo.setGraphqlUrl(transformed);
            log.debug("GraphQL URL for {} service is: {}", serviceId, transformed);
        } catch (URLTransformationException | IllegalArgumentException e) {
            apiInfo.setGraphqlUrl(graphqlUrl);
            log.debug("GraphQL URL for {} service could not be transformed, keeping the advertised value: {}", serviceId, e.getMessage());
        }
    }

    /**
     * Whether the advertised URL path already starts with the service's Gateway prefix, {@code /<serviceId>/}.
     */
    private boolean isGatewayRouteForm(String graphqlUrl, String serviceId) {
        String path;
        try {
            path = URI.create(graphqlUrl).getRawPath();
        } catch (IllegalArgumentException e) {
            return false;
        }

        return path != null && path.startsWith("/" + serviceId + "/");
    }

    /**
     * Get the base path for the service.
     *
     * @param serviceInstance the service instance
     * @return the base URL
     */
    private String getApiBasePath(ServiceInstance serviceInstance) {
        if (hasHomePage(serviceInstance)) {
            try {
                String apiBasePath = serviceInstance.getMetadata().get("apiml.apiBasePath");
                if (apiBasePath != null) {
                    return apiBasePath;
                }

                RoutedServices routes = metadataParser.parseRoutes(serviceInstance.getMetadata());
                return transformService.retrieveApiBasePath(
                    StringUtils.lowerCase(serviceInstance.getServiceId()),
                    getHomePageUrl(serviceInstance),
                    routes);
            } catch (URLTransformationException e) {
                if (!ApiLayerServices.isApiLayerService(serviceInstance.getServiceId())) {
                    apimlLog.log("org.zowe.apiml.apicatalog.getApiBasePathFailed", serviceInstance.getServiceId(), e.getMessage());
                }
            }
        }
        return "";
    }

    /**
     * Create a APIService object using the instances metadata
     *
     * @param serviceInstance the service instance
     * @return a APIService object
     */
    APIService createAPIServiceFromInstance(ServiceInstance serviceInstance) {
        boolean secureEnabled = serviceInstance.isSecure();

        String instanceHomePage = getInstanceHomePageUrl(serviceInstance);
        String apiBasePath = getApiBasePath(serviceInstance);

        String serviceId = StringUtils.lowerCase(serviceInstance.getServiceId());
        String title = serviceInstance.getMetadata().get(SERVICE_TITLE);
        if (GATEWAY.getServiceId().equals(serviceId)) {
            if (RegistrationType.of(serviceInstance.getMetadata()).isAdditional()) {
                // additional registration for GW means domain one, update serviceId and basePath with the ApimlId
                String apimlId = serviceInstance.getMetadata().get(APIML_ID);
                if (apimlId != null) {
                    serviceId = StringUtils.lowerCase(apimlId);
                    apiBasePath = String.join("/", "", serviceId);
                    title += " (" + apimlId + ")";
                }
            } else {
                apiBasePath = "/";
            }
        }

        Map<String, ApiInfo> apiInfoById = new HashMap<>();
        try {
            List<ApiInfo> apiInfoList = metadataParser.parseApiInfo(serviceInstance.getMetadata());
            RoutedServices routes = metadataParser.parseRoutes(serviceInstance.getMetadata());
            for (ApiInfo apiInfo : apiInfoList) {
                transformGraphqlUrl(apiInfo, serviceId, routes);
            }
            apiInfoList.stream().filter(apiInfo -> apiInfo.getApiId() != null).forEach(apiInfo -> {
                String id = (apiInfo.getMajorVersion() < 0) ? DEFAULT_APIINFO_KEY : apiInfo.getApiId() + " v" + apiInfo.getVersion();
                apiInfoById.put(id, apiInfo);
            });
            if (!apiInfoById.containsKey(DEFAULT_APIINFO_KEY)) {
                ApiInfo defaultApiInfo = apiInfoList.stream().filter(ApiInfo::isDefaultApi).findFirst().orElse(null);
                apiInfoById.put(DEFAULT_APIINFO_KEY, defaultApiInfo);
            }
        } catch (Exception ex) {
            log.info("createApiServiceFromInstance#incorrectVersions {}", ex.getMessage());
        }

        return new APIService.Builder(serviceId)
            .title(title)
            .description(serviceInstance.getMetadata().get(SERVICE_DESCRIPTION))
            .tileDescription(serviceInstance.getMetadata().get(CATALOG_DESCRIPTION))
            .secured(secureEnabled)
            .baseUrl(getHomePageUrl(serviceInstance))
            .homePageUrl(instanceHomePage)
            .basePath(apiBasePath)
            .sso(isSso(serviceInstance))
            .apis(apiInfoById)
            .instanceId(serviceInstance.getInstanceId())
            .build();
    }

    /**
     * Create a new container based on information in a new instance
     *
     * @param productFamilyId parent id
     * @param serviceInstances   all instances
     * @return a new container
     */
    private APIContainer createNewContainerFromService(String productFamilyId, ServiceInstance...serviceInstances) {
        if (serviceInstances.length == 0) {
            return null;
        }

        Map<String, String> instanceInfoMetadata = serviceInstances[0].getMetadata();
        String title = instanceInfoMetadata.get(CATALOG_TITLE);
        String description = instanceInfoMetadata.get(CATALOG_DESCRIPTION);
        String version = instanceInfoMetadata.get(CATALOG_VERSION);
        APIContainer container = new APIContainer();
        container.setStatus("UP");
        container.setId(productFamilyId);
        container.setDescription(description);
        container.setTitle(title);
        container.setVersion(version);
        log.debug("updated Container cache with product family: " + productFamilyId + ": " + title);

        // create API Service from instance and update container last changed date
        for (ServiceInstance serviceInstance : serviceInstances) {
            container.addService(createAPIServiceFromInstance(serviceInstance));
        }
        return container;
    }

    /**
     * Resolve the registered instances behind an API service.
     * <p>
     * An additional gateway registration is registered in discovery under the gateway service id with its
     * {@code apimlId} in the metadata, while the catalog exposes it under the apimlId
     * (see {@link #createAPIServiceFromInstance}). Looking that rewritten id up in discovery finds nothing, so
     * fall back to the additional gateway registrations carrying the apimlId.
     */
    private List<ServiceInstance> getServiceInstances(APIService apiService) {
        String serviceId = apiService.getServiceId();
        List<ServiceInstance> instances = discoveryClient.getInstances(serviceId);
        if (instances != null && !instances.isEmpty()) {
            return instances;
        }

        List<ServiceInstance> gatewayInstances = discoveryClient.getInstances(GATEWAY.getServiceId());
        return gatewayInstances.stream()
            .filter(instance -> instance.getMetadata() != null)
            .filter(instance -> RegistrationType.of(instance.getMetadata()).isAdditional())
            .filter(instance -> serviceId != null && serviceId.equalsIgnoreCase(instance.getMetadata().get(APIML_ID)))
            .toList();
    }

    boolean update(APIService apiService) {
        List<ServiceInstance> instances = getServiceInstances(apiService);

        boolean isUp = instances.stream().anyMatch(this::isUp);
        boolean isSso = instances.stream().allMatch(this::isSso);

        apiService.setStatus(isUp ? "UP" : "DOWN");
        apiService.setSsoAllInstances(isSso);

        return isUp;
    }

    private void setStatus(APIContainer apiContainer, int servicesCount, int activeServicesCount) {
        apiContainer.setTotalServices(servicesCount);
        apiContainer.setActiveServices(activeServicesCount);

        if (activeServicesCount == 0) {
            apiContainer.setStatus("DOWN");
        } else if (activeServicesCount == servicesCount) {
            apiContainer.setStatus("UP");
        } else {
            apiContainer.setStatus("WARNING");
        }
    }

    /**
     * Map the configuration to customize the Catalog UI to the container
     *
     * @param apiContainer
     */
    private void setCustomUiConfig(APIContainer apiContainer) {
        apiContainer.setCustomStyleConfig(customStyleConfig);
    }


    /**
     * Update the summary totals, sso and API IDs info for a container based on it's running services
     *
     * @param apiContainer calculate totals for this container
     */
    public void calculateContainerServiceValues(APIContainer apiContainer) {
        if (apiContainer.getServices() == null) {
            apiContainer.setServices(new HashSet<>());
        }

        int servicesCount = apiContainer.getServices().size();
        int activeServicesCount = 0;
        boolean isSso = servicesCount > 0;
        for (APIService apiService : apiContainer.getServices()) {
            if (update(apiService)) {
                activeServicesCount++;
            }
            isSso &= apiService.isSsoAllInstances();
        }

        setStatus(apiContainer, servicesCount, activeServicesCount);
        apiContainer.setSso(isSso);
        apiContainer.setHideServiceInfo(hideServiceInfo);

        // set metadata to customize the UI
        if (customStyleConfig != null) {
            setCustomUiConfig(apiContainer);
        }

    }

    /**
     * return cached service instance by id
     *
     * @param id service identifier
     * @return {@link APIContainer}
     */
    public APIContainer getContainerById(String id) {
        if (id == null) {
            return null;
        }

        var instances = discoveryClient.getServices().stream()
            .map(discoveryClient::getInstances)
            .flatMap(List::stream)
            .filter(instance -> id.equalsIgnoreCase(instance.getMetadata().get(CATALOG_ID)))
            .toArray(ServiceInstance[]::new);

        if (ArrayUtils.isEmpty(instances)) {
            return null;
        }

        var container = createNewContainerFromService(id, instances);
        if (container == null) {
            return null;
        }
        calculateContainerServiceValues(container);
        return container;
    }

    public APIService getService(String serviceId) {
        return EurekaUtils.getInstanceInfo(discoveryClient, serviceId)
            .map(instance -> {
                var apiService = createAPIServiceFromInstance(instance);
                update(apiService);
                return apiService;
            })
            .orElse(null);
    }

}
