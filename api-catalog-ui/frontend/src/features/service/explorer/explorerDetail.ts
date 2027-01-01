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
 * Pure helpers of the OpenAPI Explorer operation detail (F16, E5-E7). They read the resolved
 * operation subtree and the document Swagger UI resolved for us and turn them into the rows the
 * detail renders: parameter rows, the request body model, the responses by status code, the
 * authentication requirements and the schemas an operation uses. No `$ref` resolution, no
 * OpenAPI parsing and no network access happens here — Swagger UI already resolved both inputs.
 */

export interface SecuritySchemeDefinition {
    type?: string;
    scheme?: string;
    name?: string;
    in?: string;
    bearerFormat?: string;
}

export type SecuritySchemeMap = Record<string, SecuritySchemeDefinition | undefined>;

export interface ParameterRow {
    name: string;
    /** `path`, `query`, `header`, `cookie`, `formData` … */
    location: string;
    type: string;
    required: boolean;
    description: string;
}

export interface SchemaField {
    name: string;
    type: string;
    required: boolean;
    description: string;
    depth: number;
}

export interface BodyContent {
    mediaType: string;
    /** The resolved schema, or null when the document declares no schema for this body. */
    schema: unknown | null;
    /** The example the document itself declares, when it declares one. */
    example?: unknown;
}

export interface RequestBodyView {
    description: string;
    required: boolean;
    /** Name of the Swagger 2 body parameter; empty for an OpenAPI 3 request body. */
    name: string;
    contents: BodyContent[];
}

export interface ResponseView {
    status: string;
    description: string;
    /** Media types the document declares for this response. */
    mediaTypes: string[];
    /** One entry per media type that carries a schema or an example; empty = no response body. */
    bodies: BodyContent[];
}

function asRecord(value: unknown): Record<string, unknown> | undefined {
    if (value === null || typeof value !== 'object' || Array.isArray(value)) {
        return undefined;
    }
    return value as Record<string, unknown>;
}

function text(value: unknown): string {
    return typeof value === 'string' ? value : '';
}

export function stringList(value: unknown): string[] {
    if (!Array.isArray(value)) {
        return [];
    }
    return value.filter((entry): entry is string => typeof entry === 'string' && entry !== '');
}

/**
 * Name of the component schema a `$ref` or a resolved `$$ref` points at. Swagger UI's resolved
 * references carry the full URL in front of the fragment (`http://host/#/components/schemas/X`),
 * the raw document's `$ref` starts with `#/`; both name `X`.
 */
export function schemaNameFromRef(ref: unknown): string {
    const value = text(ref);
    if (value === '') {
        return '';
    }
    const match = /(?:components\/schemas|definitions)\/([^/]+)\/?$/.exec(value);
    if (match === null) {
        return '';
    }
    const raw = match[1].replace(/~1/g, '/').replace(/~0/g, '~');
    try {
        return decodeURIComponent(raw);
    } catch {
        return raw;
    }
}

/** Type label of a schema: `string`, `integer($int32)`, `array[Widget]`, the schema name for objects. */
export function schemaTypeLabel(schema: unknown): string {
    const record = asRecord(schema);
    if (record === undefined) {
        return '';
    }
    const name = schemaNameFromRef(record.$$ref) || schemaNameFromRef(record.$ref);
    const rawType = record.type;
    let label = '';
    if (typeof rawType === 'string') {
        label = rawType;
    } else if (Array.isArray(rawType)) {
        label = rawType.map(String).join(' | ');
    }
    if (label === '') {
        if (record.properties !== undefined) {
            label = 'object';
        } else if (record.items !== undefined) {
            label = 'array';
        }
    }
    if (label === 'array' && record.items !== undefined) {
        const item = schemaTypeLabel(record.items);
        if (item !== '') {
            label = `array[${item}]`;
        }
    } else if (name !== '' && (label === '' || label === 'object')) {
        label = name;
    }
    const format = text(record.format);
    if (format !== '' && label !== '') {
        label = `${label}(${format})`;
    }
    return label;
}

/**
 * Flatten the object schema into the field rows the detail shows: every property with its type, the
 * `required` marker of its parent and its description; nested objects and arrays of objects are
 * indented up to `maxDepth` levels.
 */
export function schemaFields(schema: unknown, maxDepth = 2): SchemaField[] {
    const fields: SchemaField[] = [];
    const collect = (node: unknown, prefix: string, depth: number): void => {
        const record = asRecord(node);
        if (record === undefined || depth > maxDepth) {
            return;
        }
        const required = stringList(record.required);
        const properties = asRecord(record.properties);
        if (properties !== undefined) {
            Object.keys(properties).forEach((key) => {
                const property = asRecord(properties[key]);
                fields.push({
                    name: `${prefix}${key}`,
                    type: schemaTypeLabel(properties[key]),
                    required: required.includes(key),
                    description: text(property?.description),
                    depth,
                });
                const nested = asRecord(property?.properties);
                const propertyItems = asRecord(property?.items);
                if (nested !== undefined) {
                    collect(property, `${prefix}${key}.`, depth + 1);
                } else if (propertyItems !== undefined && asRecord(propertyItems.properties) !== undefined) {
                    collect(propertyItems, `${prefix}${key}[].`, depth + 1);
                }
            });
            return;
        }
        const items = asRecord(record.items);
        if (items !== undefined) {
            collect(items, prefix, depth);
        }
    };
    collect(schema, '', 0);
    return fields;
}

