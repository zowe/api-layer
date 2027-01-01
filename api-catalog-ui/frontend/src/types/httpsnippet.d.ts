/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

/*
 * Type declarations for the parts of `httpsnippet` 2 the Try it out request code uses: a HAR 1.2
 * request in, the code of one target / client out (`false` when the target is unknown). The
 * constructor validates the request and throws when it is not a valid HAR request.
 */
declare module 'httpsnippet' {
    export interface HarRequest {
        method: string;
        url: string;
        httpVersion?: string;
        headers?: Array<{ name: string; value: string }>;
        queryString?: Array<{ name: string; value: string }>;
        cookies?: Array<{ name: string; value: string }>;
        headersSize?: number;
        bodySize?: number;
        postData?: {
            mimeType: string;
            text?: string;
            params?: Array<{ name: string; value?: string; fileName?: string }>;
        };
    }

    export default class HTTPSnippet {
        constructor(request: HarRequest);

        convert(target: string, client?: string): string | string[] | false;
    }
}
