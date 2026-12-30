/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

declare module 'swagger-ui-react' {
    import type { FunctionComponent } from 'react';

    export interface SwaggerUIProps {
        [key: string]: unknown;
    }

    export type SwaggerUIComponent = FunctionComponent<SwaggerUIProps> & {
        presets: { apis: unknown[] };
    };

    const SwaggerUI: SwaggerUIComponent;
    export default SwaggerUI;
}
