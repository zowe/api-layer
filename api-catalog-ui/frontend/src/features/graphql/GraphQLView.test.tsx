/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import '@testing-library/jest-dom';
import { getIntrospectionQuery } from 'graphql/utilities';
import GraphQLView from './GraphQLView';

const ENDPOINT = 'http://localhost/graphqlclient/api/v3/graphql';
const ADVERTISED_URL = 'https://localhost:10040/graphqlclient/api/v3/graphql';
const ADVERTISED_APIML2_URL = 'https://localhost:10010/apiml2/graphqlclient/api/v3/graphql';

const introspectionBody = {
    data: {
        __schema: {
            queryType: { name: 'Query' },
            mutationType: null,
            subscriptionType: null,
            types: [
                {
                    kind: 'OBJECT',
                    name: 'Query',
                    fields: [
                        {
                            name: 'hello',
                            args: [],
                            type: { kind: 'SCALAR', name: 'String' },
                            isDeprecated: false,
                            deprecationReason: null,
                        },
                    ],
                    interfaces: [],
                },
                {
                    kind: 'SCALAR',
                    name: 'String',
                },
            ],
            directives: [],
        },
    },
};

function jsonResponse(body: unknown, status = 200): Response {
    return {
        status,
        ok: status >= 200 && status < 300,
        text: async () => JSON.stringify(body),
    } as unknown as Response;
}

function textResponse(text: string, status = 502): Response {
    return {
        status,
        ok: false,
        text: async () => text,
    } as unknown as Response;
}

function installFetch(): jest.Mock {
    const fetchMock = jest.fn();
    global.fetch = fetchMock as unknown as typeof fetch;
    return fetchMock;
}

