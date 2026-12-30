/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import {screen} from '@testing-library/react';
import ServiceTab from './ServiceTab';
import { MemoryRouter, useSearchParams } from 'react-router';
import {renderWithProviders} from "../../helpers/test-utils";
import '@testing-library/jest-dom';
import userEvent from "@testing-library/user-event";
import ServiceVersionDiffContainer from '../ServiceVersionDiff/ServiceVersionDiffContainer';
import SwaggerContainer from '../Swagger/SwaggerContainer';
import GraphQLUIApiml from '../GraphQL/GraphQLUIApiml'
import McpPanel from '../Mcp/McpPanel';

const service = {
    serviceId: 'gateway',
    title: 'API Gateway',
    description:
        'API Gateway service to route requests to services registered in the API Mediation Layer and provides an API for mainframe security.',
    status: 'UP',
    baseUrl: 'https://localhost:6000',
    homePageUrl: 'https://localhost:10010/',
    basePath: '/gateway/api/v1',
    apiDoc: null,
    apiVersions: ['org.zowe v1', 'org.zowe v2'],
    defaultApiVersion: ['org.zowe v1'],
    ssoAllInstances: true,
    apis: {
        'org.zowe v1': {gatewayUrl: 'api/v1'},
        'org.zowe v2': {gatewayUrl: 'api/v2'}
    },
    instances: ["localhost:gateway:10010"]
};

const serviceDown = {
    serviceId: 'gateway',
    title: 'API Gateway',
    description:
        'API Gateway service to route requests to services registered in the API Mediation Layer and provides an API for mainframe security.',
    status: 'DOWN',
    baseUrl: 'https://localhost:6000',
    homePageUrl: 'https://localhost:10010/',
    basePath: '/gateway/api/v1',
    apiDoc: null,
    apiVersions: ['org.zowe v1', 'org.zowe v2'],
    defaultApiVersion: ['org.zowe v1'],
    ssoAllInstances: true,
    apis: {'org.zowe v1': {gatewayUrl: 'api/v1'}},
};
const serviceGraphql = {
    serviceId: 'graphqlservice',
    title: 'Graphql API',
    description:
        'Graphql API demo.',
    status: 'UP',
    baseUrl: 'https://localhost:6000',
    homePageUrl: 'https://localhost:10010/',
    basePath: '/gateway/api/v1',
    apiDoc: null,
    apiVersions: ['org.zowe v1', 'org.zowe v2'],
    defaultApiVersion: ['org.zowe v1'],
    ssoAllInstances: true,
    apis: {'org.zowe v1': {graphqlUrl: 'api/v1'}},
};

const serviceMcp = {
    serviceId: 'mcpservice',
    title: 'MCP Service',
    description: 'MCP enabled service',
    status: 'UP',
    baseUrl: 'https://localhost:6000',
    homePageUrl: 'https://localhost:10010/',
    basePath: '/mcpservice/api/v1',
    apiDoc: null,
    apiVersions: null,
    defaultApiVersion: null,
    ssoAllInstances: true,
    apis: {
        'org.zowe v1': { gatewayUrl: 'api/v1', swaggerUrl: null },
    },
    instances: ['localhost:gateway:10010'],
    mcp: { enabled: true, path: '/mcpservice/api/v1/mcp' },
};

const serviceMcpWithSwagger = {
    ...serviceMcp,
    serviceId: 'mcpservice2',
    title: 'MCP Service With Swagger',
    basePath: '/mcpservice2/api/v1',
    apiVersions: ['org.zowe v1'],
    defaultApiVersion: 'org.zowe v1',
    apis: {
        'org.zowe v1': { gatewayUrl: 'api/v1', swaggerUrl: 'https://localhost:10012/v3/api-docs' },
    },
    mcp: { enabled: true, path: '/mcpservice2/api/v1/mcp' },
};

const serviceNotMcp = {
    ...service,
    serviceId: 'plainrest',
    mcp: { enabled: false, path: null },
};

const mockNavigate = jest.fn();
jest.mock('react-router', () => {
    return {
        __esModule: true,
        ...jest.requireActual('react-router'),
        useNavigate: () => mockNavigate,
    };
});

jest.mock("../Swagger/SwaggerContainer", () => ({
    __esModule: true,
    default: jest.fn(() => null),
}));

