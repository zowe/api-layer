/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import ExplorerLayout from './ExplorerLayout';

/**
 * Swagger UI plugin of the OpenAPI Explorer (E1): registers the `ExplorerLayout` component the
 * `layout` prop selects, and keeps the try-it-out allowance Swagger UI asks `allowTryItOutFor` for.
 * The plugin object is created once, so every service document uses the same layout component; the
 * service view it shows comes from `ExplorerViewContext` provided around Swagger UI.
 */
export const ExplorerPlugin = {
    statePlugins: {
        spec: {
            wrapSelectors: {
                allowTryItOutFor: () => () => true,
            },
        },
    },
    components: {
        ExplorerLayout,
    },
};
