/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
/**
 * Define default values for different enablers
 */

export const defaultPJE = {
    SSL: { protocol: { value: 'TLSv1.2', hide: true } },
};
export const defaultSpring = {
    Spring: { name: { value: '${apiml.service.serviceId}', hide: true } },
    'Scheme info': { scheme: { value: 'https' }, contextPath: { value: '/${apiml.service.serviceId}', hide: true } },
    'IP address info': {
        baseUrl: { value: '${apiml.service.scheme}://${apiml.service.hostname}:${apiml.service.port}' },
    },
    URL: {
        homePageRelativeUrl: { value: '${apiml.service.contextPath}/' },
        statusPageRelativeUrl: { value: '${apiml.service.contextPath}/' },
        healthCheckRelativeUrl: { value: '${apiml.service.contextPath}/' },
    },
    'API Info': {
        swaggerUrl: {
            value: '${apiml.service.scheme}://${apiml.service.hostname}:${apiml.service.port}${apiml.service.contextPath}',
            hide: true,
        },
        graphqlUrl: {
            value: '${apiml.service.scheme}://${apiml.service.hostname}:${apiml.service.port}${apiml.service.contextPath}',
            hide: true,
        },
    },
    SSL: { protocol: { value: 'TLSv1.2', hide: true } },
};

const sharedEureka = {
    maxRetries: { value: 30, hide: true },
    requestRetryDelay: { value: 1000, hide: true },
    registryFetchInterval: { value: 5, hide: true },
};

const sharedApiInfo = {
    gatewayUrl: { value: '${routes.gatewayUrl}' },
};

const sharedInstanceBase = {
    app: { value: '${serviceId}', hide: true },
    vipAddress: { value: '${serviceId}', hide: true },
    homePageUrl: { value: '${homePageRelativeUrl}' },
    secureVipAddress: { value: '${serviceId}', hide: true },
};

const sharedMetadata = {
    'apiml.routes.api_v1.gatewayUrl': { value: '${routes.gatewayUrl}', hide: true },
    'apiml.routes.api_v1.serviceUrl': { value: '${routes.serviceUrl}', hide: true },
    'apiml.apiInfo.0.gatewayUrl': { value: '${routes.gatewayUrl}', hide: true },
};

export const defaultNonJava = {
    Eureka: { ...sharedEureka },
    'API Info shorter': { ...sharedApiInfo },
    Instance: {
        ...sharedInstanceBase,
        healthCheckUrl: { value: '${healthCheckUrl}', hide: true },
        statusPageUrl: { value: '${statusPageUrl}', hide: true },
    },
    Metadata: { ...sharedMetadata },
};