jest.mock("../ServiceVersionDiff/ServiceVersionDiffContainer", () => ({
    __esModule: true,
    default: jest.fn(({ handleDialog }) => <button onClick={handleDialog}>Close comparison</button>),
}));
jest.mock("../GraphQL/GraphQLUIApiml", () => ({
    __esModule: true,
    default: jest.fn(() => null),
}));
jest.mock("../Mcp/McpPanel", () => ({
    __esModule: true,
    default: jest.fn(() => <div data-testid="mcp-panel-mock" />),
}));
describe('>>> ServiceTab component tests', () => {
    beforeEach(() => {
        jest.clearAllMocks();
    });

    it('should display service tab information', () => {

        renderWithProviders(
            <MemoryRouter><ServiceTab
                service={service}
            /></MemoryRouter>
        );
        const link = screen.getByTestId('link')

        expect(link).toHaveAttribute('href', 'https://localhost:10010/')
        screen.getByText('API Gateway');
        screen.getByTestId('sso')
        screen.getByTestId('service-id')
        screen.getByTestId('base-path')
    });

    it('should change selected version when clicking v2 api version', async () => {
        renderWithProviders(
            <MemoryRouter><ServiceTab
                service={service}
            /></MemoryRouter>
        );
        await userEvent.click(screen.getByText('org.zowe v1'))
        await userEvent.click(screen.getByText('org.zowe v2'))
        screen.getByText('org.zowe v2');

    });


    it('should display information that service is not running if service down', () => {
        renderWithProviders(
            <MemoryRouter><ServiceTab
                service={serviceDown}
            /></MemoryRouter>
        );
        screen.getByTitle('API Homepage navigation is disabled as the service is not running')
    });

    it('should display graphql when service provides graphql url', () => {
        renderWithProviders(
            <MemoryRouter><ServiceTab
                service={serviceGraphql}
            /></MemoryRouter>
        );
        expect(GraphQLUIApiml).toHaveBeenCalled();
    });


    it('should call handleDialogOpen on button click', async () => {
        renderWithProviders(
            <MemoryRouter><ServiceTab
                service={service}
            /></MemoryRouter>
        );
        await userEvent.click(screen.getByTestId('diff-button'));
        expect(ServiceVersionDiffContainer).toHaveBeenCalled()
    });

    const renderWithOperations = (operations) =>
        renderWithProviders(
            <MemoryRouter><ServiceTab
                service={{...service, apiDoc: JSON.stringify({paths: {'/auth/login': operations}})}}
            /></MemoryRouter>
        );

    it('should warn how many operations of the API version are deprecated', () => {
        renderWithOperations({post: {deprecated: true}, get: {}});

        const warning = screen.getByRole('status');
        expect(warning.tagName).toBe('OUTPUT');
        expect(warning).toHaveTextContent('1 of 2 operation is deprecated in this API version.');
    });

    it('should point to the service documentation when the whole API version is deprecated', () => {
        renderWithOperations({post: {deprecated: true}, get: {deprecated: true}});

        expect(screen.getByTestId('deprecation-warning')).toHaveTextContent(
            'All 2 operations are deprecated in this API version. Check the documentation of the service for a replacement.'
        );
    });

    it('should not warn when no operation is deprecated', () => {
        renderWithOperations({post: {}, get: {}});

        expect(screen.queryByTestId('deprecation-warning')).not.toBeInTheDocument();
    });

    it('should not warn when the API document does not describe the version on screen', async () => {
        renderWithOperations({post: {deprecated: true}, get: {}});
        expect(screen.getByTestId('deprecation-warning')).toBeInTheDocument();

        await userEvent.click(screen.getByTestId('diff-button'));

        expect(screen.queryByTestId('deprecation-warning')).not.toBeInTheDocument();
    });


    it('should open the version named in the address bar', () => {
        renderWithProviders(
            <MemoryRouter initialEntries={['/service/service?version=org.zowe v2']}>
                <ServiceTab service={service} />
            </MemoryRouter>
        );

        // Shared as a link, the page opens on the version the link names rather than on the
        // default one: the selector shows it, which getByText alone would not tell apart from the
        // same text sitting in the menu.
        expect(screen.getByTestId('version-menu')).toHaveTextContent('org.zowe v2');
    });

    it('shows a single registered version while waiting for the service details', () => {
        const version = 'zowe.apiml.discoverableclient v1.0.0';
        const summary = {
            ...service,
            apiVersions: null,
            defaultApiVersion: 'v1',
            apis: { [version]: { apiId: 'zowe.apiml.discoverableclient' }, default: null },
        };
        const renderService = (data) => (
            <MemoryRouter><ServiceTab service={data} /></MemoryRouter>
        );
        const { rerender } = renderWithProviders(renderService(summary));
        const versionLabel = screen.getByText(version);
        expect(versionLabel).toBeVisible();

        rerender(renderService({ ...summary, apiVersions: [version], defaultApiVersion: version }));
        expect(screen.getByText(version)).toBe(versionLabel);
    });

    it('should put the version on screen in the address bar', async () => {
        function AddressBar() {
            const [parameters] = useSearchParams();
            return <span data-testid="address-version">{parameters.get('version') ?? ''}</span>;
        }

        renderWithProviders(
            <MemoryRouter initialEntries={['/service/service']}>
                <ServiceTab service={service} />
                <AddressBar />
            </MemoryRouter>
        );
        expect(screen.getByTestId('address-version')).toHaveTextContent('');

        await userEvent.click(screen.getByText('org.zowe v1'));
        await userEvent.click(screen.getByText('org.zowe v2'));

        expect(screen.getByTestId('address-version')).toHaveTextContent('org.zowe v2');
    });

    it('falls back to the default documentation for an unknown URL version', () => {
        SwaggerContainer.mockClear();
        renderWithProviders(
            <MemoryRouter initialEntries={['/service/service?version=diff']}>
                <ServiceTab service={{ ...service, defaultApiVersion: 'org.zowe v1' }} />
            </MemoryRouter>
        );

        expect(screen.getByTestId('version-menu')).toHaveTextContent('org.zowe v1');
        expect(SwaggerContainer.mock.lastCall[0].selectedVersion).toBeNull();
        expect(screen.queryByRole('button', { name: 'Close comparison' })).not.toBeInTheDocument();
    });

    it('keeps the selected URL version when the comparison closes', async () => {
        function ShowAddress() {
            const [parameters] = useSearchParams();
            return <output>{parameters.get('version')}</output>;
        }

        renderWithProviders(
            <MemoryRouter initialEntries={['/service/service?version=org.zowe v2']}>
                <ServiceTab service={service} />
                <ShowAddress />
            </MemoryRouter>
        );

        await userEvent.click(screen.getByTestId('diff-button'));
        expect(ServiceVersionDiffContainer.mock.lastCall[0].selectedVersion).toBe('org.zowe v2');
        await userEvent.click(screen.getByRole('button', { name: 'Close comparison' }));

        expect(screen.getByTestId('version-menu')).toHaveTextContent('org.zowe v2');
        expect(screen.getByRole('status')).toHaveTextContent('org.zowe v2');
        expect(SwaggerContainer.mock.lastCall[0].selectedVersion).toBe('org.zowe v2');
    });

    it('should show the MCP panel for an MCP-enabled service without a swaggerUrl', () => {
        renderWithProviders(<MemoryRouter><ServiceTab service={serviceMcp} /></MemoryRouter>);

        expect(McpPanel).toHaveBeenCalled();
        expect(McpPanel.mock.calls[0][0]).toEqual(expect.objectContaining({ service: serviceMcp }));
        screen.getByTestId('mcp-panel-mock');
        expect(GraphQLUIApiml).not.toHaveBeenCalled();
        expect(SwaggerContainer).not.toHaveBeenCalled();
        expect(screen.queryByTestId('swagger-panel-tab')).not.toBeInTheDocument();
    });

    it('should keep the Swagger panel reachable when the MCP service also has a swaggerUrl', async () => {
        renderWithProviders(<MemoryRouter><ServiceTab service={serviceMcpWithSwagger} /></MemoryRouter>);

        screen.getByTestId('mcp-panel-mock');
        expect(SwaggerContainer).not.toHaveBeenCalled();

        await userEvent.click(screen.getByTestId('swagger-panel-tab'));

        expect(SwaggerContainer).toHaveBeenCalled();
        expect(screen.queryByTestId('mcp-panel-mock')).not.toBeInTheDocument();

        await userEvent.click(screen.getByTestId('mcp-panel-tab'));

        screen.getByTestId('mcp-panel-mock');
        expect(screen.queryByTestId('swagger-panel-tab')).toBeInTheDocument();
    });

    it('should keep rendering the Swagger panel for a plain Swagger service (regression)', () => {
        renderWithProviders(<MemoryRouter><ServiceTab service={serviceNotMcp} /></MemoryRouter>);

        expect(SwaggerContainer).toHaveBeenCalled();
        expect(McpPanel).not.toHaveBeenCalled();
        expect(GraphQLUIApiml).not.toHaveBeenCalled();
    });

    it('should keep rendering GraphQL for a GraphQL service (regression)', () => {
        renderWithProviders(<MemoryRouter><ServiceTab service={serviceGraphql} /></MemoryRouter>);

        expect(GraphQLUIApiml).toHaveBeenCalled();
        expect(McpPanel).not.toHaveBeenCalled();
        expect(SwaggerContainer).not.toHaveBeenCalled();
    });

});
