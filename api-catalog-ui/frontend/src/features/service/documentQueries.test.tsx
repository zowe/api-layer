/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { screen, waitFor } from '@testing-library/react';
import '@testing-library/jest-dom';
import { ApiClient } from '../../api/http';
import { renderWithQueryClient } from '../../app/test-utils';
import {
    apiDiffQueryOptions,
    apiDocumentQueryOptions,
    documentKeys,
    useApiDiff,
    useApiDocument,
} from './documentQueries';

function jsonResponse(body: unknown, status = 200): Response {
    return {
        ok: status >= 200 && status < 300,
        status,
        statusText: '',
        headers: { get: () => 'application/json' },
        text: () => Promise.resolve(body === undefined ? '' : JSON.stringify(body)),
    } as unknown as Response;
}

function htmlResponse(body: string, status = 200): Response {
    return {
        ok: status >= 200 && status < 300,
        status,
        statusText: '',
        headers: { get: () => 'text/html' },
        text: () => Promise.resolve(body),
    } as unknown as Response;
}

function clientFor(response: Response): { client: ApiClient; fetchMock: jest.Mock } {
    const fetchMock = jest.fn(() => Promise.resolve(response));
    const client = new ApiClient({
        fetchImpl: fetchMock as unknown as typeof fetch,
        baseUrl: () => 'https://gw/apicatalog/api/v1',
    });
    return { client, fetchMock };
}

describe('document and comparison query contracts', () => {
    it('scopes document and diff keys by generation, gateway, service and keys', () => {
        expect(documentKeys.apiDoc(1, 'gw', 'svc', 'api v1')).toEqual([1, 'gw', 'apidoc', 'svc', 'api v1']);
        expect(documentKeys.apiDoc(1, 'gw', 'svc', null)).toEqual([1, 'gw', 'apidoc', 'svc', '']);
        expect(documentKeys.apiDiff(2, 'gw', 'svc', 'api v1', 'api v2')).toEqual([
            2,
            'gw',
            'diff',
            'svc',
            'api v1',
            'api v2',
        ]);
    });

    it('builds document options for the default endpoint and for a selected key', () => {
        const { client } = clientFor(jsonResponse({}));
        expect(apiDocumentQueryOptions('svc', null, { generation: 1, gateway: 'gw', client })).toMatchObject({
            queryKey: [1, 'gw', 'apidoc', 'svc', ''],
            retry: false,
        });
        expect(apiDocumentQueryOptions('svc', 'api v2', { generation: 1, gateway: 'gw', client })).toMatchObject({
            queryKey: [1, 'gw', 'apidoc', 'svc', 'api v2'],
        });
        expect(apiDiffQueryOptions('svc', 'api v1', 'api v2', { generation: 1, gateway: 'gw', client })).toMatchObject({
            queryKey: [1, 'gw', 'diff', 'svc', 'api v1', 'api v2'],
            retry: false,
        });
    });

    it('loads the default document through the single fetch owner and reports failures as errors', async () => {
        const { client, fetchMock } = clientFor(jsonResponse({ openapi: '3.0.0', info: { title: 'Default' } }));
        function DefaultProbe() {
            const query = useApiDocument('svc', null, { generation: 3, gateway: 'https://gw', client });
            if (query.isError) {
                return <div data-testid="state">error</div>;
            }
            return <div data-testid="state">{query.isSuccess ? 'loaded' : 'loading'}</div>;
        }
        const { unmount } = renderWithQueryClient(<DefaultProbe />);
        expect(await screen.findByText('loaded')).toBeInTheDocument();
        expect(String(fetchMock.mock.calls[0][0])).toEqual('https://gw/apicatalog/api/v1/apidoc/svc');
        unmount();

        const failing = clientFor(
            jsonResponse({ messages: [{ messageNumber: 'ZWEAC104E', messageContent: 'Nope' }] }, 404)
        );
        function FailingProbe() {
            const query = useApiDocument('svc', null, {
                generation: 3,
                gateway: 'https://gw',
                client: failing.client,
            });
            if (query.isError) {
                return <div data-testid="state">{query.error.message}</div>;
            }
            return <div data-testid="state">loading</div>;
        }
        renderWithQueryClient(<FailingProbe />);
        expect(await screen.findByText('404 ZWEAC104E: Nope')).toBeInTheDocument();
    });

    it('loads a selected document and disables the comparison query for equal keys', async () => {
        const doc = clientFor(jsonResponse({ openapi: '3.0.0', info: { title: 'Rest v2' } }));
        function SelectedProbe() {
            const query = useApiDocument('svc', 'api.rest v2.0.0', {
                generation: 3,
                gateway: 'https://gw',
                client: doc.client,
            });
            return <div data-testid="state">{query.isSuccess ? 'loaded' : 'loading'}</div>;
        }
        const { unmount } = renderWithQueryClient(<SelectedProbe />);
        expect(await screen.findByText('loaded')).toBeInTheDocument();
        expect(String(doc.fetchMock.mock.calls[0][0])).toEqual(
            'https://gw/apicatalog/api/v1/apidoc/svc/api.rest%20v2.0.0'
        );
        unmount();

        const diff = clientFor(htmlResponse('<h1>Diff</h1>'));
        function SamePairProbe() {
            const query = useApiDiff('svc', 'api v1', 'api v1', {
                generation: 3,
                gateway: 'https://gw',
                client: diff.client,
            });
            return <div data-testid="state">{query.isSuccess ? String(query.data) : 'disabled'}</div>;
        }
        renderWithQueryClient(<SamePairProbe />);
        expect(await screen.findByText('disabled')).toBeInTheDocument();
        expect(diff.fetchMock).not.toHaveBeenCalled();
    });

    it('loads the comparison HTML for a distinct ordered pair', async () => {
        const diff = clientFor(htmlResponse('<h1>Api Change Log</h1>'));
        function PairProbe() {
            const query = useApiDiff('svc', 'api v1', 'api v2', {
                generation: 3,
                gateway: 'https://gw',
                client: diff.client,
            });
            return <div data-testid="state">{query.isSuccess ? String(query.data) : 'loading'}</div>;
        }
        renderWithQueryClient(<PairProbe />);
        await waitFor(() => expect(screen.getByTestId('state')).toHaveTextContent('<h1>Api Change Log</h1>'));
        expect(String(diff.fetchMock.mock.calls[0][0])).toEqual(
            'https://gw/apicatalog/api/v1/apidoc/svc/api%20v1/api%20v2'
        );
    });
});
