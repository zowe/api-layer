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
 * Type declarations for the parts of `js-yaml` 4 the onboarding wizard uses.
 *
 * `js-yaml` 4 has no unsafe loader: `load` accepts only a schema of data types (the wizard passes
 * `JSON_SCHEMA`, which yields plain JSON values and never constructs classes or reads timestamps),
 * so no constructor can be selected from a file.
 */
declare module 'js-yaml' {
    export const JSON_SCHEMA: unknown;
    export const DEFAULT_SCHEMA: unknown;

    export interface LoadOptions {
        schema?: unknown;
        filename?: string;
        json?: boolean;
    }

    export interface DumpOptions {
        schema?: unknown;
        noRefs?: boolean;
        lineWidth?: number;
        indent?: number;
    }

    export function load(input: string, options?: LoadOptions): unknown;
    export function dump(value: unknown, options?: DumpOptions): string;
}