describe('GraphQL playground', () => {
    afterEach(() => {
        jest.restoreAllMocks();
    });

    it('introspects the same-origin endpoint once when GraphiQL mounts, with the advertised URL path', async () => {
        const fetchMock = installFetch().mockResolvedValue(jsonResponse(introspectionBody));

        render(<GraphQLView graphqlUrl={ADVERTISED_URL} />);

        await waitFor(() => expect(screen.getByTestId('graphiql-mock')).toHaveAttribute('data-has-schema', 'true'));
        expect(fetchMock).toHaveBeenCalledTimes(1);
        const [url, init] = fetchMock.mock.calls[0];
        expect(url).toEqual(ENDPOINT);
        expect(init).toMatchObject({
            method: 'POST',
            credentials: 'same-origin',
            headers: { Accept: 'application/json', 'Content-Type': 'application/json' },
        });
        expect(JSON.parse(init.body)).toEqual({
            query: getIntrospectionQuery(),
            operationName: 'IntrospectionQuery',
        });
        expect(screen.getByTestId('graphiql-mock')).toHaveAttribute('data-query-type', 'Query');
        expect(screen.getByTestId('graphiql-default-query')).toHaveTextContent('# Write your query here!');
        expect(screen.queryByTestId('graphql-introspecting')).not.toBeInTheDocument();
        expect(screen.queryByTestId('graphql-introspection-error')).not.toBeInTheDocument();
    });

    it('sends another introspection request to the same endpoint when the schema is refetched', async () => {
        const fetchMock = installFetch().mockResolvedValue(jsonResponse(introspectionBody));

        render(<GraphQLView graphqlUrl={ADVERTISED_URL} />);
        await waitFor(() => expect(screen.getByTestId('graphiql-mock')).toHaveAttribute('data-has-schema', 'true'));
        expect(fetchMock).toHaveBeenCalledTimes(1);

        await act(async () => {
            fireEvent.click(screen.getByTestId('graphiql-refetch'));
        });

        await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2));
        expect(fetchMock.mock.calls[1][0]).toEqual(ENDPOINT);
        expect(fetchMock.mock.calls[1][1]).toMatchObject({ method: 'POST', credentials: 'same-origin' });
        expect(JSON.parse(fetchMock.mock.calls[1][1].body)).toEqual({
            query: getIntrospectionQuery(),
            operationName: 'IntrospectionQuery',
        });
        await waitFor(() => expect(screen.getByTestId('graphiql-mock')).toHaveAttribute('data-has-schema', 'true'));
        expect(screen.queryByTestId('graphql-introspecting')).not.toBeInTheDocument();
    });

    it('shows the alert again when a refetch of the schema fails', async () => {
        const fetchMock = installFetch()
            .mockResolvedValueOnce(jsonResponse(introspectionBody))
            .mockRejectedValueOnce(new Error('Network down'));

        render(<GraphQLView graphqlUrl={ADVERTISED_URL} />);
        await waitFor(() => expect(screen.getByTestId('graphiql-mock')).toHaveAttribute('data-has-schema', 'true'));

        await act(async () => {
            fireEvent.click(screen.getByTestId('graphiql-refetch'));
        });

        const alert = await screen.findByTestId('graphql-introspection-error');
        expect(alert).toHaveTextContent('The GraphQL endpoint could not be reached: Network down');
        expect(fetchMock).toHaveBeenCalledTimes(2);
    });

    it('keeps the apiml2 gateway prefix when it builds the same-origin endpoint', async () => {
        const fetchMock = installFetch().mockResolvedValue(jsonResponse(introspectionBody));

        render(<GraphQLView graphqlUrl={ADVERTISED_APIML2_URL} />);

        await waitFor(() => expect(screen.getByTestId('graphiql-mock')).toHaveAttribute('data-has-schema', 'true'));
        expect(fetchMock.mock.calls[0][0]).toEqual('http://localhost/apiml2/graphqlclient/api/v3/graphql');
    });

    it('shows a status while the schema is being introspected and clears it when the schema arrives', async () => {
        let resolveIntrospection: (response: Response) => void = () => {};
        installFetch().mockReturnValue(
            new Promise<Response>((resolve) => {
                resolveIntrospection = resolve;
            })
        );

        render(<GraphQLView graphqlUrl={ADVERTISED_URL} />);

        expect(screen.getByTestId('graphql-introspecting')).toHaveTextContent('Loading the GraphQL schema…');
        expect(screen.getByTestId('graphiql-mock')).toHaveAttribute('data-has-schema', 'false');

        await act(async () => {
            resolveIntrospection(jsonResponse(introspectionBody));
        });

        await waitFor(() => expect(screen.getByTestId('graphiql-mock')).toHaveAttribute('data-has-schema', 'true'));
        expect(screen.queryByTestId('graphql-introspecting')).not.toBeInTheDocument();
    });

    it('shows the introspection failure as an alert and retries it with a single new request', async () => {
        const fetchMock = installFetch()
            .mockRejectedValueOnce(new Error('Network down'))
            .mockResolvedValueOnce(jsonResponse(introspectionBody));

        render(<GraphQLView graphqlUrl={ADVERTISED_URL} />);

        const alert = await screen.findByTestId('graphql-introspection-error');
        expect(alert).toHaveTextContent('The GraphQL schema could not be loaded.');
        expect(alert).toHaveTextContent('The GraphQL endpoint could not be reached: Network down');
        expect(screen.getByTestId('graphiql-mock')).toHaveAttribute('data-has-schema', 'false');

        await act(async () => {
            fireEvent.click(screen.getByTestId('graphql-introspection-retry'));
        });

        await waitFor(() => expect(screen.getByTestId('graphiql-mock')).toHaveAttribute('data-has-schema', 'true'));
        expect(fetchMock).toHaveBeenCalledTimes(2);
        expect(screen.queryByTestId('graphql-introspection-error')).not.toBeInTheDocument();
    });

    it('reports the GraphQL errors of the introspection answer', async () => {
        installFetch().mockResolvedValue(jsonResponse({ errors: [{ message: 'Introspection is disabled' }] }));

        render(<GraphQLView graphqlUrl={ADVERTISED_URL} />);

        const alert = await screen.findByTestId('graphql-introspection-error');
        expect(alert).toHaveTextContent('The GraphQL schema could not be loaded. Introspection is disabled');
        expect(screen.getByTestId('graphql-introspection-retry')).toBeInTheDocument();
    });

    it('reports a non-JSON introspection answer instead of failing silently', async () => {
        installFetch().mockResolvedValue(textResponse('<html>Bad gateway</html>', 502));

        render(<GraphQLView graphqlUrl={ADVERTISED_URL} />);

        const alert = await screen.findByTestId('graphql-introspection-error');
        expect(alert).toHaveTextContent('The GraphQL endpoint answered with HTTP 502: <html>Bad gateway</html>');
    });

    it('refuses to call the endpoint when the advertised URL is not usable', () => {
        const fetchMock = installFetch();

        render(<GraphQLView graphqlUrl="   " />);

        const alert = screen.getByTestId('graphql-error');
        expect(alert).toHaveTextContent('This service advertises a GraphQL endpoint that is not a usable URL');
        expect(screen.queryByTestId('graphiql-mock')).not.toBeInTheDocument();
        expect(fetchMock).not.toHaveBeenCalled();
    });

    it('runs a query through GraphiQL against the same-origin endpoint', async () => {
        const fetchMock = installFetch()
            .mockResolvedValueOnce(jsonResponse(introspectionBody))
            .mockResolvedValueOnce(jsonResponse({ data: { hello: 'world' } }));

        render(<GraphQLView graphqlUrl={ADVERTISED_URL} />);
        await waitFor(() => expect(screen.getByTestId('graphiql-mock')).toHaveAttribute('data-has-schema', 'true'));

        await act(async () => {
            fireEvent.click(screen.getByTestId('graphiql-run'));
        });

        await waitFor(() => expect(screen.getByTestId('graphiql-result')).toHaveTextContent('"hello":"world"'));
        expect(fetchMock.mock.calls[1][0]).toEqual(ENDPOINT);
        expect(JSON.parse(fetchMock.mock.calls[1][1].body)).toEqual({ query: '{ hello }' });
    });

    it('returns the execution failure to the editor when the endpoint cannot be reached', async () => {
        installFetch()
            .mockResolvedValueOnce(jsonResponse(introspectionBody))
            .mockRejectedValueOnce(new Error('socket hang up'));

        render(<GraphQLView graphqlUrl={ADVERTISED_URL} />);
        await waitFor(() => expect(screen.getByTestId('graphiql-mock')).toHaveAttribute('data-has-schema', 'true'));

        await act(async () => {
            fireEvent.click(screen.getByTestId('graphiql-run'));
        });

        await waitFor(() =>
            expect(screen.getByTestId('graphiql-result')).toHaveTextContent(
                'The GraphQL endpoint could not be reached: socket hang up'
            )
        );
    });

    it('returns a non-JSON execution answer to the editor as a GraphQL error', async () => {
        installFetch()
            .mockResolvedValueOnce(jsonResponse(introspectionBody))
            .mockResolvedValueOnce(textResponse('upstream failed', 500));

        render(<GraphQLView graphqlUrl={ADVERTISED_URL} />);
        await waitFor(() => expect(screen.getByTestId('graphiql-mock')).toHaveAttribute('data-has-schema', 'true'));

        await act(async () => {
            fireEvent.click(screen.getByTestId('graphiql-run'));
        });

        await waitFor(() =>
            expect(screen.getByTestId('graphiql-result')).toHaveTextContent(
                'The GraphQL endpoint answered with HTTP 500: upstream failed'
            )
        );
    });
});
