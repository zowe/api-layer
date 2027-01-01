/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import type { ComponentType } from 'react';

/**
 * The parts of Swagger UI's own system (`getSystem()`) the Explorer reads (E1). Swagger UI hands
 * every layout component its bound selectors, actions and component registry; these interfaces
 * describe only what the Explorer touches, so the layout, the operation detail, the responses
 * view and the schemas view all speak the same, minimal contract.
 */

export interface SwaggerInfo {
    get?: (field: string) => unknown;
}

export interface SwaggerSpecSelectors {
    info?: () => SwaggerInfo | undefined;
    taggedOperations?: () => unknown;
    specJson?: () => unknown;
    servers?: () => { size?: number } | undefined;
    schemes?: () => { size?: number } | undefined;
    securityDefinitions?: () => unknown;
    specResolvedSubtree?: (path: unknown[]) => unknown;
    isOAS3?: () => boolean;
}

export interface SwaggerSpecActions {
    requestResolvedSubtree?: (path: unknown[]) => void;
}

export interface SwaggerAuthActions {
    showDefinitions?: (definitions: unknown) => void;
}

export interface SwaggerAuthSelectors {
    definitionsToAuthorize?: () => unknown;
    shownDefinitions?: () => unknown;
}

export interface SwaggerLayoutActions {
    show?: (thing: unknown, shown: boolean) => void;
}

export interface SwaggerLayoutSelectors {
    isShown?: (thing: unknown, fallback?: boolean) => boolean;
}

export interface SwaggerFn {
    /** Swagger UI's own sample generator; returns the example text for a schema and media type. */
    getSampleSchema?: (
        schema: unknown,
        contentType?: string,
        options?: Record<string, unknown>,
        example?: unknown
    ) => unknown;
    inferSchema?: (schema: unknown) => unknown;
}

/** Swagger UI's `immutable` module, injected into every system component as `Im`. */
export interface SwaggerImmutable {
    fromJS?: (value: unknown) => unknown;
    List?: (values: unknown[]) => unknown;
}

export interface SwaggerSystemProps {
    specSelectors: SwaggerSpecSelectors;
    specActions?: SwaggerSpecActions;
    getComponent: (name: string, container?: boolean) => ComponentType<Record<string, unknown>> | null;
    authActions?: SwaggerAuthActions;
    authSelectors?: SwaggerAuthSelectors;
    getConfigs?: () => Record<string, unknown>;
    layoutActions?: SwaggerLayoutActions;
    layoutSelectors?: SwaggerLayoutSelectors;
    fn?: SwaggerFn;
    Im?: SwaggerImmutable;
}

/** The `system` bundle the layout passes to the detail components it renders. */
export type ExplorerSystem = SwaggerSystemProps;

/** Plain JavaScript view of an Immutable value (Swagger UI stores its spec as Immutable maps). */
export function plain<T = unknown>(value: unknown): T | undefined {
    if (value === null || value === undefined) {
        return undefined;
    }
    const { toJS } = value as { toJS?: unknown };
    if (typeof toJS === 'function') {
        return (value as { toJS: () => T }).toJS();
    }
    return value as T;
}

/** Read a nested value from an Immutable map or a plain object with the same `get` chain. */
export function immutableGetIn(value: unknown, path: string[]): unknown {
    let current: unknown = value;
    path.forEach((key) => {
        if (current === null || current === undefined) {
            current = undefined;
            return;
        }
        const getter = (current as { get?: unknown }).get;
        current =
            typeof getter === 'function'
                ? (current as { get: (name: string) => unknown }).get(key)
                : (current as Record<string, unknown>)[key];
    });
    return current;
}
