/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

/**
 * The Jest version bundled with react-scripts does not understand the `exports` field of package.json.
 * Recent versions of swagger-ui-react depend on packages that are reachable only through it, so the
 * resolution falls back to Node.js's own resolver (CommonJS conditions) when the default one fails.
 */
module.exports = (request, options) => {
    try {
        return options.defaultResolver(request, options);
    } catch (defaultError) {
        try {
            return require.resolve(request, { paths: [options.basedir] });
        } catch (e) {
            throw defaultError;
        }
    }
};
