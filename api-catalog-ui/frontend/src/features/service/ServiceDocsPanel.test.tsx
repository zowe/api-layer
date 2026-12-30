/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { fireEvent, render, screen, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import type { CatalogContainer, CatalogService } from '../../api/catalog';
import ServiceDocsPanel from './ServiceDocsPanel';

jest.mock('../../components/Swagger/SwaggerContainer', () => ({
    __esModule: true,
    default: ({
        service: swaggerService,
        tiles,
        selectedVersion,
    }: {
        service: { serviceId: string };
        tiles: unknown[];
        selectedVersion: string | null;
    }) => (
        <div
            data-testid="swagger-area"
            data-service={swaggerService.serviceId}
            data-tiles={String(tiles.length)}
            data-version={String(selectedVersion)}
        />
    ),
}));

jest.mock('../../components/GraphQL/GraphQLUIApiml', () => ({
    __esModule: true,
    default: ({ graphqlUrl: url }: { graphqlUrl: string }) => <div data-testid="graphql-area" data-url={url} />,
}));

jest.mock('../../components/ServiceVersionDiff/ServiceVersionDiffContainer', () => ({
    __esModule: true,
    default: ({
        serviceId,
        versions,
        selectedVersion,
        isDialogOpen,
    }: {
        serviceId: string;
        versions: string[];
        selectedVersion: string | null;
        isDialogOpen: boolean;
    }) => (
        <div
            data-testid="diff-dialog"
            data-service={serviceId}
            data-versions={versions.join(',')}
            data-selected={selectedVersion}
            data-open={String(isDialogOpen)}
        />
    ),
}));

function api(overrides: Partial<CatalogService['apis'][string] & object> = {}) {
    return {
        apiId: 'zowe.apiml.gateway',
        gatewayUrl: 'gateway/api/v1',
        version: '1.0.0',
        swaggerUrl: null,
        graphqlUrl: null,
        documentationUrl: null,
        codeSnippet: [],
        defaultApi: true,
        ...overrides,
    };
}

function service(overrides: Partial<CatalogService> = {}): CatalogService {
    return {
        serviceId: 'gateway',
        title: 'API Gateway',
        description: '',
        tileDescription: '',
        status: 'UP',
        secured: true,
        baseUrl: 'https://host:10010/gateway',
        homePageUrl: '',
        basePath: '/gateway/api/v1',
        apiDoc: '{}',
        defaultApiVersion: 'v1',
        apiDocErrorMessage: null,
        apiVersions: ['v1'],
        sso: false,
        ssoAllInstances: false,
        apis: { v1: api() },
        instances: [],
        ...overrides,
    };
}

const TILES: CatalogContainer[] = [
    {
        id: 'apiml',
        title: 'API ML',
        description: '',
        version: '1.0.0',
        status: 'UP',
        sso: false,
        hideServiceInfo: false,
        totalServices: null,
        activeServices: null,
        customStyleConfig: null,
        services: [],
    },
];

describe('Service API documentation panel', () => {
    it('renders the single API version label and the Swagger area with the default version', () => {
        render(<ServiceDocsPanel service={service()} tiles={TILES} />);

        expect(screen.getByRole('heading', { name: 'Swagger' })).toBeInTheDocument();
        expect(screen.getByText('Service ID and Version:')).toBeInTheDocument();
        expect(screen.getByTestId('single-api-version')).toHaveTextContent('v1');
        expect(screen.queryByTestId('version-menu')).not.toBeInTheDocument();

        const swagger = screen.getByTestId('swagger-area');
        expect(swagger).toHaveAttribute('data-service', 'gateway');
        expect(swagger).toHaveAttribute('data-tiles', '1');
        expect(swagger).toHaveAttribute('data-version', 'null');
    });

    it('switches the Swagger area to the selected API version', () => {
        render(<ServiceDocsPanel service={service({ apiVersions: ['v1', 'v2'] })} tiles={TILES} />);

        expect(screen.getByTestId('swagger-area')).toHaveAttribute('data-version', 'null');
        expect(screen.getByTestId('version-menu')).toBeInTheDocument();

        fireEvent.mouseDown(screen.getAllByRole('button')[0]);
        fireEvent.click(within(screen.getByRole('listbox')).getByText('v2'));

        expect(screen.getByTestId('swagger-area')).toHaveAttribute('data-version', 'v2');
    });

    it('opens the comparison dialog with the previously shown version and restores Swagger on close', () => {
        render(<ServiceDocsPanel service={service({ apiVersions: ['v1', 'v2'] })} tiles={TILES} />);

        expect(screen.queryByTestId('diff-dialog')).not.toBeInTheDocument();
        fireEvent.click(screen.getByTestId('diff-button'));

        const dialog = screen.getByTestId('diff-dialog');
        expect(dialog).toHaveAttribute('data-service', 'gateway');
        expect(dialog).toHaveAttribute('data-versions', 'v1,v2');
        expect(dialog).toHaveAttribute('data-selected', 'v1');
        expect(dialog).toHaveAttribute('data-open', 'true');
        expect(screen.queryByTestId('swagger-area')).not.toBeInTheDocument();
    });

    it('renders the GraphQL editor when an API advertises a GraphQL endpoint', () => {
        const graphql = service({
            serviceId: 'graphql',
            apis: { default: api({ graphqlUrl: 'graphql' }) },
        });
        render(<ServiceDocsPanel service={graphql} tiles={TILES} />);

        expect(screen.getByRole('heading', { name: 'GraphQL' })).toBeInTheDocument();
        expect(screen.getByTestId('graphql-area')).toHaveAttribute('data-url', 'graphql');
        expect(screen.queryByTestId('swagger-area')).not.toBeInTheDocument();
        expect(screen.queryByTestId('diff-button')).not.toBeInTheDocument();
    });

    it('shows no version controls when the service advertises no API version', () => {
        render(<ServiceDocsPanel service={service({ apiVersions: [], defaultApiVersion: null })} tiles={TILES} />);

        expect(screen.queryByText('Service ID and Version:')).not.toBeInTheDocument();
        expect(screen.queryByTestId('version-menu')).not.toBeInTheDocument();
        expect(screen.queryByTestId('diff-button')).not.toBeInTheDocument();
        expect(screen.getByTestId('swagger-area')).toBeInTheDocument();
    });
});
