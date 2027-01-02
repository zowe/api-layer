/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { mapRoute, normalizeEndpoint } from './routeMapping';

describe('route mapping preview', () => {
    it('maps a gateway request to the service request of the route', () => {
        expect(
            mapRoute({
                serviceId: 'sampleservice',
                gatewayUrl: '/api/v1',
                serviceRelativeUrl: '/sampleservice/api/v1',
                baseUrl: 'https://localhost:10012',
                endpoint: '/greeting',
            })
        ).toEqual({
            gateway: { prefix: '/sampleservice', route: '/api/v1', endpoint: '/greeting' },
            service: { prefix: 'https://localhost:10012', route: '/sampleservice/api/v1', endpoint: '/greeting' },
        });
    });

    it('joins the parts with exactly one slash', () => {
        const mapping = mapRoute({
            serviceId: 'inventory',
            gatewayUrl: 'api/v1/',
            serviceRelativeUrl: 'stock/',
            baseUrl: 'https://inventory.example.org:8443/',
            endpoint: '//items',
        });
        expect(mapping.gateway).toEqual({ prefix: '/inventory', route: '/api/v1', endpoint: '/items' });
        expect(mapping.service).toEqual({
            prefix: 'https://inventory.example.org:8443',
            route: '/stock',
            endpoint: '/items',
        });
    });

    it('names the missing parts instead of showing an empty address', () => {
        const mapping = mapRoute({ serviceId: ' ', gatewayUrl: '', serviceRelativeUrl: '', baseUrl: '', endpoint: '' });
        expect(mapping.gateway).toEqual({ prefix: '/{serviceId}', route: '/{gatewayPath}', endpoint: '' });
        expect(mapping.service).toEqual({ prefix: '{baseUrl}', route: '/{servicePath}', endpoint: '' });
    });

    it('keeps a service path of a single slash as the service root', () => {
        const mapping = mapRoute({
            serviceId: 'root',
            gatewayUrl: '/api/v1',
            serviceRelativeUrl: '/',
            baseUrl: 'http://localhost:8080',
            endpoint: 'health',
        });
        expect(mapping.service).toEqual({ prefix: 'http://localhost:8080', route: '', endpoint: '/health' });
    });

    it('normalizes an example endpoint to one leading slash and trims it', () => {
        expect(normalizeEndpoint('  items ')).toBe('/items');
        expect(normalizeEndpoint('///items/1')).toBe('/items/1');
        expect(normalizeEndpoint('   ')).toBe('');
    });
});
