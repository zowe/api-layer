/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { createElement, Fragment } from 'react';
import type { ComponentType } from 'react';
import ExplorerLayout from './ExplorerLayout';
import ExplorerRequestCode from './ExplorerRequestCode';
import type { ExplorerRequestCodeProps } from './ExplorerRequestCode';

/** Swagger UI's snippet tabs under the live response give way to the request code (E13). */
function HiddenRequestSnippets() {
    return null;
}

/**
 * Puts the request code in front of Swagger UI's `responses` component. Only the Try it out sheet
 * renders Swagger UI's operation (and so its responses), so the code sits between Execute / Clear
 * and the live server response there. The component receives Swagger UI's whole system as props.
 */
export function withRequestCode(Original: ComponentType<Record<string, unknown>>) {
    function ResponsesWithRequestCode(props: Record<string, unknown>) {
        return createElement(
            Fragment,
            null,
            createElement(ExplorerRequestCode, props as unknown as ExplorerRequestCodeProps),
            createElement(Original, props)
        );
    }
    return ResponsesWithRequestCode;
}

/**
 * Swagger UI plugin of the OpenAPI Explorer (E1): registers the `ExplorerLayout` component the
 * `layout` prop selects, and keeps the try-it-out allowance Swagger UI asks `allowTryItOutFor` for.
 * The plugin object is created once, so every service document uses the same layout component; the
 * service view it shows comes from `ExplorerViewContext` provided around Swagger UI. It also adds
 * the request code of the Try it out sheet and turns Swagger UI's own snippet tabs off (E13).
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
        RequestSnippets: HiddenRequestSnippets,
    },
    wrapComponents: {
        responses: withRequestCode,
    },
};
