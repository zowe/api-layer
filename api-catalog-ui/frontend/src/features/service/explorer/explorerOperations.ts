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
 * Pure helpers of the OpenAPI Explorer (F15): the operation model the navigation column lists,
 * the URL key of an operation, the search/method filters and the schema names of the Schemas tab.
 * Swagger UI's spec selectors provide the data; everything here is plain and unit-testable.
 */

/** HTTP methods Swagger UI treats as operations. */
export const OPERATION_METHODS = ['get', 'put', 'post', 'delete', 'options', 'head', 'patch', 'trace'];

export interface ExplorerOperation {
    /** URL key (E4): the operationId, or `<METHOD> <path>` for an operation without one. */
    key: string;
    /** Swagger UI's own id of the operation (`<method>-<path>`). */
    id: string;
    tag: string;
    /** Lower-case HTTP method as the document spells it. */
    method: string;
    path: string;
    summary: string;
    description: string;
    operationId: string;
    /** Security requirements the operation declares itself (plain); undefined when it declares none. */
    security: unknown;
    /** True when the document marks the operation as deprecated. */
    deprecated: boolean;
    /** The operation exactly as the document declares it (plain), before Swagger UI resolves it. */
    document: Record<string, unknown> | undefined;
    specPath: unknown;
    /** Immutable map Swagger UI's OperationContainer expects as `op`. */
    node: unknown;
}

export interface ExplorerGroup {
    tag: string;
    operations: ExplorerOperation[];
}

export interface ExplorerFilters {
    phrase?: string;
    method?: string;
}

function text(value: unknown): string {
    return typeof value === 'string' ? value : '';
}

function plainValue(value: unknown): unknown {
    if (value !== null && value !== undefined && typeof (value as { toJS?: unknown }).toJS === 'function') {
        return (value as { toJS: () => unknown }).toJS();
    }
    return value;
}

function operationField(operation: unknown, field: string): unknown {
    if (operation !== null && typeof operation === 'object') {
        if (typeof (operation as { get?: unknown }).get === 'function') {
            return plainValue((operation as { get: (key: string) => unknown }).get(field));
        }
        return (operation as Record<string, unknown>)[field];
    }
    return undefined;
}

function asDocument(operation: unknown): Record<string, unknown> | undefined {
    const value = plainValue(operation);
    return value !== null && typeof value === 'object' && !Array.isArray(value)
        ? (value as Record<string, unknown>)
        : undefined;
}

function operationValue(operation: unknown, field: string): string {
    return text(operationField(operation, field));
}

/**
 * Key an operation by its `operationId`, or by `<METHOD> <path>` when the document declares none.
 * `collectOperations` makes the keys of one document unique: a document may repeat an
 * `operationId` (invalid OpenAPI, but served by real services), and two operations of the same
 * list must never share a React key or a `?op=` key.
 */
export function operationKey(method: string, path: string, operationId?: string | null): string {
    const explicit = typeof operationId === 'string' ? operationId.trim() : '';
    return explicit !== '' ? explicit : `${method.toUpperCase()} ${path}`;
}

/**
 * The key of the next operation of a document: the first occurrence of a key keeps it, so
 * `?op=<operationId>` still resolves deterministically to the first occurrence; a repeated key
 * falls back to `<METHOD> <path>` (the key an operation without an operationId already uses),
 * and a collision even there gets a numeric suffix.
 */
function uniqueOperationKey(operation: ExplorerOperation, used: Set<string>): string {
    if (!used.has(operation.key)) {
        return operation.key;
    }
    const fallback = `${operation.method.toUpperCase()} ${operation.path}`;
    if (!used.has(fallback)) {
        return fallback;
    }
    let suffix = 2;
    while (used.has(`${fallback} (${suffix})`)) {
        suffix += 1;
    }
    return `${fallback} (${suffix})`;
}

/**
 * The operation key Swagger UI's `OperationContainer` uses for an operation's own layout state
 * (`operations.<tag>.<id>.try-it-out`): the document's operationId, else `opId()`'s
 * `<method><sanitized path>` fallback (`\W` replaced with `_`). The Explorer enables the
 * try-it-out state of the sheet's operation under the same key.
 */
