/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import '@testing-library/jest-dom';
import McpPanel from './McpPanel';

const service = {
    serviceId: 'mcpservice',
    title: 'MCP Service',
    mcp: {
        enabled: true,
        path: '/mcpservice/api/v1/mcp',
    },
};

const toolsResponse = {
    serviceId: 'mcpservice',
    mcpPath: '/mcpservice/api/v1/mcp',
    source: 'gateway-registry',
    tools: [
        {
            name: 'list_datasets',
            title: 'List datasets',
            description: 'Lists z/OS data sets',
            inputSchema: {
                type: 'object',
                properties: {
                    prefix: { type: 'string' },
                },
                required: ['prefix'],
            },
            inputSchemaSha256: 'abc123',
            lastSeen: '2026-12-17T10:00:00Z',
        },
        {
            name: 'read_dataset',
            title: 'Read dataset',
            description: 'Reads a z/OS data set',
            inputSchema: null,
            inputSchemaSha256: null,
            lastSeen: '2026-12-17T10:05:00Z',
        },
    ],
};

function mockFetchJson(payload, status = 200) {
    global.fetch = jest.fn().mockResolvedValue({
        ok: status >= 200 && status < 300,
        status,
        json: async () => payload,
    });
}

afterEach(() => {
    jest.restoreAllMocks();
});

