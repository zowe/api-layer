/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

const React = require('react');
const { buildClientSchema, getIntrospectionQuery } = require('graphql/utilities');

const INTROSPECTION_REQUEST = {
    query: getIntrospectionQuery(),
    operationName: 'IntrospectionQuery',
};

function describeSchema(schema) {
    if (!schema) {
        return { hasSchema: false, queryType: '' };
    }
    const queryType = typeof schema.getQueryType === 'function' ? schema.getQueryType() : null;
    return { hasSchema: true, queryType: queryType ? queryType.name : '' };
}

function describeIntrospectionResult(value) {
    if (!value || !value.data || !value.data.__schema) {
        return { hasSchema: false, queryType: '' };
    }
    try {
        return describeSchema(buildClientSchema(value.data));
    } catch {
        return { hasSchema: false, queryType: '' };
    }
}

/**
 * Stand-in for the real GraphiQL package. Like the package, it introspects the endpoint through the
 * fetcher once on mount when no `schema` is handed to it, builds the client schema from that answer,
 * and its "Re-fetch GraphQL schema" control runs that introspection again. A `schema` prop (`null`
 * or a schema) switches both off.
 *
 * It also renders what the editor received (schema presence, default query) and lets a test run one
 * query through the fetcher.
 */
function GraphiQL(props) {
    const [result, setResult] = React.useState(null);
    const ownsSchema = props.schema === undefined;
    const [introspected, setIntrospected] = React.useState({ hasSchema: false, queryType: '' });
    const schemaState = ownsSchema ? introspected : describeSchema(props.schema);

    const refetch = React.useCallback(() => {
        if (!ownsSchema) {
            return;
        }
        Promise.resolve()
            .then(() => props.fetcher(INTROSPECTION_REQUEST))
            .then((value) => setIntrospected(describeIntrospectionResult(value)))
            .catch(() => setIntrospected({ hasSchema: false, queryType: '' }));
    }, [ownsSchema, props.fetcher]);

    React.useEffect(() => {
        if (ownsSchema) {
            refetch();
        }
    }, [ownsSchema, refetch]);

    const run = () => {
        Promise.resolve()
            .then(() => props.fetcher({ query: '{ hello }' }))
            .then((value) => setResult(JSON.stringify(value)))
            .catch((error) => setResult(JSON.stringify({ rejected: error.message })));
    };

    return React.createElement(
        'div',
        {
            'data-testid': 'graphiql-mock',
            'data-has-schema': schemaState.hasSchema ? 'true' : 'false',
            'data-query-type': schemaState.queryType,
        },
        React.createElement('p', { 'data-testid': 'graphiql-default-query' }, props.defaultQuery),
        React.createElement('button', { type: 'button', 'data-testid': 'graphiql-run', onClick: run }, 'Run query'),
        React.createElement(
            'button',
            { type: 'button', 'data-testid': 'graphiql-refetch', onClick: refetch },
            'Re-fetch GraphQL schema'
        ),
        result === null ? null : React.createElement('pre', { 'data-testid': 'graphiql-result' }, result)
    );
}
GraphiQL.displayName = 'GraphiQL';

function GraphiQLLogo() {
    return null;
}
GraphiQLLogo.displayName = 'GraphiQL.Logo';
GraphiQL.Logo = GraphiQLLogo;

function GraphiQLToolbar() {
    return null;
}
GraphiQLToolbar.displayName = 'GraphiQL.Toolbar';
GraphiQL.Toolbar = GraphiQLToolbar;

function GraphiQLFooter() {
    return null;
}
GraphiQLFooter.displayName = 'GraphiQL.Footer';
GraphiQL.Footer = GraphiQLFooter;

module.exports = { GraphiQL };
