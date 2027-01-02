/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { useCallback, useState } from 'react';
import { GraphiQL } from 'graphiql';
import { GraphQLError } from 'graphql';
import type { ExecutionResult, IntrospectionQuery } from 'graphql';
import { buildClientSchema, getIntrospectionQuery } from 'graphql/utilities';
import 'graphiql/graphiql.css';
import './graphql.css';
import { graphqlEndpointUrl } from './graphqlEndpoint';

/** Placeholder of the first tab; the query editor keeps it until the user types. */
const DEFAULT_QUERY = '# Write your query here!';

/** Body of a GraphQL request as GraphiQL hands it to the fetcher. */
interface GraphQLRequestParams {
    query: string;
    operationName?: string | null;
    variables?: unknown;
}

type GraphQLFetcher = (params: GraphQLRequestParams) => Promise<ExecutionResult>;

type IntrospectionState = { status: 'introspecting' } | { status: 'ready' } | { status: 'failed'; message: string };

export interface GraphQLViewProps {
    /** Value of the `graphqlUrl` registration metadata of the service. */
    graphqlUrl: string;
}

function describeError(error: unknown): string {
    if (error instanceof Error && error.message !== '') {
        return error.message;
    }
    return String(error);
}

function isObject(value: unknown): value is Record<string, unknown> {
    return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function errorMessages(result: ExecutionResult): string {
    return (result.errors ?? [])
        .map((entry) => entry.message)
        .filter((message) => message !== '')
        .join(' ');
}

/**
 * GraphiQL sends the introspection as an operation named `IntrospectionQuery` (the default name of
 * its schema context) carrying the standard introspection query. Any other request is a user query.
 */
function isIntrospectionRequest(params: GraphQLRequestParams): boolean {
    return params.operationName === 'IntrospectionQuery' || params.query === getIntrospectionQuery();
}

/**
 * POST a GraphQL request to the same-origin endpoint of the service. The Catalog session cookie
 * travels with the call because the endpoint is on the Catalog origin, which is what authorizes a
 * secured service; no credential is read from or written into the URL.
 */
async function postGraphQL(endpoint: string, body: GraphQLRequestParams): Promise<Response> {
    return fetch(endpoint, {
        method: 'POST',
        headers: {
            Accept: 'application/json',
            'Content-Type': 'application/json',
        },
        body: JSON.stringify(body),
        credentials: 'same-origin',
    });
}

function unexpectedAnswer(status: number | undefined, text: string): string {
    const snippet = text.length > 200 ? `${text.slice(0, 200)}…` : text;
    const state = typeof status === 'number' && status !== 0 ? `HTTP ${status}` : 'a non-JSON answer';
    return `The GraphQL endpoint answered with ${state}: ${snippet === '' ? '(empty body)' : snippet}`;
}

/**
 * Read a GraphQL answer. A JSON body is the result; anything else (an HTML error page, a gateway
 * message, an empty body) becomes a GraphQL error so the editor can show it in the result pane
 * instead of failing silently.
 */
async function readExecutionResult(response: Response): Promise<ExecutionResult> {
    const text = await response.text();
    let parsed: unknown;
    try {
        parsed = JSON.parse(text);
    } catch {
        return { errors: [new GraphQLError(unexpectedAnswer(response.status, text))] };
    }
    if (!isObject(parsed)) {
        return { errors: [new GraphQLError(unexpectedAnswer(response.status, text))] };
    }
    return parsed as ExecutionResult;
}

/**
 * Build the state of the schema load from the introspection answer. The schema is validated here so
 * a malformed introspection answer is reported as a failed load instead of surfacing inside GraphiQL.
 */
function describeIntrospection(result: ExecutionResult): IntrospectionState {
    if (result.errors !== undefined && result.errors.length > 0) {
        return { status: 'failed', message: `The GraphQL schema could not be loaded. ${errorMessages(result)}` };
    }
    const { data } = result;
    if (!isObject(data) || data.__schema === undefined || data.__schema === null) {
        return {
            status: 'failed',
            message: 'The GraphQL endpoint did not return a schema for the introspection query.',
        };
    }
    try {
        buildClientSchema(data as unknown as IntrospectionQuery);
    } catch (error) {
        return { status: 'failed', message: `The GraphQL schema could not be read: ${describeError(error)}` };
    }
    return { status: 'ready' };
}

/**
 * GraphiQL explorer of the service endpoint.
 *
 * GraphiQL owns the schema introspection: without a `schema` prop it introspects the endpoint once
 * when it mounts, and runs the same request again when the user picks "Re-fetch GraphQL schema" or
 * presses Shift+Ctrl+R (passing a schema, `null` included, disables its introspection and makes that
 * control inert). This view only observes the answer of introspection requests to show the loading
 * status and the failure alert; user queries run through the same fetcher.
 */
function GraphiQLExplorer({ endpoint }: { endpoint: string }) {
    const [introspection, setIntrospection] = useState<IntrospectionState>({ status: 'introspecting' });
    // A retry remounts the editor so GraphiQL introspects again, once for the new mount.
    const [editorKey, setEditorKey] = useState(0);

    const runQuery = useCallback<GraphQLFetcher>(
        async (graphQLParams) => {
            const introspectionRequest = isIntrospectionRequest(graphQLParams);
            if (introspectionRequest) {
                setIntrospection({ status: 'introspecting' });
            }
            let result: ExecutionResult;
            try {
                result = await readExecutionResult(await postGraphQL(endpoint, graphQLParams));
            } catch (error) {
                const message = `The GraphQL endpoint could not be reached: ${describeError(error)}`;
                if (introspectionRequest) {
                    setIntrospection({
                        status: 'failed',
                        message: `The GraphQL schema could not be loaded. ${message}`,
                    });
                }
                return { errors: [new GraphQLError(message)] };
            }
            if (introspectionRequest) {
                setIntrospection(describeIntrospection(result));
            }
            return result;
        },
        [endpoint]
    );

    const retryIntrospection = () => {
        setIntrospection({ status: 'introspecting' });
        setEditorKey((value) => value + 1);
    };

    return (
        <div className="graphql-explorer" data-testid="graphql-explorer">
            {introspection.status === 'introspecting' && (
                <p role="status" className="graphql-status" data-testid="graphql-introspecting">
                    Loading the GraphQL schema…
                </p>
            )}
            {introspection.status === 'failed' && (
                <div role="alert" className="graphql-error" data-testid="graphql-introspection-error">
                    <p data-testid="graphql-introspection-error-message">{introspection.message}</p>
                    <p className="graphql-error-hint">
                        Queries still run against the endpoint. The documentation explorer and query completion need the
                        schema.
                    </p>
                    <button
                        type="button"
                        className="graphql-retry"
                        data-testid="graphql-introspection-retry"
                        onClick={retryIntrospection}
                    >
                        Retry schema introspection
                    </button>
                </div>
            )}
            <div id="graphiql-container" className="graphql-editor" data-testid="graphql-editor">
                <GraphiQL key={editorKey} fetcher={runQuery} defaultQuery={DEFAULT_QUERY}>
                    <GraphiQL.Toolbar />
                </GraphiQL>
            </div>
        </div>
    );
}

/**
 * GraphiQL for a GraphQL service (brief §5 "GraphQL"). The editor is the real GraphiQL package,
 * loaded in its own lazy chunk by the service page, and it talks to the same-origin Gateway route
 * built from the service metadata (`graphqlUrl`) - never to the host the service registered.
 */
export default function GraphQLView({ graphqlUrl }: GraphQLViewProps) {
    const endpoint = graphqlEndpointUrl(graphqlUrl);
    if (endpoint === null) {
        return (
            <div role="alert" className="graphql-error" data-testid="graphql-error">
                <p data-testid="graphql-error-message">
                    This service advertises a GraphQL endpoint that is not a usable URL, so the playground cannot call
                    it.
                </p>
                <p className="graphql-error-hint">
                    The endpoint comes from the `graphqlUrl` value of the service registration metadata.
                </p>
            </div>
        );
    }
    return <GraphiQLExplorer endpoint={endpoint} />;
}