/** Names of every schema referenced by a `$ref` or a resolved `$$ref` anywhere inside `value`. */
export function referencedSchemaNames(value: unknown): string[] {
    const names = new Set<string>();
    const walk = (node: unknown, depth: number): void => {
        if (depth > 40 || node === null || typeof node !== 'object') {
            return;
        }
        if (Array.isArray(node)) {
            node.forEach((entry) => walk(entry, depth + 1));
            return;
        }
        const record = node as Record<string, unknown>;
        const name = schemaNameFromRef(record.$ref) || schemaNameFromRef(record.$$ref);
        if (name !== '') {
            names.add(name);
        }
        Object.keys(record).forEach((key) => {
            if (key !== '$ref' && key !== '$$ref') {
                walk(record[key], depth + 1);
            }
        });
    };
    walk(value, 0);
    return Array.from(names);
}

/**
 * True when the operation's request body or one of its responses references `schemaName` (E7
 * "Used by"), directly or through another schema declaration: `definitions` (Swagger 2) or
 * `components.schemas` (OpenAPI 3) holds the declarations used to follow those references. The
 * walk keeps a visited set, so schema cycles end the search. Parameters and descriptions do not
 * count.
 */
export function operationReferencesSchema(
    operation: unknown,
    schemaName: string,
    definitions?: Record<string, unknown>
): boolean {
    const record = asRecord(operation);
    if (record === undefined) {
        return false;
    }
    const parameters = Array.isArray(record.parameters) ? record.parameters : [];
    const bodyParameters = parameters
        .map((parameter) => asRecord(parameter))
        .filter((parameter): parameter is Record<string, unknown> => parameter !== undefined && parameter.in === 'body')
        .map((parameter) => parameter.schema);
    const pending = referencedSchemaNames([record.requestBody, record.responses, bodyParameters]);
    const visited = new Set<string>();
    while (pending.length > 0) {
        const name = pending.pop() as string;
        if (name === schemaName) {
            return true;
        }
        if (!visited.has(name)) {
            visited.add(name);
            const definition = definitions === undefined ? undefined : asRecord(definitions[name]);
            if (definition !== undefined) {
                referencedSchemaNames(definition).forEach((referenced) => {
                    if (!visited.has(referenced)) {
                        pending.push(referenced);
                    }
                });
            }
        }
    }
    return false;
}

/**
 * The security requirements that apply to an operation: its own `security` when it declares one
 * (an empty list marks the operation public), otherwise the document's.
 */
export function securityRequirements(operationSecurity: unknown, documentSecurity: unknown): unknown {
    if (operationSecurity !== undefined) {
        return operationSecurity;
    }
    return documentSecurity;
}

/** One label for a security scheme: what a caller has to send to use the operation. */
export function securitySchemeLabel(name: string, scheme: SecuritySchemeDefinition | undefined): string {
    if (scheme === undefined || scheme === null) {
        return name;
    }
    switch (scheme.type) {
        case 'http': {
            const kind = text(scheme.scheme).toLowerCase();
            if (kind === 'basic') {
                return 'Basic authentication';
            }
            if (kind === 'bearer') {
                return 'Bearer token';
            }
            return `HTTP ${kind === '' ? '' : `${kind} `}authentication`.replace(/\s+/g, ' ').trim();
        }
        case 'apiKey': {
            if (text(scheme.in).toLowerCase() === 'cookie') {
                return 'Cookie';
            }
            const keyName = text(scheme.name);
            return keyName === '' ? 'API key' : `API key ${keyName}`;
        }
        case 'oauth2':
            return 'OAuth 2';
        case 'openIdConnect':
            return 'OpenID Connect';
        case 'clientTLS':
        case 'mutualTLS':
            return 'Client certificate';
        default:
            return name;
    }
}

/**
 * One entry per security alternative (the requirements array is a list of OR alternatives, each
 * requirement's schemes are AND-ed). `[{CookieAuth: []}, {Bearer: []}]` gives
 * `['Cookie', 'Bearer token']`, which the detail joins into "Cookie or bearer token".
 */
export function authenticationAlternatives(security: unknown, schemes: SecuritySchemeMap | undefined): string[] {
    if (!Array.isArray(security)) {
        return [];
    }
    const labels: string[] = [];
    security.forEach((requirement) => {
        const record = asRecord(requirement);
        if (record === undefined) {
            return;
        }
        const names = Object.keys(record);
        if (names.length === 0) {
            labels.push('No authentication');
            return;
        }
        const label = names
            .map((name) => securitySchemeLabel(name, schemes === undefined ? undefined : schemes[name]))
            .join(' + ');
        if (!labels.includes(label)) {
            labels.push(label);
        }
    });
    return labels;
}