describe('>>> McpPanel component tests', () => {
    it('should show the endpoint and PRM URLs of the MCP service', async () => {
        mockFetchJson(toolsResponse);
        render(<McpPanel service={service} />);

        expect(screen.getByTestId('mcp-endpoint-url')).toHaveTextContent(
            'https://localhost:10010/mcpservice/api/v1/mcp'
        );
        expect(screen.getByTestId('mcp-prm-url')).toHaveTextContent(
            'https://localhost:10010/.well-known/oauth-protected-resource/mcpservice/api/v1/mcp'
        );
        await screen.findByText('list_datasets');
    });

    it('should say not announced when the MCP path is null', async () => {
        mockFetchJson(toolsResponse);
        render(<McpPanel service={{ ...service, mcp: { enabled: true, path: null } }} />);

        expect(screen.getByTestId('mcp-endpoint-url')).toHaveTextContent('not announced');
        expect(screen.getByTestId('mcp-prm-url')).toHaveTextContent('not announced');
        await screen.findByText('list_datasets');
    });

    it('should show a loading state while the tools are fetched', async () => {
        let resolveFetch;
        global.fetch = jest.fn(
            () =>
                new Promise((resolve) => {
                    resolveFetch = resolve;
                })
        );
        render(<McpPanel service={service} />);

        expect(screen.getByTestId('mcp-loading')).toHaveTextContent('Loading MCP tools');

        resolveFetch({ ok: true, status: 200, json: async () => toolsResponse });
        await screen.findByText('list_datasets');
        expect(screen.queryByTestId('mcp-loading')).not.toBeInTheDocument();
    });

    it('should fetch the tools from the Catalog tools endpoint with credentials included', async () => {
        mockFetchJson(toolsResponse);
        render(<McpPanel service={service} />);

        const toolNames = await screen.findAllByTestId('mcp-tool-name');
        expect(toolNames[0]).toHaveTextContent('list_datasets');
        expect(global.fetch).toHaveBeenCalledTimes(1);
        expect(global.fetch).toHaveBeenCalledWith(
            'https://localhost:10010/apicatalog/api/v1/mcp/services/mcpservice/tools',
            expect.objectContaining({ credentials: 'include' })
        );

        expect(screen.getAllByTestId('mcp-tool')).toHaveLength(2);
        expect(screen.getByText('List datasets')).toBeInTheDocument();
        expect(screen.getByText('Lists z/OS data sets')).toBeInTheDocument();
        expect(screen.getByText(/2026-12-17T10:00:00Z/)).toBeInTheDocument();
        expect(screen.getByText('read_dataset')).toBeInTheDocument();
    });

    it('should show the empty state text when no tools were seen yet', async () => {
        mockFetchJson({ ...toolsResponse, tools: [] });
        render(<McpPanel service={service} />);

        expect(await screen.findByTestId('mcp-empty')).toHaveTextContent(
            'No tools seen yet: the list fills when an MCP client lists tools through the Gateway'
        );
    });

    it('should show the HTTP status text and no stack on an error response', async () => {
        global.fetch = jest.fn().mockResolvedValue({
            ok: false,
            status: 403,
            json: async () => ({ message: 'internal backend detail' }),
        });
        render(<McpPanel service={service} />);

        expect(await screen.findByTestId('mcp-error')).toHaveTextContent('HTTP 403');
        expect(screen.queryByText(/internal backend detail/)).not.toBeInTheDocument();
        expect(screen.queryByTestId('mcp-tool')).not.toBeInTheDocument();
    });

    it('should show an error state without a stack when the fetch fails', async () => {
        global.fetch = jest.fn().mockRejectedValue(new Error('network down'));
        render(<McpPanel service={service} />);

        const error = await screen.findByTestId('mcp-error');
        expect(error).toHaveTextContent('Failed to load MCP tools');
        expect(error).not.toHaveTextContent('network down');
    });

    it('should expand and collapse the pretty-printed input schema of a tool', async () => {
        mockFetchJson(toolsResponse);
        render(<McpPanel service={service} />);

        await screen.findByText('list_datasets');
        expect(screen.queryByTestId('mcp-schema-list_datasets')).not.toBeInTheDocument();

        await userEvent.click(screen.getByTestId('mcp-schema-toggle-list_datasets'));

        const schema = screen.getByTestId('mcp-schema-list_datasets');
        expect(schema.textContent).toBe(JSON.stringify(toolsResponse.tools[0].inputSchema, null, 2));
        expect(schema.textContent).toContain('\n  "type": "object"');

        await userEvent.click(screen.getByTestId('mcp-schema-toggle-list_datasets'));
        expect(screen.queryByTestId('mcp-schema-list_datasets')).not.toBeInTheDocument();
    });

    it('should not offer a schema toggle for a tool without an input schema', async () => {
        mockFetchJson(toolsResponse);
        render(<McpPanel service={service} />);

        await screen.findByText('read_dataset');
        expect(screen.queryByTestId('mcp-schema-toggle-read_dataset')).not.toBeInTheDocument();
    });

    it('should show the user and time of the Catalog discovery source', async () => {
        mockFetchJson({
            ...toolsResponse,
            source: 'catalog-discovery',
            discoveredAs: 'ZOWEUSER',
            lastRefresh: '2026-12-18T09:30:00Z',
            error: null,
        });
        render(<McpPanel service={service} />);

        expect(await screen.findByTestId('mcp-source')).toHaveTextContent(
            'Discovered as ZOWEUSER at 2026-12-18T09:30:00Z'
        );
        expect(screen.getAllByTestId('mcp-tool')).toHaveLength(2);
        expect(screen.queryByTestId('mcp-discovery-error')).not.toBeInTheDocument();
    });

    it('should show the Gateway registry as the source when discovery is off', async () => {
        mockFetchJson(toolsResponse);
        render(<McpPanel service={service} />);

        expect(await screen.findByTestId('mcp-source')).toHaveTextContent('Seen by the Gateway');
        expect(screen.queryByTestId('mcp-discovery-error')).not.toBeInTheDocument();
    });

    it('should show the discovery-specific empty text when the technical user sees no tools', async () => {
        mockFetchJson({
            ...toolsResponse,
            source: 'catalog-discovery',
            discoveredAs: 'ZOWEUSER',
            lastRefresh: '2026-12-18T09:30:00Z',
            error: null,
            tools: [],
        });
        render(<McpPanel service={service} />);

        expect(await screen.findByTestId('mcp-empty')).toHaveTextContent(
            'No tools discovered yet: the API Catalog technical user sees no tools on this service'
        );
        expect(screen.getByTestId('mcp-source')).toHaveTextContent(
            'Discovered as ZOWEUSER at 2026-12-18T09:30:00Z'
        );
    });

    it('should show the unavailable reason and empty text when the service announces no MCP path', async () => {
        mockFetchJson({
            serviceId: 'mcpservice',
            source: 'unavailable',
            discoveredAs: null,
            lastRefresh: null,
            error: 'The service does not announce an MCP endpoint path (apiml.mcp.path)',
            tools: [],
        });
        render(<McpPanel service={service} />);

        expect(await screen.findByTestId('mcp-discovery-error')).toHaveTextContent(
            'The service does not announce an MCP endpoint path (apiml.mcp.path)'
        );
        expect(screen.getByTestId('mcp-empty')).toHaveTextContent(
            'No tools available: the service does not announce an MCP endpoint path'
        );
        expect(screen.queryByTestId('mcp-source')).not.toBeInTheDocument();
    });

    it('should keep the last good tools and show the status and reason of a failed refresh', async () => {
        mockFetchJson({
            ...toolsResponse,
            source: 'catalog-discovery',
            discoveredAs: 'ZOWEUSER',
            lastRefresh: '2026-12-18T09:30:00Z',
            error: 'tools/list failed: 502 Bad Gateway',
        });
        render(<McpPanel service={service} />);

        expect(await screen.findByTestId('mcp-discovery-error')).toHaveTextContent(
            'tools/list failed: 502 Bad Gateway'
        );
        expect(screen.getByTestId('mcp-source')).toHaveTextContent(
            'Discovered as ZOWEUSER at 2026-12-18T09:30:00Z'
        );
        expect(screen.getAllByTestId('mcp-tool')).toHaveLength(2);
        expect(screen.queryByTestId('mcp-empty')).not.toBeInTheDocument();
    });

    it('should show the discovery error and empty text when the first discovery failed', async () => {
        mockFetchJson({
            serviceId: 'mcpservice',
            source: 'catalog-discovery',
            discoveredAs: null,
            lastRefresh: null,
            error: 'Gateway is not available',
            tools: [],
        });
        render(<McpPanel service={service} />);

        expect(await screen.findByTestId('mcp-discovery-error')).toHaveTextContent(
            'Discovery failed: Gateway is not available'
        );
        expect(screen.getByTestId('mcp-source')).toHaveTextContent('Discovered by the API Catalog');
        expect(screen.getByTestId('mcp-empty')).toHaveTextContent(
            'No tools discovered yet: the API Catalog technical user sees no tools on this service'
        );
        expect(screen.queryByText(/null|undefined/)).not.toBeInTheDocument();
    });

    it('should show the HTTP status and reason text of an error response', async () => {
        global.fetch = jest.fn().mockResolvedValue({
            ok: false,
            status: 502,
            statusText: 'Bad Gateway',
            json: async () => ({ messages: [{ messageContent: 'internal backend detail' }] }),
        });
        render(<McpPanel service={service} />);

        const error = await screen.findByTestId('mcp-error');
        expect(error).toHaveTextContent('Failed to load MCP tools (HTTP 502 Bad Gateway)');
        expect(screen.queryByText(/internal backend detail/)).not.toBeInTheDocument();
        expect(screen.queryByTestId('mcp-tool')).not.toBeInTheDocument();
        expect(screen.queryByTestId('mcp-source')).not.toBeInTheDocument();
    });
});