export function layoutOperationId(operation: Pick<ExplorerOperation, 'method' | 'path' | 'operationId'>): string {
    if (operation.operationId !== '') {
        return operation.operationId;
    }
    return `${operation.method}${operation.path.replace(/\W/gi, '_')}`;
}

/** Row/heading text of an operation: summary, then operationId, then `METHOD path`. */
export function operationLabel(
    operation: Pick<ExplorerOperation, 'summary' | 'operationId' | 'method' | 'path'>
): string {
    if (operation.summary !== '') {
        return operation.summary;
    }
    if (operation.operationId !== '') {
        return operation.operationId;
    }
    return `${operation.method.toUpperCase()} ${operation.path}`;
}

/** Operation ids (`<method>-<path>`) in document order, so the navigation keeps the document's order. */
export function documentOperationOrder(specJson: unknown): Map<string, number> {
    const order = new Map<string, number>();
    const paths =
        specJson !== null && typeof specJson === 'object' && typeof (specJson as { get?: unknown }).get === 'function'
            ? (specJson as { get: (key: string) => unknown }).get('paths')
            : undefined;
    if (paths === null || paths === undefined || typeof (paths as { forEach?: unknown }).forEach !== 'function') {
        return order;
    }
    let index = 0;
    (paths as { forEach: (fn: (value: unknown, key: string) => void) => void }).forEach((pathItem, pathName) => {
        if (
            pathItem === null ||
            pathItem === undefined ||
            typeof (pathItem as { forEach?: unknown }).forEach !== 'function'
        ) {
            return;
        }
        (pathItem as { forEach: (fn: (value: unknown, key: string) => void) => void }).forEach((_value, method) => {
            if (!OPERATION_METHODS.includes(method)) {
                return;
            }
            order.set(`${method}-${pathName}`, index);
            index += 1;
        });
    });
    return order;
}

function toOperation(node: unknown, tag: string): ExplorerOperation | null {
    if (node === null || typeof node !== 'object') {
        return null;
    }
    const get = (field: string): unknown =>
        typeof (node as { get?: unknown }).get === 'function'
            ? (node as { get: (key: string) => unknown }).get(field)
            : undefined;
    const method = text(get('method')).toLowerCase();
    const path = text(get('path'));
    if (method === '' || path === '' || !OPERATION_METHODS.includes(method)) {
        return null;
    }
    const operation = get('operation');
    const operationId = operationValue(operation, 'operationId');
    return {
        key: operationKey(method, path, operationId),
        id: text(get('id')) || `${method}-${path}`,
        tag,
        method,
        path,
        summary: operationValue(operation, 'summary'),
        description: operationValue(operation, 'description'),
        operationId,
        security: operationField(operation, 'security'),
        deprecated: operationField(operation, 'deprecated') === true,
        document: asDocument(operation),
        specPath: get('specPath'),
        node,
    };
}

/**
 * Flatten Swagger UI's `taggedOperations()` into the navigation model, ordered the way the
 * document declares its paths and operations (Swagger UI sorts tags alphabetically when no sorter
 * is configured, so the order is rebuilt from the raw document instead of the tagged map).
 */
