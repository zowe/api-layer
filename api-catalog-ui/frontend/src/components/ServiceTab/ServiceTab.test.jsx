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
import {renderWithProviders} from "../../helpers/test-utils";
import '@testing-library/jest-dom';
import userEvent from "@testing-library/user-event";
import ServiceVersionDiffContainer from '../ServiceVersionDiff/ServiceVersionDiffContainer';
import GraphQLUIApiml from '../GraphQL/GraphQLUIApiml'
import McpPanel from '../Mcp/McpPanel';
import SwaggerContainer from '../Swagger/SwaggerContainer';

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
    default: jest.fn(() => null),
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
            <ServiceTab
                service={service}
            />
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
            <ServiceTab
                service={service}
            />
        );
        await userEvent.click(screen.getByText('org.zowe v1'))
        await userEvent.click(screen.getByText('org.zowe v2'))
        screen.getByText('org.zowe v2');

    });


    it('should display information that service is not running if service down', () => {
        renderWithProviders(
            <ServiceTab
                service={serviceDown}
            />
        );
        screen.getByTitle('API Homepage navigation is disabled as the service is not running')
    });

    it('should display graphql when service provides graphql url', () => {
        renderWithProviders(
            <ServiceTab
                service={serviceGraphql}
            />
        );
        expect(GraphQLUIApiml).toHaveBeenCalled();
    });


    it('should call handleDialogOpen on button click', async () => {
        renderWithProviders(
            <ServiceTab
                service={service}
            />
        );
        await userEvent.click(screen.getByTestId('diff-button'));
        expect(ServiceVersionDiffContainer).toHaveBeenCalled()
    });

    it('should show the MCP panel for an MCP-enabled service without a swaggerUrl', () => {
        renderWithProviders(<ServiceTab service={serviceMcp} />);

        expect(McpPanel).toHaveBeenCalled();
        expect(McpPanel.mock.calls[0][0]).toEqual(expect.objectContaining({ service: serviceMcp }));
        screen.getByTestId('mcp-panel-mock');
        expect(GraphQLUIApiml).not.toHaveBeenCalled();
        expect(SwaggerContainer).not.toHaveBeenCalled();
        expect(screen.queryByTestId('swagger-panel-tab')).not.toBeInTheDocument();
    });

    it('should keep the Swagger panel reachable when the MCP service also has a swaggerUrl', async () => {
        renderWithProviders(<ServiceTab service={serviceMcpWithSwagger} />);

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
        renderWithProviders(<ServiceTab service={serviceNotMcp} />);

        expect(SwaggerContainer).toHaveBeenCalled();
        expect(McpPanel).not.toHaveBeenCalled();
        expect(GraphQLUIApiml).not.toHaveBeenCalled();
    });

    it('should keep rendering GraphQL for a GraphQL service (regression)', () => {
        renderWithProviders(<ServiceTab service={serviceGraphql} />);

        expect(GraphQLUIApiml).toHaveBeenCalled();
        expect(McpPanel).not.toHaveBeenCalled();
        expect(SwaggerContainer).not.toHaveBeenCalled();
    });

});
