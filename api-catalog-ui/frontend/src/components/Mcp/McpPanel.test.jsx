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

    it('should fetch the tools from the gateway tools endpoint with credentials included', async () => {
        mockFetchJson(toolsResponse);
        render(<McpPanel service={service} />);

        const toolNames = await screen.findAllByTestId('mcp-tool-name');
        expect(toolNames[0]).toHaveTextContent('list_datasets');
        expect(global.fetch).toHaveBeenCalledTimes(1);
        expect(global.fetch).toHaveBeenCalledWith(
            'https://localhost:10010/gateway/api/v1/mcp/services/mcpservice/tools',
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
});
