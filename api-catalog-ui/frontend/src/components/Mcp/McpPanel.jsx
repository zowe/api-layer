/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { useEffect, useState } from 'react';
import { Button, Typography } from '@material-ui/core';
import './McpPanel.css';

const TOOLS_ENDPOINT = '/apicatalog/api/v1/mcp/services';
const PRM_PATH_PREFIX = '/.well-known/oauth-protected-resource';
const NOT_ANNOUNCED = 'not announced';
const SOURCE_CATALOG_DISCOVERY = 'catalog-discovery';
const SOURCE_GATEWAY_REGISTRY = 'gateway-registry';
const SOURCE_UNAVAILABLE = 'unavailable';
const GATEWAY_SOURCE_TEXT = 'Seen by the Gateway';
const CATALOG_SOURCE_TEXT = 'Discovered by the API Catalog';
const EMPTY_TEXT_GATEWAY = 'No tools seen yet: the list fills when an MCP client lists tools through the Gateway';
const EMPTY_TEXT_CATALOG = 'No tools discovered yet: the API Catalog technical user sees no tools on this service';
const EMPTY_TEXT_UNAVAILABLE = 'No tools available: the service does not announce an MCP endpoint path';

const EMPTY_TEXTS = {
    [SOURCE_CATALOG_DISCOVERY]: EMPTY_TEXT_CATALOG,
    [SOURCE_GATEWAY_REGISTRY]: EMPTY_TEXT_GATEWAY,
    [SOURCE_UNAVAILABLE]: EMPTY_TEXT_UNAVAILABLE,
};

function normaliseSource(source) {
    if (source === SOURCE_CATALOG_DISCOVERY || source === SOURCE_UNAVAILABLE) {
        return source;
    }
    return SOURCE_GATEWAY_REGISTRY;
}

export function buildSourceText(source, discoveredAs, lastRefresh) {
    if (!source) {
        return null;
    }
    if (source === SOURCE_CATALOG_DISCOVERY) {
        if (discoveredAs && lastRefresh) {
            return `Discovered as ${discoveredAs} at ${lastRefresh}`;
        }
        return CATALOG_SOURCE_TEXT;
    }
    if (source === SOURCE_UNAVAILABLE) {
        return null;
    }
    return GATEWAY_SOURCE_TEXT;
}

function stripTrailingSlashes(value) {
    let end = value.length;
    while (end > 0 && value.charAt(end - 1) === '/') {
        end -= 1;
    }
    return value.slice(0, end);
}

function gatewayBaseUrl() {
    return stripTrailingSlashes(import.meta.env.VITE_GATEWAY_URL || '');
}

function withLeadingSlash(path) {
    if (!path) {
        return '';
    }
    return path.startsWith('/') ? path : `/${path}`;
}

function buildErrorText(errorStatus, errorReason) {
    if (!errorStatus) {
        return 'Failed to load MCP tools';
    }
    const detail = errorReason ? ' ' + errorReason : '';
    return `Failed to load MCP tools (HTTP ${errorStatus}${detail})`;
}

export function buildMcpEndpointUrl(path) {
    if (!path) {
        return null;
    }
    return `${gatewayBaseUrl()}${withLeadingSlash(path)}`;
}

export function buildPrmUrl(path) {
    if (!path) {
        return null;
    }
    return `${gatewayBaseUrl()}${PRM_PATH_PREFIX}${withLeadingSlash(path)}`;
}

