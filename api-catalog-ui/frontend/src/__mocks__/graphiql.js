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

/**
 * Stand-in for the real GraphiQL package: it renders what the editor receives (schema presence,
 * default query) and lets a test run one query through the fetcher it was handed.
 */
function GraphiQL(props) {
    const [result, setResult] = React.useState(null);
    const queryType =
        props.schema && typeof props.schema.getQueryType === 'function' ? props.schema.getQueryType() : null;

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
            'data-has-schema': props.schema ? 'true' : 'false',
            'data-query-type': queryType ? queryType.name : '',
        },
        React.createElement('p', { 'data-testid': 'graphiql-default-query' }, props.defaultQuery),
        React.createElement('button', { type: 'button', 'data-testid': 'graphiql-run', onClick: run }, 'Run query'),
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
