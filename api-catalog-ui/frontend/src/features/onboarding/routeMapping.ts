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
 * Request mapping preview of the onboarding wizard: which service address a gateway request of a
 * route reaches. The gateway serves a static route at `/<serviceId><gatewayUrl>/**` and forwards
 * the rest of the path to `<baseUrl><serviceRelativeUrl>/**`. The preview only joins the values
 * the user typed; it never sends a request.
 */
export interface RouteInput {
    serviceId: string;
    gatewayUrl: string;
    serviceRelativeUrl: string;
    baseUrl: string;
    /** Example endpoint below the route, for example `/items`. */
    endpoint: string;
}

/** An address in three parts, so the view can highlight the part the route replaces. */
export interface AddressParts {
    prefix: string;
    route: string;
    endpoint: string;
}

export interface RouteMapping {
    gateway: AddressParts;
    service: AddressParts;
}

function trimSlashes(value: string): string {
    return value.trim().replace(/^\/+/, '').replace(/\/+$/, '');
}

/** `/` + the path without surrounding slashes; an empty path stays empty. */
function asPath(value: string): string {
    const trimmed = trimSlashes(value);
    return trimmed === '' ? '' : `/${trimmed}`;
}

export function normalizeEndpoint(endpoint: string): string {
    return asPath(endpoint);
}

export function mapRoute(input: RouteInput): RouteMapping {
    const serviceId = input.serviceId.trim();
    const gatewayRoute = asPath(input.gatewayUrl);
    const baseUrl = input.baseUrl.trim().replace(/\/+$/, '');
    const endpoint = normalizeEndpoint(input.endpoint);
    let serviceRoute = asPath(input.serviceRelativeUrl);
    if (serviceRoute === '' && input.serviceRelativeUrl.trim() === '') {
        serviceRoute = '/{servicePath}';
    }
    return {
        gateway: {
            prefix: serviceId === '' ? '/{serviceId}' : `/${serviceId}`,
            route: gatewayRoute === '' ? '/{gatewayPath}' : gatewayRoute,
            endpoint,
        },
        service: {
            prefix: baseUrl === '' ? '{baseUrl}' : baseUrl,
            route: serviceRoute,
            endpoint,
        },
    };
}