/**
 * One label for the authentication row: the alternatives of the operation joined with "or" (only
 * the first one keeps its capital), e.g. `['Cookie', 'Bearer token']` gives "Cookie or bearer token".
 */
export function authenticationLabel(alternatives: string[]): string {
    return alternatives
        .map((label, position) => (position === 0 ? label : label.charAt(0).toLowerCase() + label.slice(1)))
        .join(' or ');
}

function explicitExample(entry: Record<string, unknown>): unknown {
    if (entry.example !== undefined) {
        return entry.example;
    }
    const examples = asRecord(entry.examples);
    if (examples === undefined) {
        return undefined;
    }
    const first = Object.keys(examples)[0];
    const named = asRecord(examples[first]);
    return named === undefined ? undefined : named.value;
}

/**
 * Parameter rows of the detail: `name · type · in · Required · description`. A Swagger 2 body
 * parameter is not a parameter row — it is the request body (see `requestBodyView`). Swagger 2
 * `formData` parameters (form fields and file uploads) are parameter rows with `in = formData`.
 */
export function parameterRows(parameters: unknown): ParameterRow[] {
    if (!Array.isArray(parameters)) {
        return [];
    }
    const rows: ParameterRow[] = [];
    parameters.forEach((parameter) => {
        const record = asRecord(parameter);
        if (record === undefined || record.in === 'body') {
            return;
        }
        rows.push({
            name: text(record.name),
            location: text(record.in),
            type: schemaTypeLabel(record.schema !== undefined ? record.schema : record),
            required: record.required === true,
            description: text(record.description),
        });
    });
    return rows;
}

/**
 * The request body of the operation: OpenAPI 3 `requestBody.content`, or the Swagger 2 body
 * parameter with the operation's (or document's) `consumes` list as its media types.
 */
export function requestBodyView(
    operation: Record<string, unknown> | undefined,
    options: { isOAS3: boolean; consumes?: string[] }
): RequestBodyView | null {
    if (operation === undefined) {
        return null;
    }
    const requestBody = asRecord(operation.requestBody);
    if (requestBody !== undefined) {
        const content = asRecord(requestBody.content) ?? {};
        const contents: BodyContent[] = Object.keys(content).map((mediaType) => {
            const entry = asRecord(content[mediaType]) ?? {};
            return { mediaType, schema: entry.schema ?? null, example: explicitExample(entry) };
        });
        return {
            description: text(requestBody.description),
            required: requestBody.required === true,
            name: '',
            contents,
        };
    }
    if (!options.isOAS3) {
        const parameters = Array.isArray(operation.parameters) ? operation.parameters : [];
        const body = parameters
            .map((parameter) => asRecord(parameter))
            .find((parameter): parameter is Record<string, unknown> => parameter?.in === 'body');
        if (body !== undefined) {
            const consumes = options.consumes !== undefined && options.consumes.length > 0 ? options.consumes : ['*/*'];
            const schema = body.schema ?? null;
            return {
                description: text(body.description),
                required: body.required === true,
                name: text(body.name),
                contents: consumes.map((mediaType) => ({ mediaType, schema })),
            };
        }
    }
    return null;
}

/** Responses of the operation in document order, each with its media types and bodies. */
export function responseViews(
    operation: Record<string, unknown> | undefined,
    options: { isOAS3: boolean; produces?: string[] }
): ResponseView[] {
    if (operation === undefined) {
        return [];
    }
    const responses = asRecord(operation.responses);
    if (responses === undefined) {
        return [];
    }
    return Object.keys(responses).map((status) => {
        const response = asRecord(responses[status]) ?? {};
        const description = text(response.description);
        if (options.isOAS3) {
            const content = asRecord(response.content) ?? {};
            const mediaTypes = Object.keys(content);
            const contentBodies: BodyContent[] = mediaTypes.map((mediaType) => {
                const entry = asRecord(content[mediaType]) ?? {};
                return { mediaType, schema: entry.schema ?? null, example: explicitExample(entry) };
            });
            return { status, description, mediaTypes, bodies: contentBodies };
        }
        const produces = options.produces !== undefined && options.produces.length > 0 ? options.produces : ['*/*'];
        const schema = response.schema ?? null;
        const examples = asRecord(response.examples) ?? {};
        const bodies = produces
            .map((mediaType) => ({ mediaType, schema, example: examples[mediaType] }))
            .filter((body) => body.schema !== null || body.example !== undefined);
        return { status, description, mediaTypes: produces, bodies };
    });
}

/** The status the detail shows first: the first 2xx response, otherwise the first one. */
export function defaultStatus(view: ResponseView[]): string {
    if (view.length === 0) {
        return '';
    }
    const success = view.find((response) => response.status.startsWith('2'));
    return (success ?? view[0]).status;
}
