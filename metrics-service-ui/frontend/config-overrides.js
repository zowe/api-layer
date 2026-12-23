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
};