export default function McpPanel({ service }) {
    const [status, setStatus] = useState('loading');
    const [tools, setTools] = useState([]);
    const [source, setSource] = useState(null);
    const [discoveredAs, setDiscoveredAs] = useState(null);
    const [lastRefresh, setLastRefresh] = useState(null);
    const [discoveryError, setDiscoveryError] = useState(null);
    const [errorStatus, setErrorStatus] = useState(null);
    const [errorReason, setErrorReason] = useState(null);
    const [expandedTools, setExpandedTools] = useState({});

    const serviceId = service?.serviceId;
    const mcpPath = service?.mcp?.path;

    useEffect(() => {
        let active = true;
        setStatus('loading');
        setTools([]);
        setSource(null);
        setDiscoveredAs(null);
        setLastRefresh(null);
        setDiscoveryError(null);
        setErrorStatus(null);
        setErrorReason(null);

        const url = `${gatewayBaseUrl()}${TOOLS_ENDPOINT}/${encodeURIComponent(serviceId)}/tools`;
        fetch(url, {
            method: 'GET',
            headers: {
                Accept: 'application/json',
            },
            credentials: 'include',
        })
            .then((response) => {
                if (!response.ok) {
                    if (active) {
                        setErrorStatus(response.status);
                        setErrorReason(response.statusText || null);
                        setStatus('error');
                    }
                    return null;
                }
                return response.json();
            })
            .then((data) => {
                if (!active || data === null) {
                    return;
                }
                const resultTools = Array.isArray(data?.tools) ? data.tools : [];
                setSource(normaliseSource(data?.source));
                setDiscoveredAs(data?.discoveredAs ?? null);
                setLastRefresh(data?.lastRefresh ?? null);
                setDiscoveryError(data?.error ?? null);
                setTools(resultTools);
                setStatus(resultTools.length === 0 ? 'empty' : 'ready');
            })
            .catch(() => {
                if (active) {
                    setErrorStatus(null);
                    setErrorReason(null);
                    setStatus('error');
                }
            });

        return () => {
            active = false;
        };
    }, [serviceId]);

    const toggleSchema = (toolName) => {
        setExpandedTools((previous) => ({ ...previous, [toolName]: !previous[toolName] }));
    };

    const endpointUrl = buildMcpEndpointUrl(mcpPath);
    const prmUrl = buildPrmUrl(mcpPath);
    const sourceText = buildSourceText(source, discoveredAs, lastRefresh);
    const emptyText = EMPTY_TEXTS[source] ?? EMPTY_TEXT_GATEWAY;
    const errorText = buildErrorText(errorStatus, errorReason);

    return (
        <div className="mcpPanel" data-testid="mcp-panel">
            <div className="mcp-endpoints">
                <Typography variant="subtitle2" data-testid="mcp-endpoint">
                    <label htmlFor="mcpEndpointUrl">MCP Endpoint:</label>{' '}
                    <span id="mcpEndpointUrl" data-testid="mcp-endpoint-url">
                        {endpointUrl ?? NOT_ANNOUNCED}
                    </span>
                </Typography>
                <Typography variant="subtitle2" data-testid="mcp-prm">
                    <label htmlFor="mcpPrmUrl">Protected Resource Metadata:</label>{' '}
                    <span id="mcpPrmUrl" data-testid="mcp-prm-url">
                        {prmUrl ?? NOT_ANNOUNCED}
                    </span>
                </Typography>
            </div>
            {sourceText && (
                <Typography variant="caption" className="mcp-source" data-testid="mcp-source">
                    {sourceText}
                </Typography>
            )}
            {discoveryError && (
                <Typography variant="subtitle2" className="mcp-error" data-testid="mcp-discovery-error">
                    Discovery failed: {discoveryError}
                </Typography>
            )}
            {status === 'loading' && (
                <Typography variant="subtitle2" data-testid="mcp-loading">
                    Loading MCP tools...
                </Typography>
            )}
            {status === 'empty' && (
                <Typography variant="subtitle2" data-testid="mcp-empty">
                    {emptyText}
                </Typography>
            )}
            {status === 'error' && (
                <Typography variant="subtitle2" className="mcp-error" data-testid="mcp-error">
                    {errorText}
                </Typography>
            )}
            {status === 'ready' && (
                <ul className="mcp-tools">
                    {tools.map((tool) => {
                        const hasSchema = tool.inputSchema !== null && tool.inputSchema !== undefined;
                        const isExpanded = Boolean(expandedTools[tool.name]);
                        return (
                            <li key={tool.name} className="mcp-tool" data-testid="mcp-tool">
                                <div className="mcp-tool-header">
                                    <Typography variant="subtitle1" data-testid="mcp-tool-name">
                                        {tool.name}
                                    </Typography>
                                    {tool.title && (
                                        <Typography variant="subtitle2" data-testid="mcp-tool-title">
                                            {tool.title}
                                        </Typography>
                                    )}
                                </div>
                                {tool.description && (
                                    <Typography variant="body2" data-testid="mcp-tool-description">
                                        {tool.description}
                                    </Typography>
                                )}
                                {tool.lastSeen && (
                                    <Typography variant="caption" data-testid="mcp-tool-last-seen">
                                        Last seen: {tool.lastSeen}
                                    </Typography>
                                )}
                                {hasSchema && (
                                    <div className="mcp-tool-schema">
                                        <Button
                                            size="small"
                                            data-testid={`mcp-schema-toggle-${tool.name}`}
                                            onClick={() => toggleSchema(tool.name)}
                                        >
                                            {isExpanded ? 'Hide schema' : 'Show schema'}
                                        </Button>
                                        {isExpanded && (
                                            <pre className="mcp-schema" data-testid={`mcp-schema-${tool.name}`}>
                                                <code>{JSON.stringify(tool.inputSchema, null, 2)}</code>
                                            </pre>
                                        )}
                                    </div>
                                )}
                            </li>
                        );
                    })}
                </ul>
            )}
        </div>
    );
}