export function collectOperations(taggedOperations: unknown, specJson: unknown): ExplorerOperation[] {
    const order = documentOperationOrder(specJson);
    const collected: Array<{ position: number; sequence: number; operation: ExplorerOperation }> = [];
    let sequence = 0;
    if (
        taggedOperations !== null &&
        taggedOperations !== undefined &&
        typeof (taggedOperations as { forEach?: unknown }).forEach === 'function'
    ) {
        (taggedOperations as { forEach: (fn: (value: unknown, key: string) => void) => void }).forEach(
            (tagObject, tag) => {
                const operations =
                    tagObject !== null &&
                    typeof tagObject === 'object' &&
                    typeof (tagObject as { get?: unknown }).get === 'function'
                        ? (tagObject as { get: (key: string) => unknown }).get('operations')
                        : undefined;
                if (
                    operations === null ||
                    operations === undefined ||
                    typeof (operations as { forEach?: unknown }).forEach !== 'function'
                ) {
                    return;
                }
                (operations as { forEach: (fn: (value: unknown) => void) => void }).forEach((node) => {
                    const operation = toOperation(node, tag);
                    if (operation === null) {
                        return;
                    }
                    const position = order.has(operation.id)
                        ? (order.get(operation.id) as number)
                        : Number.MAX_SAFE_INTEGER;
                    collected.push({ position, sequence, operation });
                    sequence += 1;
                });
            }
        );
    }
    collected.sort((left, right) => left.position - right.position || left.sequence - right.sequence);
    const usedKeys = new Set<string>();
    return collected.map((entry) => {
        const key = uniqueOperationKey(entry.operation, usedKeys);
        usedKeys.add(key);
        return key === entry.operation.key ? entry.operation : { ...entry.operation, key };
    });
}

/** Search semantics of the AdvancedFilterPlugin (`filterApis.js`): path, summary, description, tag, operationId. */
export function matchesSearch(operation: ExplorerOperation, phrase: string): boolean {
    const needle = phrase.trim().toLowerCase();
    if (needle === '') {
        return true;
    }
    return [operation.path, operation.summary, operation.description, operation.tag, operation.operationId].some(
        (value) => value.toLowerCase().includes(needle)
    );
}

export function filterOperations(operations: ExplorerOperation[], filters: ExplorerFilters): ExplorerOperation[] {
    const phrase = filters.phrase ?? '';
    const method = (filters.method ?? '').toLowerCase();
    return operations.filter(
        (operation) => (method === '' || operation.method === method) && matchesSearch(operation, phrase)
    );
}

/** Group the (filtered) operations by tag, keeping the order they appear in. */
export function groupOperations(operations: ExplorerOperation[]): ExplorerGroup[] {
    const groups: ExplorerGroup[] = [];
    const byTag = new Map<string, ExplorerGroup>();
    operations.forEach((operation) => {
        let group = byTag.get(operation.tag);
        if (group === undefined) {
            group = { tag: operation.tag, operations: [] };
            byTag.set(operation.tag, group);
            groups.push(group);
        }
        group.operations.push(operation);
    });
    return groups;
}

/** Methods present in the (filtered by nothing else) operation list, in the standard method order. */
export function availableMethods(operations: ExplorerOperation[]): string[] {
    const present = new Set(operations.map((operation) => operation.method));
    return OPERATION_METHODS.filter((method) => present.has(method));
}

/** Schema names of the Schemas tab: OAS 3 `components.schemas`, else Swagger 2 `definitions`. */
export function collectSchemas(specJson: unknown): string[] {
    const get = (value: unknown, field: string): unknown =>
        value !== null && typeof value === 'object' && typeof (value as { get?: unknown }).get === 'function'
            ? (value as { get: (key: string) => unknown }).get(field)
            : undefined;
    const componentsSchemas = get(get(specJson, 'components'), 'schemas');
    const definitions = get(specJson, 'definitions');
    const source = componentsSchemas !== undefined && componentsSchemas !== null ? componentsSchemas : definitions;
    if (source === null || source === undefined || typeof (source as { keySeq?: unknown }).keySeq !== 'function') {
        return [];
    }
    const keys = (source as { keySeq: () => { toArray: () => unknown[] } }).keySeq().toArray();
    return keys.map((name) => String(name));
}

/**
 * The Explorer format label (Q8): `OpenAPI <openapi>` or `Swagger <swagger>`, taken from the
 * document. Never prefixed with a version-colon label — the label names the document format, not
 * an API version.
 */
export function documentFormat(specData: unknown): string {
    if (specData === null || typeof specData !== 'object') {
        return '';
    }
    const record = specData as Record<string, unknown>;
    if (typeof record.openapi === 'string' && record.openapi !== '') {
        return `OpenAPI ${record.openapi}`;
    }
    if (typeof record.swagger === 'string' && record.swagger !== '') {
        return `Swagger ${record.swagger}`;
    }
    return '';
}
