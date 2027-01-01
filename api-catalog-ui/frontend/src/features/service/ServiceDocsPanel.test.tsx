/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router';
import '@testing-library/jest-dom';
import type { CatalogContainer, CatalogService } from '../../api/catalog';
import { useSession } from '../auth/session';
import ServiceDocsPanel from './ServiceDocsPanel';

jest.mock('../auth/session', () => ({ useSession: jest.fn() }));

jest.mock('./SwaggerView', () => ({
    __esModule: true,
    default: ({
        service: viewService,
        tiles,
        apiKey,
        documentKey,
        generation,
        operationKey,
        onOperationChange,
    }: {
        service: { serviceId: string };
        tiles: unknown[];
        apiKey: string | null;
        documentKey: string | null;
        generation: number;
        operationKey?: string | null;
        onOperationChange?: (key: string | null, options?: { replace?: boolean }) => void;
    }) => (
        <div
            data-testid="swagger-view"
            data-service={viewService.serviceId}
            data-tiles={String(tiles.length)}
            data-key={String(apiKey)}
            data-document-key={String(documentKey)}
            data-generation={String(generation)}
            data-operation-key={String(operationKey ?? null)}
        >
            <button type="button" data-testid="choose-operation" onClick={() => onOperationChange?.('createWidget')}>
                choose
            </button>
            <button
                type="button"
                data-testid="clear-operation"
                onClick={() => onOperationChange?.(null, { replace: true })}
            >
                clear
            </button>
        </div>
    ),
}));

jest.mock('../graphql/GraphQLView', () => ({
    __esModule: true,
    default: ({ graphqlUrl }: { graphqlUrl: string }) => <div data-testid="graphql-area" data-url={graphqlUrl} />,
}));

function api(overrides: Partial<CatalogService['apis'][string] & object> = {}) {
    return {
        apiId: 'zowe.apiml.rest',
        gatewayUrl: 'api/v1',
        version: '1.0.0',
        swaggerUrl: null,
        graphqlUrl: null,
        documentationUrl: null,
        codeSnippet: [],
        defaultApi: false,
        ...overrides,
    };
}

const V1 = 'zowe.apiml.rest v1.0.0';
const V2 = 'zowe.apiml.rest v2.0.0';
const V3 = 'zowe.apiml.ws v1.0.0';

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
        defaultApiVersion: V1,
        apiDocErrorMessage: null,
        apiVersions: [V1, V2],
        sso: false,
        ssoAllInstances: false,
        apis: {
            [V1]: api({ defaultApi: true }),
            [V2]: api({ version: '2.0.0' }),
        },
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

function LocationProbe() {
    const location = useLocation();
    return (
        <>
            <div data-testid="location">{`${location.pathname}${location.search}`}</div>
            <div data-testid="location-state">{JSON.stringify(location.state ?? null)}</div>
        </>
    );
}

function renderPanel(panelService: CatalogService, entry = '/service/gateway') {
    return render(
        <MemoryRouter initialEntries={[entry]}>
            <Routes>
                <Route path="/service/:serviceId" element={<ServiceDocsPanel service={panelService} tiles={TILES} />} />
                <Route path="/service/:serviceId/compare" element={<div data-testid="compare-route" />} />
            </Routes>
            <LocationProbe />
        </MemoryRouter>
    );
}

const sessionMock = useSession as jest.Mock;

