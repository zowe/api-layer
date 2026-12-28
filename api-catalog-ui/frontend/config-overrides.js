/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
module.exports = {
    // react-scripts 5 generates a webpack-dev-server 4 configuration. webpack-dev-server 5 (which contains
    // the security fixes) removed `onBeforeSetupMiddleware`, `onAfterSetupMiddleware` and `https`,
    // so they are translated to `setupMiddlewares` and `server` here.
    devServer: (configFunction) => (proxy, allowedHost) => {
        const { onBeforeSetupMiddleware, onAfterSetupMiddleware, https, ...config } = configFunction(proxy, allowedHost);
        config.setupMiddlewares = (middlewares, devServer) => {
            if (onBeforeSetupMiddleware) {
                onBeforeSetupMiddleware(devServer);
            }
            if (onAfterSetupMiddleware) {
                // collect the middlewares registered by the "after" hook and append them to the chain
                const collector = { app: { use: (...args) => middlewares.push({ name: 'cra-after', middleware: args[args.length - 1] }) } };
                onAfterSetupMiddleware(collector);
            }
            return middlewares;
        };
        if (https) {
            config.server = { type: 'https', options: https === true ? {} : https };
        }
        return config;
    },
    webpack(config, env) {
        // New config, e.g. config.plugins.push...

        config.module.rules = [
            ...config.module.rules,
            {
                test: /\.html$/i,
                use: 'html-loader',
            },
            {
                resolve: {
                    fallback: { querystring: require.resolve('querystring-es3'), url: require.resolve('url/') },
                },
            },
        ];

        return config;
    },
    jest: (config) => {
        config.transformIgnorePatterns = ['/node_modules/?!(swagger-ui-react|swagger-client|react-syntax-highlighter)'];
        config.resolver = '<rootDir>/jest-resolver.cjs';
        config.collectCoverageFrom = [
            'src/App.{jsx,js}',
            'src/**/*.{jsx,js}',
            'src/**/reducers/*.{jsx,js}',
            '!src/index.js',
            '!src/responsive-tests/**',
            '!cypress/*',
        ];
        config.moduleNameMapper = {
            '^#apg-lite$': '<rootDir>/node_modules/apg-lite/lib/parser.js',
            '^#swagger-ui$': '<rootDir>/node_modules/swagger-ui-react/swagger-ui.js',
            '^#buffer':
                '<rootDir>/node_modules/@swagger-api/apidom-reference/src/util/polyfills/buffer/standard-import.cjs',
            '@swagger-api/apidom-reference/configuration/empty':
                '<rootDir>/node_modules/@swagger-api/apidom-reference/src/configuration/empty.cjs',
            '@swagger-api/apidom-reference/parse/parsers/binary':
                '<rootDir>/node_modules/@swagger-api/apidom-reference/src/parse/parsers/binary/index-node.cjs',
            '@swagger-api/apidom-reference/resolve/strategies/openapi-3-1':
                '<rootDir>/node_modules/@swagger-api/apidom-reference/src/resolve/strategies/openapi-3-1/index.cjs',
            '@swagger-api/apidom-reference/dereference/strategies/openapi-3-1':
                '<rootDir>/node_modules/@swagger-api/apidom-reference/src/dereference/strategies/openapi-3-1/index.cjs',
        };
        return config;
    },
};
