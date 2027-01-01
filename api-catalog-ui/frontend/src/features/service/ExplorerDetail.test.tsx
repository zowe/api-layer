/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import type { CatalogContainer, CatalogService } from '../../api/catalog';
import { renderWithQueryClient } from '../../app/test-utils';
import SwaggerView from './SwaggerView';
import zaasRaw from './explorer/__fixtures__/zaas-api-doc.json';
import apicatalogRaw from '../../../mocked-backend/assets/apidoc/apicatalog.json';

/** OpenAPI 3 fixture: a copy of `zaas-service/src/main/resources/zaas-api-doc.json`. */
const ZAAS = zaasRaw as unknown as Record<string, unknown>;
/** Swagger 2 fixture: the API Catalog mock document served by the mock backend. */
const API_CATALOG = apicatalogRaw as unknown as Record<string, unknown>;

const KEY = 'zowe.apiml.gateway v1.0.0';

const SERVICE: CatalogService = {
    serviceId: 'gateway',
    title: 'API Gateway',
    description: '',
    tileDescription: '',
    status: 'UP',
    secured: true,
    baseUrl: 'https://host:10010/',
    homePageUrl: '',
    basePath: '/',
    apiDoc: null,
    defaultApiVersion: KEY,
    apiDocErrorMessage: null,
    apiVersions: [KEY],
    sso: false,
    ssoAllInstances: false,
    apis: {
        [KEY]: {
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
};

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

function jsonResponse(body: unknown): Response {
    return {
        ok: true,
        status: 200,
        statusText: '',
        headers: { get: () => 'application/json' },
        text: () => Promise.resolve(JSON.stringify(body)),
    } as unknown as Response;
}

function renderDocument(
    document: Record<string, unknown>,
    props: Partial<{ operationKey: string | null; onOperationChange: jest.Mock }> = {}
) {
    global.fetch = jest.fn(() => Promise.resolve(jsonResponse(document))) as unknown as typeof fetch;
    return renderWithQueryClient(
        <SwaggerView service={SERVICE} tiles={TILES} apiKey={KEY} documentKey={null} generation={1} {...props} />
    );
}

async function openExplorer(document: Record<string, unknown>, operationKey?: string | null) {
    renderDocument(document, operationKey === undefined ? {} : { operationKey });
    return screen.findByTestId('explorer', {}, { timeout: 5000 });
}

function withDeprecated(operationPath: string, method: string): Record<string, unknown> {
    const paths = (ZAAS.paths ?? {}) as Record<string, Record<string, Record<string, unknown>>>;
    return {
        ...ZAAS,
        paths: {
            ...paths,
            [operationPath]: {
                ...paths[operationPath],
                [method]: { ...paths[operationPath][method], deprecated: true },
            },
        },
    };
}

describe('OpenAPI Explorer operation detail (E5)', () => {
    it('shows the heading, description, method badge and route and moves focus to the heading on selection', async () => {
        await openExplorer(ZAAS);

        const detail = screen.getByTestId('explorer-detail');
        const heading = within(detail).getByTestId('explorer-operation-heading');
        expect(heading).toHaveTextContent('Authenticate mainframe user credentials and return authentication token.');
        expect(within(detail).getByTestId('explorer-operation-description')).toHaveTextContent(
            'authenticate mainframe user credentials and return authentication token'
        );
        const route = within(detail).getByTestId('explorer-route');
        expect(route).toHaveTextContent('POST');
        expect(route).toHaveTextContent('/zaas/api/v1/auth/login');
        // The heading takes focus only when the selection moves, not on the first render.
        expect(heading).not.toHaveFocus();

        const rows = screen.getAllByTestId('explorer-operation');
        expect(rows[1]).toHaveAttribute('data-operation-id', 'validateUsingGET');
        fireEvent.click(rows[1]);

        await waitFor(() =>
            expect(screen.getByTestId('explorer-operation-heading')).toHaveTextContent(
                'Validate the authentication token and retrieve the associated user information.'
            )
        );
        expect(screen.getByTestId('explorer-operation-heading')).toHaveFocus();
    });

    it('breaks the route path after each slash without changing its text', async () => {
        await openExplorer(API_CATALOG);
        const path = screen.getByTestId('explorer-route').querySelector('.explorer-route-path');
        expect(path?.textContent).toBe('/apicatalog/api/v1/containers');
        expect(path?.querySelectorAll('wbr').length).toBe(4);
    });

    it('copies the route path and reports that it was copied', async () => {
        const writeText = jest.fn().mockResolvedValue(undefined);
        Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText } });
        await openExplorer(API_CATALOG);

        fireEvent.click(screen.getByTestId('explorer-copy-route'));

        expect(writeText).toHaveBeenCalledWith('/apicatalog/api/v1/containers');
        expect(await screen.findByTestId('explorer-copy-status')).toHaveTextContent('Copied');
        expect(screen.queryByTestId('explorer-route-fallback')).not.toBeInTheDocument();
    });

    it('falls back to selectable text when the clipboard refuses the copy', async () => {
        const writeText = jest.fn().mockRejectedValue(new Error('denied'));
        Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText } });
        await openExplorer(API_CATALOG);

        fireEvent.click(screen.getByTestId('explorer-copy-route'));

        const fallback = await screen.findByTestId('explorer-route-fallback');
        const input = within(fallback).getByTestId('explorer-route-fallback-input');
        expect(input).toHaveValue('/apicatalog/api/v1/containers');
        expect(input).toHaveFocus();
        expect(input).toHaveAttribute('readonly');
    });

    it.each([
        ['validateUsingGET', 'Cookie or bearer token'],
        ['loginUsingPOST', 'Basic authentication'],
    ])('shows the authentication requirements of %s', async (operationKey, label) => {
        await openExplorer(ZAAS, operationKey);

        const authentication = await screen.findByTestId('explorer-authentication');
        expect(authentication).toHaveTextContent(label);
    });

    it("opens Swagger UI's auth dialog from the Details button of the authentication row", async () => {
        await openExplorer(ZAAS, 'validateUsingGET');
        const details = screen.getByTestId('explorer-api-details');
        expect(details).toHaveAttribute('aria-expanded', 'false');

        fireEvent.click(await screen.findByTestId('explorer-auth-details'));

        expect(await screen.findByText('Available authorizations')).toBeInTheDocument();
        expect(details).toHaveAttribute('aria-expanded', 'true');
    });

    it('shows no authentication row when neither the operation nor the document declares security', async () => {
        await openExplorer(API_CATALOG);

        expect(await screen.findByTestId('explorer-route')).toBeInTheDocument();
        expect(screen.queryByTestId('explorer-authentication')).not.toBeInTheDocument();
        expect(screen.queryByTestId('explorer-auth-details')).not.toBeInTheDocument();
    });

    it('marks a deprecated operation and leaves the marker off the others', async () => {
        renderDocument(withDeprecated('/zaas/api/v1/auth/logout', 'post'));
        await screen.findByTestId('explorer', {}, { timeout: 5000 });

        expect(screen.queryByTestId('explorer-deprecated')).not.toBeInTheDocument();

        fireEvent.click(screen.getAllByTestId('explorer-operation')[4]);
        expect(await screen.findByTestId('explorer-deprecated')).toHaveTextContent('Deprecated');
        expect(screen.getByTestId('explorer-operation-heading')).toHaveTextContent(
            'Invalidate mainframe user session.'
        );

        fireEvent.click(screen.getAllByTestId('explorer-operation')[0]);
        await waitFor(() => expect(screen.queryByTestId('explorer-deprecated')).not.toBeInTheDocument());
    });

    it('lists the Swagger 2 parameters stacked with name, type, location, Required and description', async () => {
        await openExplorer(API_CATALOG, 'getAPIContainerByIdUsingGET');

        const parameters = await screen.findByTestId('explorer-parameters');
        const rows = within(parameters).getAllByTestId('explorer-parameter');
        expect(rows).toHaveLength(1);
        expect(rows[0]).toHaveTextContent('id');
        expect(rows[0]).toHaveTextContent('string');
        expect(rows[0]).toHaveTextContent('path');
        expect(rows[0]).toHaveTextContent('Required');
        expect(within(rows[0]).getByText('id', { selector: '.explorer-parameter-description' })).toBeInTheDocument();
    });

    it('renders the OpenAPI 3 request body fields beside the example the document declares', async () => {
        await openExplorer(ZAAS, 'GenerateTicketUsingPOST');

        const body = await screen.findByTestId('explorer-request-body');
        expect(body).toHaveTextContent(
            'Specifies the name of the application for which the passticket should be generated.'
        );
        const fields = within(body).getByTestId('explorer-body-fields');
        expect(fields).toHaveTextContent('applicationName');
        expect(fields).toHaveTextContent('string');
        expect(fields).toHaveTextContent('Required');
        const example = within(body).getByTestId('explorer-body-example');
        expect(example).toHaveTextContent('Example · application/json');
        expect(example).toHaveTextContent('ZOWEAPPL');
    });

    it('generates the request body example from the schema when the document declares none', async () => {
        await openExplorer(ZAAS, 'access-token-generate-POST');

        const example = await screen.findByTestId('explorer-body-example');
        expect(example).toHaveTextContent('"scopes"');
        expect(example).toHaveTextContent('"validity"');
        const fields = screen.getByTestId('explorer-body-fields');
        expect(fields).toHaveTextContent('validity');
        expect(fields).toHaveTextContent('scopes');
    });

    it('walks the filtered operation list with Previous and Next and reports the position', async () => {
        await openExplorer(ZAAS);

        fireEvent.change(screen.getByTestId('explorer-method-filter'), { target: { value: 'post' } });
        const filtered = screen
            .getAllByTestId('explorer-operation')
            .map((row) => row.getAttribute('data-operation-id'));
        expect(filtered).toEqual([
            'loginUsingPOST',
            'GenerateTicketUsingPOST',
            'RefreshTokenUsingPOST',
            'logoutUsingPOST',
            'access-token-generate-POST',
        ]);

        // The default selection is the first operation of the filtered list.
        expect(screen.getByTestId('explorer-operation-heading')).toHaveTextContent(
            'Authenticate mainframe user credentials and return authentication token.'
        );
        expect(screen.getByTestId('explorer-position')).toHaveTextContent('1 of 5');
        expect(screen.getByTestId('explorer-prev')).toBeDisabled();
        expect(screen.getByTestId('explorer-next')).toBeEnabled();

        // Next walks the filtered list: the operation after this one in the document is a GET.
        fireEvent.click(screen.getByTestId('explorer-next'));
        await waitFor(() =>
            expect(screen.getByTestId('explorer-operation-heading')).toHaveTextContent(
                'Generate a passticket for the user associated with a token.'
            )
        );
        expect(screen.getByTestId('explorer-position')).toHaveTextContent('2 of 5');
        expect(screen.getByTestId('explorer-prev')).toBeEnabled();

        fireEvent.click(screen.getByTestId('explorer-prev'));
        await waitFor(() => expect(screen.getByTestId('explorer-position')).toHaveTextContent('1 of 5'));

        for (let step = 0; step < 4; step += 1) {
            fireEvent.click(screen.getByTestId('explorer-next'));
        }
        await waitFor(() => expect(screen.getByTestId('explorer-position')).toHaveTextContent('5 of 5'));
        expect(screen.getByTestId('explorer-next')).toBeDisabled();
        expect(screen.getByTestId('explorer-operation-heading')).toHaveTextContent(
            'Authenticate mainframe user credentials and return personal access token.'
        );
    });

    it('tells when the selected operation is outside the current filter and clears the filters', async () => {
        await openExplorer(ZAAS, 'validateUsingGET');

        fireEvent.change(screen.getByTestId('explorer-search'), { target: { value: 'ticket' } });
        expect(screen.getAllByTestId('explorer-operation')).toHaveLength(2);
        expect(screen.getByTestId('explorer-position')).toHaveTextContent('Outside the current filter');
        expect(screen.queryByTestId('explorer-next')).not.toBeInTheDocument();

        fireEvent.click(screen.getByTestId('explorer-clear-filters-detail'));
        expect(screen.getByTestId('explorer-search')).toHaveValue('');
        expect(screen.getAllByTestId('explorer-operation')).toHaveLength(6);
        expect(screen.getByTestId('explorer-position')).toHaveTextContent('2 of 6');
    });
});