describe('Service API documentation panel', () => {
    beforeEach(() => {
        sessionMock.mockReset();
        sessionMock.mockReturnValue({
            generation: 5,
            markSessionExpired: jest.fn(),
            status: 'authenticated',
        });
    });

    it('shows the single API version without a selector and renders Swagger lazily after the fallback', async () => {
        renderPanel(service({ apiVersions: [V1], defaultApiVersion: V1, apis: { [V1]: api({ defaultApi: true }) } }));

        expect(screen.getByRole('heading', { name: 'Swagger' })).toBeInTheDocument();
        expect(screen.getByText('Service ID and Version:')).toBeInTheDocument();
        expect(screen.getByTestId('single-api-version')).toHaveTextContent(V1);
        expect(screen.queryByTestId('version-menu')).not.toBeInTheDocument();
        expect(screen.queryByTestId('diff-button')).not.toBeInTheDocument();
        expect(screen.getByTestId('swagger-pending')).toBeInTheDocument();

        const swagger = await screen.findByTestId('swagger-view');
        expect(swagger).toHaveAttribute('data-service', 'gateway');
        expect(swagger).toHaveAttribute('data-tiles', '1');
        expect(swagger).toHaveAttribute('data-key', V1);
        expect(swagger).toHaveAttribute('data-document-key', 'null');
        expect(swagger).toHaveAttribute('data-generation', '5');
    });

    it('keeps the tool name and the version controls in one docs header row', async () => {
        renderPanel(service({ apiVersions: [V1], defaultApiVersion: V1, apis: { [V1]: api({ defaultApi: true }) } }));

        const header = screen.getByRole('heading', { name: 'Swagger' }).parentElement as HTMLElement;
        expect(header).toHaveClass('service-docs-header');
        expect(header).toContainElement(screen.getByText('Service ID and Version:'));
        expect(header).toContainElement(screen.getByTestId('single-api-version'));
        // The note about Try it out credentials stays visible below the header, outside of it.
        expect(header).not.toContainElement(screen.getByTestId('swagger-credentials-note'));
        await screen.findByTestId('swagger-view');
    });

    it('switches the selected version through the URL and requests the real API key document', async () => {
        renderPanel(service());

        expect((screen.getByTestId('version-menu') as HTMLSelectElement).value).toEqual(V1);
        expect(screen.getByTestId('swagger-view')).toHaveAttribute('data-document-key', 'null');

        fireEvent.change(screen.getByTestId('version-menu'), { target: { value: V2 } });

        expect(screen.getByTestId('location')).toHaveTextContent(`/service/gateway?version=${encodeURIComponent(V2)}`);
        const selected = await screen.findByTestId('swagger-view');
        expect(selected).toHaveAttribute('data-key', V2);
        expect(selected).toHaveAttribute('data-document-key', V2);

        fireEvent.change(screen.getByTestId('version-menu'), { target: { value: V1 } });
        expect(screen.getByTestId('location')).toHaveTextContent('/service/gateway');
        expect(await screen.findByTestId('swagger-view')).toHaveAttribute('data-document-key', 'null');
    });

    it('keeps a valid version query value selected on load', () => {
        renderPanel(service(), `/service/gateway?version=${encodeURIComponent(V2)}`);

        expect((screen.getByTestId('version-menu') as HTMLSelectElement).value).toEqual(V2);
        expect(screen.getByTestId('swagger-view')).toHaveAttribute('data-key', V2);
        expect(screen.getByTestId('swagger-view')).toHaveAttribute('data-document-key', V2);
        expect(screen.getByTestId('location')).toHaveTextContent(`/service/gateway?version=${encodeURIComponent(V2)}`);
    });

    it('falls back to the default and normalizes the URL when the version query value is unknown', async () => {
        renderPanel(service(), '/service/gateway?version=missing%20v9');

        expect((screen.getByTestId('version-menu') as HTMLSelectElement).value).toEqual(V1);
        expect(screen.getByTestId('swagger-view')).toHaveAttribute('data-document-key', 'null');
        await waitFor(() => expect(screen.getByTestId('location')).toHaveTextContent('/service/gateway'));
        expect(screen.getByTestId('location')).not.toHaveTextContent('version=');
    });

    it('keeps the selected operation in the URL together with the selected API version', async () => {
        renderPanel(
            service(),
            `/service/gateway?version=${encodeURIComponent(V2)}&op=${encodeURIComponent('listWidgets')}`
        );

        const swagger = await screen.findByTestId('swagger-view');
        expect(swagger).toHaveAttribute('data-key', V2);
        expect(swagger).toHaveAttribute('data-operation-key', 'listWidgets');

        fireEvent.click(screen.getByTestId('choose-operation'));
        expect(screen.getByTestId('swagger-view')).toHaveAttribute('data-operation-key', 'createWidget');
        expect(screen.getByTestId('location')).toHaveTextContent(
            `/service/gateway?version=${encodeURIComponent(V2)}&op=createWidget`
        );

        fireEvent.click(screen.getByTestId('clear-operation'));
        expect(screen.getByTestId('location')).toHaveTextContent(`/service/gateway?version=${encodeURIComponent(V2)}`);
    });

    it('reads an operation key with spaces and braces back from the URL unchanged', async () => {
        const key = 'DELETE /widgets/{widgetId}';
        renderPanel(service(), `/service/gateway?op=${encodeURIComponent(key)}`);

        const swagger = await screen.findByTestId('swagger-view');
        expect(swagger).toHaveAttribute('data-operation-key', key);
        expect(screen.getByTestId('location')).toHaveTextContent(`/service/gateway?op=${encodeURIComponent(key)}`);
    });

    it('normalizes an unknown version without dropping the selected operation', async () => {
        renderPanel(service(), '/service/gateway?version=missing%20v9&op=createWidget');

        await waitFor(() =>
            expect(screen.getByTestId('location')).toHaveTextContent('/service/gateway?op=createWidget')
        );
        expect(screen.getByTestId('location')).not.toHaveTextContent('version=');
        expect(screen.getByTestId('swagger-view')).toHaveAttribute('data-operation-key', 'createWidget');
    });

    it('opens the comparison route for the default pair and remembers the prior explicit selection', async () => {
        renderPanel(service({ apiVersions: [V1, V2, V3] }), `/service/gateway?version=${encodeURIComponent(V2)}`);

        fireEvent.click(screen.getByTestId('diff-button'));

        const location = screen.getByTestId('location');
        expect(location).toHaveTextContent(
            `/service/gateway/compare?from=${encodeURIComponent(V2)}&to=${encodeURIComponent(V3)}`
        );
        expect(screen.getByTestId('location-state')).toHaveTextContent(JSON.stringify({ returnVersion: V2 }));
    });

    it('remembers that no explicit version was selected when comparing the default document', () => {
        renderPanel(service());

        fireEvent.click(screen.getByTestId('diff-button'));

        expect(screen.getByTestId('location')).toHaveTextContent(
            `/service/gateway/compare?from=${encodeURIComponent(V1)}&to=${encodeURIComponent(V2)}`
        );
        expect(screen.getByTestId('location-state')).toHaveTextContent(JSON.stringify({ returnVersion: null }));
    });

    it('explains that Try it out uses separate endpoint credentials from the Catalog session', async () => {
        renderPanel(service());
        await screen.findByTestId('swagger-view');

        const note = screen.getByTestId('swagger-credentials-note');
        expect(note).toHaveTextContent('separate from your API Catalog session');
        expect(note).toHaveTextContent('a 401 from Try it out does not sign you out of the Catalog');
    });

    it('shows the GraphQL editor instead of Swagger and offers no version controls for it', async () => {
        const graphql = service({
            serviceId: 'graphql',
            apis: { default: api({ graphqlUrl: 'graphql' }), [V1]: api({ graphqlUrl: 'graphql' }) },
        });
        renderPanel(graphql, '/service/graphql');

        expect(screen.getByRole('heading', { name: 'GraphQL' })).toBeInTheDocument();
        expect(screen.getByTestId('graphql-pending')).toBeInTheDocument();
        expect(await screen.findByTestId('graphql-area')).toHaveAttribute('data-url', 'graphql');
        expect(screen.queryByTestId('graphql-pending')).not.toBeInTheDocument();
        expect(screen.queryByTestId('swagger-view')).not.toBeInTheDocument();
        expect(screen.queryByTestId('version-menu')).not.toBeInTheDocument();
        expect(screen.queryByTestId('diff-button')).not.toBeInTheDocument();
        expect(screen.queryByTestId('swagger-credentials-note')).not.toBeInTheDocument();
    });

    it('shows no version controls when the service advertises no API version', async () => {
        renderPanel(service({ apiVersions: [], defaultApiVersion: null, apis: { default: api() } }));

        expect(screen.queryByText('Service ID and Version:')).not.toBeInTheDocument();
        expect(screen.queryByTestId('version-menu')).not.toBeInTheDocument();
        expect(screen.queryByTestId('diff-button')).not.toBeInTheDocument();
        const swagger = await screen.findByTestId('swagger-view');
        expect(swagger).toHaveAttribute('data-key', 'null');
        expect(swagger).toHaveAttribute('data-document-key', 'null');
    });
});
