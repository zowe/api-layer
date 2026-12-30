/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { render, screen } from '@testing-library/react';
import '@testing-library/jest-dom';
import InstanceInfo from './InstanceInfo';
import type { CatalogContainer, CatalogService } from '../../api/catalog';

function service(overrides: Partial<CatalogService> = {}): CatalogService {
    return {
        serviceId: 'gateway',
        title: 'API Gateway',
        description: '',
        tileDescription: '',
        status: 'UP',
        secured: true,
        baseUrl: 'https://localhost:6000',
        homePageUrl: '',
        basePath: '/gateway/api/v1',
        apiDoc: null,
        defaultApiVersion: 'v1',
        apiDocErrorMessage: null,
        apiVersions: ['v1'],
        sso: false,
        ssoAllInstances: false,
        apis: {
            v1: {
                apiId: 'zowe.apiml.gateway',
                gatewayUrl: 'gateway/api/v1',
                version: '1.0.0',
                swaggerUrl: null,
                graphqlUrl: null,
                documentationUrl: null,
                codeSnippet: [],
                defaultApi: true,
            },
        },
        instances: [],
        ...overrides,
    };
}

function tile(hideServiceInfo = false): CatalogContainer {
    return {
        id: 'apiml',
        title: 'API ML',
        description: '',
        version: '1.0.0',
        status: 'UP',
        sso: false,
        hideServiceInfo,
        totalServices: null,
        activeServices: null,
        customStyleConfig: null,
        services: [],
    };
}

describe('InstanceInfo', () => {
    it('shows the selected API ID and the instance URL', () => {
        render(<InstanceInfo service={service()} selectedVersion="v1" tiles={[tile()]} />);

        expect(screen.getByText('Instance URL:')).toBeInTheDocument();
        expect(screen.getByText('https://localhost:6000')).toHaveAttribute('id', 'instanceUrl');
        expect(screen.getByText('API ID:')).toBeInTheDocument();
        expect(screen.getByText('zowe.apiml.gateway')).toHaveAttribute('id', 'appid');
    });

    it('uses the default API version when no version is selected', () => {
        render(<InstanceInfo service={service()} tiles={[tile()]} />);

        expect(screen.getByText('zowe.apiml.gateway')).toBeInTheDocument();
    });

    it('falls back to the default map entry when no default API version is declared', () => {
        const fallback = service({
            defaultApiVersion: null,
            apis: {
                default: {
                    apiId: 'zowe.apiml.gateway',
                    gatewayUrl: null,
                    version: null,
                    swaggerUrl: null,
                    graphqlUrl: null,
                    documentationUrl: null,
                    codeSnippet: [],
                    defaultApi: true,
                },
            },
        });
        render(<InstanceInfo service={fallback} tiles={[tile()]} />);

        expect(screen.getByText('zowe.apiml.gateway')).toBeInTheDocument();
    });

    it('hides the instance URL when the single catalog tile sets hideServiceInfo', () => {
        render(<InstanceInfo service={service()} selectedVersion="v1" tiles={[tile(true)]} />);

        expect(screen.queryByText('https://localhost:6000')).not.toBeInTheDocument();
        expect(screen.getByText('zowe.apiml.gateway')).toBeInTheDocument();
    });

    it('renders an empty API ID when no API metadata matches the selection', () => {
        render(<InstanceInfo service={service({ apis: {}, defaultApiVersion: null })} tiles={[]} />);

        expect(screen.getByText('API ID:')).toBeInTheDocument();
        expect(document.getElementById('appid')).toHaveTextContent('');
    });
});
