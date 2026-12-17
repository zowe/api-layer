/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import {fireEvent, screen} from '@testing-library/react';
import {render} from '@testing-library/react'
import Tile from './Tile';
import '@testing-library/jest-dom';

const match = {
    params: {
        serviceID: 'apicatalog',
    },
};

const sampleTile = {
    version: '1.0.0',
    id: 'apicatalog',
    title: 'API Mediation Layer API',
    status: 'UP',
    description: 'lkajsdlkjaldskj',
    services: [
        {
            serviceId: 'apicatalog',
            title: 'API Catalog',
            description:
                'API ML Microservice to locate and display API documentation for API ML discovered microservices',
            status: 'UP',
            secured: false,
            homePageUrl: '/ui/v1/apicatalog',
            sso: true,
        },
        {
            serviceId: 'gateway',
            title: 'API Gateway',
            description:
                'API Gateway to route and authenticate requests to the registered services ',
            status: 'DOWN',
            secured: false,
            homePageUrl: 'gateway/api/v1',
            sso: false,
        },
    ],
    totalServices: 1,
    activeServices: 1,
    lastUpdatedTimestamp: '2018-08-22T08:32:03.110+0000',
    createdTimestamp: '2018-08-22T08:31:22.948+0000',
    sso: true,
};

const mockNavigate = jest.fn();
jest.mock('react-router', () => {
    return {
        __esModule: true,
        ...jest.requireActual('react-router'),
        useNavigate: () => mockNavigate,
    };
});
describe('>>> Tile component tests', () => {

    it('should display status ', () => {
        const {container} = render(<Tile tile={sampleTile} service={sampleTile.services[0]}/>);
        screen.getByTestId('success-icon')
        screen.getByText('The service is running');
    });

    it('method getTileStatusText() should return correct values', () => {
        render(<Tile tile={sampleTile} service={sampleTile.services[1]}/>);
        screen.debug();
        screen.getByTestId('danger-icon')
        screen.getByText('The service is not running');
    });

    it('should handle tile click', () => {
        render(
            <Tile
                fetchNewService={jest.fn()}
                service={sampleTile.services[0]}
            />
        );
        fireEvent.click(screen.getByTestId('tile'))
        expect(mockNavigate).toHaveBeenCalled();
    });

    it('should show sso if it is set', () => {
        render(<Tile tile={sampleTile} service={sampleTile.services[0]}/>);
        screen.getByText('(SSO)');
    });

    it('should carry what was searched for into the service page when its endpoints answered', () => {
        // A service found by one of its endpoints opens filtered to the ones that answered: opening it at the
        // top of a document of two hundred operations loses what the search had just found.
        mockNavigate.mockClear();
        render(
            <Tile
                fetchNewService={jest.fn()}
                service={sampleTile.services[0]}
                searchCriteria="certificates"
                matchingOperations={[{ path: '/api/v1/certificates', method: 'post', summary: 'Uploads a certificate' }]}
            />
        );

        fireEvent.click(screen.getByTestId('tile'));

        expect(mockNavigate).toHaveBeenCalledWith('/service/apicatalog?q=certificates');
    });

    it('should open the whole document when the service answered for its name alone', () => {
        // The words name the service and need not be in any of its operations; filtering on them would hide
        // every operation the document has.
        mockNavigate.mockClear();
        render(
            <Tile
                fetchNewService={jest.fn()}
                service={sampleTile.services[0]}
                searchCriteria="catalog"
                matchingOperations={[]}
            />
        );

        fireEvent.click(screen.getByTestId('tile'));

        expect(mockNavigate).toHaveBeenCalledWith('/service/apicatalog');
    });

    it('should link to the service alone when nothing was searched for', () => {
        mockNavigate.mockClear();
        render(<Tile fetchNewService={jest.fn()} service={sampleTile.services[0]} searchCriteria="" />);

        fireEvent.click(screen.getByTestId('tile'));

        expect(mockNavigate).toHaveBeenCalledWith('/service/apicatalog');
    });


    it('should say which operations answered the search', () => {
        // A search for a path or for what an operation does is answered by the Catalog, out of documents the
        // browser does not hold: without this the tile of a service whose title has nothing to do with what was
        // typed looks like a mistake.
        render(
            <Tile
                fetchNewService={jest.fn()}
                service={sampleTile.services[0]}
                searchCriteria="certificate"
                matchingOperations={[
                    { path: '/metadata', method: 'get', summary: 'Lists metadata' },
                    { path: '/api/v1/certificates', method: 'post', summary: 'Uploads a certificate' },
                ]}
            />
        );

        screen.getByTestId('tile-matches');
        screen.getByText('POST');
        screen.getByText('/api/v1/certificates');
        screen.getByText('Uploads a certificate');
        screen.getByText('+1 more endpoint');
        expect(screen.queryByText('/metadata')).toBeNull();
    });

    it('should show nothing of the sort when the service answered for itself', () => {
        render(
            <Tile fetchNewService={jest.fn()} service={sampleTile.services[0]} matchingOperations={[]} />
        );

        expect(screen.queryByTestId('tile-matches')).toBeNull();
    });

    it('should show the MCP chip for an MCP-enabled service', () => {
        const mcpService = {
            ...sampleTile.services[0],
            serviceId: 'mcpservice',
            title: 'MCP Service',
            mcp: { enabled: true, path: '/mcpservice/api/v1/mcp' },
        };
        render(<Tile tile={sampleTile} service={mcpService} />);
        expect(screen.getByTestId('mcp-chip')).toHaveTextContent('MCP');
    });

    it('should not show the MCP chip when mcp is disabled', () => {
        const nonMcpService = {
            ...sampleTile.services[0],
            serviceId: 'plainrest',
            title: 'Plain REST Service',
            mcp: { enabled: false, path: null },
        };
        render(<Tile tile={sampleTile} service={nonMcpService} />);
        expect(screen.queryByTestId('mcp-chip')).not.toBeInTheDocument();
        expect(screen.queryByText('MCP')).not.toBeInTheDocument();
    });

    it('should not show the MCP chip when the service has no mcp field (regression)', () => {
        render(<Tile tile={sampleTile} service={sampleTile.services[0]} />);
        expect(screen.queryByTestId('mcp-chip')).not.toBeInTheDocument();
    });
});
