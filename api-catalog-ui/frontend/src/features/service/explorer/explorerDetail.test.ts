/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import zaasRaw from './__fixtures__/zaas-api-doc.json';
import apicatalogRaw from '../../../../mocked-backend/assets/apidoc/apicatalog.json';
import {
    authenticationAlternatives,
    authenticationLabel,
    defaultStatus,
    operationReferencesSchema,
    parameterRows,
    referencedSchemaNames,
    requestBodyView,
    responseViews,
    schemaFields,
    schemaNameFromRef,
    schemaTypeLabel,
    securityRequirements,
    securitySchemeLabel,
    stringList,
} from './explorerDetail';

const zaas = zaasRaw as unknown as Record<string, any>;
const apicatalog = apicatalogRaw as unknown as Record<string, any>;

describe('OpenAPI Explorer detail helpers', () => {
    describe('schema references', () => {
        it.each([
            ['#/components/schemas/Widget', 'Widget'],
            ['http://localhost/#/components/schemas/TicketRequest', 'TicketRequest'],
            ['#/definitions/APIContainer', 'APIContainer'],
            [
                'http://localhost/#/definitions/Mono%C2%ABResponseEntity%C2%ABstring%C2%BB%C2%BB',
                'Mono«ResponseEntity«string»»',
            ],
            ['#/components/securitySchemes/Bearer', ''],
            ['', ''],
        ])('names the schema behind %s', (ref, name) => {
            expect(schemaNameFromRef(ref)).toBe(name);
        });

        it('names the fully resolved reference of the OpenAPI 3 fixture', () => {
            const schema = zaas.components.schemas.TicketRequest;
            expect(schemaTypeLabel({ ...schema, $$ref: 'http://localhost/#/components/schemas/TicketRequest' })).toBe(
                'TicketRequest'
            );
            expect(schemaTypeLabel(zaas.components.schemas.LoginRequest.properties.username)).toBe('string');
            expect(schemaTypeLabel({ type: 'integer', format: 'int32' })).toBe('integer(int32)');
            expect(schemaTypeLabel(apicatalog.paths['/apicatalog/api/v1/containers'].get.responses['200'].schema)).toBe(
                'array[APIContainer]'
            );
            expect(schemaTypeLabel(undefined)).toBe('');
        });
    });

    describe('authentication requirements', () => {
        const schemes = zaas.components.securitySchemes;

        it('labels the schemes of the OpenAPI 3 fixture', () => {
            expect(securitySchemeLabel('LoginBasicAuth', schemes.LoginBasicAuth)).toBe('Basic authentication');
            expect(securitySchemeLabel('Bearer', schemes.Bearer)).toBe('Bearer token');
            expect(securitySchemeLabel('CookieAuth', schemes.CookieAuth)).toBe('Cookie');
            expect(securitySchemeLabel('ClientCert', schemes.ClientCert)).toBe('Client certificate');
        });

        it.each([
            [{ type: 'apiKey', name: 'X-Api-Key', in: 'header' }, 'API key X-Api-Key'],
            [{ type: 'apiKey', in: 'query' }, 'API key'],
            [{ type: 'http', scheme: 'digest' }, 'HTTP digest authentication'],
            [{ type: 'http' }, 'HTTP authentication'],
            [{ type: 'oauth2' }, 'OAuth 2'],
            [{ type: 'openIdConnect' }, 'OpenID Connect'],
            [{ type: 'mutualTLS' }, 'Client certificate'],
            [{ type: 'something' }, 'custom'],
        ])('labels %j', (scheme, label) => {
            expect(securitySchemeLabel('custom', scheme)).toBe(label);
        });

        it('keeps the scheme name of an undefined scheme definition', () => {
            expect(securitySchemeLabel('Unknown', undefined)).toBe('Unknown');
        });

        it('joins the alternatives into one label with only the first capitalised', () => {
            expect(authenticationLabel(['Cookie', 'Bearer token'])).toBe('Cookie or bearer token');
            expect(authenticationLabel(['Basic authentication'])).toBe('Basic authentication');
            expect(authenticationLabel(['Cookie', 'Client certificate'])).toBe('Cookie or client certificate');
            expect(authenticationLabel([])).toBe('');
        });

        it('joins the alternatives of the operation and separates the schemes of one requirement', () => {
            expect(authenticationAlternatives([{ CookieAuth: [] }, { Bearer: [] }], schemes)).toEqual([
                'Cookie',
                'Bearer token',
            ]);
            expect(authenticationAlternatives([{ LoginBasicAuth: [] }], schemes)).toEqual(['Basic authentication']);
            expect(authenticationAlternatives([{ CookieAuth: [], ClientCert: [] }], schemes)).toEqual([
                'Cookie + Client certificate',
            ]);
            expect(authenticationAlternatives([{}], schemes)).toEqual(['No authentication']);
            expect(authenticationAlternatives([], schemes)).toEqual([]);
            expect(authenticationAlternatives(undefined, schemes)).toEqual([]);
        });

        it('takes the operation security first and the document security otherwise', () => {
            const documentSecurity = [{ CookieAuth: [] }];
            expect(securityRequirements([{ LoginBasicAuth: [] }], documentSecurity)).toEqual([{ LoginBasicAuth: [] }]);
            // An operation that declares an empty list is public; the document requirement must not leak in.
            expect(securityRequirements([], documentSecurity)).toEqual([]);
            expect(securityRequirements(undefined, documentSecurity)).toEqual(documentSecurity);
        });

        it('reads the requirements declared in both fixture documents', () => {
            const ticket = zaas.paths['/zaas/api/v1/auth/ticket'].post;
            expect(authenticationAlternatives(ticket.security, schemes)).toEqual(['Cookie', 'Bearer token']);
            const login = zaas.paths['/zaas/api/v1/auth/login'].post;
            expect(authenticationAlternatives(login.security, schemes)).toEqual(['Basic authentication']);
            const containers = apicatalog.paths['/apicatalog/api/v1/containers'].get;
            // The Swagger 2 fixture declares no security at all.
            expect(authenticationAlternatives(containers.security, undefined)).toEqual([]);
        });
    });

    describe('parameters', () => {
        it('lists the Swagger 2 path parameter of the API Catalog fixture', () => {
            const operation = apicatalog.paths['/apicatalog/api/v1/containers/{id}'].get;
            expect(parameterRows(operation.parameters)).toEqual([
                { name: 'id', location: 'path', type: 'string', required: true, description: 'id' },
            ]);
        });

        it('keeps formData parameters, skips body parameters and reads nested schemas', () => {
            const rows = parameterRows([
                { name: 'body', in: 'body', schema: { type: 'object' } },
                { name: 'avatar', in: 'formData', type: 'file' },
                {
                    name: 'limit',
                    in: 'query',
                    required: false,
                    description: 'Page size',
                    schema: { type: 'integer', format: 'int32' },
                },
                { name: 'Widget', in: 'query', schema: { type: 'object', $$ref: '#/components/schemas/Widget' } },
            ]);
            expect(rows).toEqual([
                { name: 'avatar', location: 'formData', type: 'file', required: false, description: '' },
                { name: 'limit', location: 'query', type: 'integer(int32)', required: false, description: 'Page size' },
                { name: 'Widget', location: 'query', type: 'Widget', required: false, description: '' },
            ]);
            expect(parameterRows(undefined)).toEqual([]);
        });
    });

    describe('request body', () => {
        it('reads the OpenAPI 3 request body of the ZAAS ticket operation', () => {
            const ticket = zaas.paths['/zaas/api/v1/auth/ticket'].post;
            const body = requestBodyView(ticket, { isOAS3: true });
            expect(body?.description).toMatch(/passticket should be generated/);
            expect(body?.required).toBe(false);
            expect(body?.contents.map((content) => content.mediaType)).toEqual(['application/json']);
            // The raw document keeps a $ref; Swagger UI's resolved subtree inlines the schema.
            expect(body?.contents[0].schema).toEqual({ $ref: '#/components/schemas/TicketRequest' });
            const fields = schemaFields(zaas.components.schemas.TicketRequest);
            expect(fields.map((field) => field.name)).toEqual(['applicationName']);
            expect(fields[0].required).toBe(true);
        });

        it('reads every media type of a request body and its explicit example', () => {
            const body = requestBodyView(
                {
                    requestBody: {
                        required: true,
                        content: {
                            'application/json': { schema: { type: 'object' }, example: { a: 1 } },
                            'application/xml': { schema: { type: 'object' }, examples: { one: { value: '<a/>' } } },
                        },
                    },
                },
                { isOAS3: true }
            );
            expect(body?.required).toBe(true);
            expect(body?.contents).toEqual([
                { mediaType: 'application/json', schema: { type: 'object' }, example: { a: 1 } },
                { mediaType: 'application/xml', schema: { type: 'object' }, example: '<a/>' },
            ]);
        });

        it('turns the Swagger 2 body parameter into the request body with the consumes list', () => {
            const body = requestBodyView(
                {
                    consumes: ['application/json'],
                    parameters: [
                        { name: 'id', in: 'path', type: 'string' },
                        {
                            name: 'widget',
                            in: 'body',
                            required: true,
                            description: 'The widget',
                            schema: { $ref: '#/definitions/Widget' },
                        },
                    ],
                },
                { isOAS3: false, consumes: ['application/json'] }
            );
            expect(body).toEqual({
                description: 'The widget',
                required: true,
                name: 'widget',
                contents: [{ mediaType: 'application/json', schema: { $ref: '#/definitions/Widget' } }],
            });
        });

        it('returns no body when the document declares neither a request body nor a body parameter', () => {
            expect(requestBodyView({ parameters: [] }, { isOAS3: false })).toBeNull();
            expect(requestBodyView({ parameters: [] }, { isOAS3: true })).toBeNull();
            expect(requestBodyView(undefined, { isOAS3: true })).toBeNull();
        });
    });

    describe('responses', () => {
        it('reads the OpenAPI 3 content of the ZAAS ticket operation', () => {
            const ticket = zaas.paths['/zaas/api/v1/auth/ticket'].post;
            const responses = responseViews(ticket, { isOAS3: true });
            expect(responses.map((response) => response.status)).toEqual(['200', '400', '401', '403', '500']);
            const ok = responses[0];
            expect(ok.description).toBe('OK');
            expect(ok.mediaTypes).toEqual(['application/json']);
            expect(ok.bodies[0].schema).toEqual({ $ref: '#/components/schemas/TicketResponse' });
            expect(schemaFields(zaas.components.schemas.TicketResponse).map((field) => field.name)).toEqual([
                'token',
                'userId',
                'applicationName',
                'ticket',
            ]);
            // Responses that describe a failure without a body declare no content at all.
            expect(responses[1].bodies).toEqual([]);
            expect(responses[1].mediaTypes).toEqual([]);
            expect(defaultStatus(responses)).toBe('200');
        });

        it('reads the Swagger 2 schema of the API Catalog fixture with the produces list', () => {
            const operation = apicatalog.paths['/apicatalog/api/v1/containers'].get;
            const responses = responseViews(operation, { isOAS3: false, produces: ['application/json;charset=UTF-8'] });
            expect(responses.map((response) => response.status)).toEqual(['200', '401', '403', '404']);
            expect(responses[0].mediaTypes).toEqual(['application/json;charset=UTF-8']);
            expect(responses[0].bodies).toHaveLength(1);
            expect(responses[0].bodies[0].schema).toEqual(operation.responses['200'].schema);
            // 401..404 declare a description only: no schema, no example, no body.
            expect(responses.slice(1).every((response) => response.bodies.length === 0)).toBe(true);
            expect(responses.slice(1).every((response) => response.mediaTypes.length === 1)).toBe(true);
        });

        it('reads Swagger 2 response examples and defaults the media type to */* without produces', () => {
            const responses = responseViews(
                {
                    responses: {
                        200: { description: 'OK', schema: { type: 'string' }, examples: { 'text/plain': 'up' } },
                        204: { description: 'No content' },
                    },
                },
                { isOAS3: false }
            );
            expect(responses[0].mediaTypes).toEqual(['*/*']);
            expect(responses[0].bodies).toEqual([{ mediaType: '*/*', schema: { type: 'string' }, example: undefined }]);
            expect(responses[1].bodies).toEqual([]);
        });

        it('falls back to the first status when no success response exists', () => {
            const responses = responseViews({ responses: { 404: { description: 'Not found' } } }, { isOAS3: true });
            expect(defaultStatus(responses)).toBe('404');
            expect(defaultStatus([])).toBe('');
        });

        it('returns no responses when the operation declares none', () => {
            expect(responseViews({}, { isOAS3: true })).toEqual([]);
            expect(responseViews(undefined, { isOAS3: true })).toEqual([]);
        });
    });

    describe('schemas', () => {
        it('flattens an object schema with its required markers and nested levels', () => {
            const fields = schemaFields({
                type: 'object',
                required: ['name'],
                properties: {
                    name: { type: 'string', description: 'The name' },
                    nested: {
                        type: 'object',
                        properties: { inner: { type: 'boolean', description: 'Deeper' } },
                    },
                    list: {
                        type: 'array',
                        items: { type: 'object', properties: { id: { type: 'integer' } } },
                    },
                },
            });
            expect(fields).toEqual([
                { name: 'name', type: 'string', required: true, description: 'The name', depth: 0 },
                { name: 'nested', type: 'object', required: false, description: '', depth: 0 },
                { name: 'nested.inner', type: 'boolean', required: false, description: 'Deeper', depth: 1 },
                { name: 'list', type: 'array[object]', required: false, description: '', depth: 0 },
                { name: 'list[].id', type: 'integer', required: false, description: '', depth: 1 },
            ]);
        });

        it('follows array items and stops at the depth limit', () => {
            expect(
                schemaFields({ type: 'array', items: { type: 'object', properties: { a: { type: 'string' } } } })
            ).toEqual([{ name: 'a', type: 'string', required: false, description: '', depth: 0 }]);
            const deep = schemaFields(
                {
                    type: 'object',
                    properties: {
                        a: {
                            type: 'object',
                            properties: { b: { type: 'object', properties: { c: { type: 'string' } } } },
                        },
                    },
                },
                1
            );
            expect(deep.map((field) => field.name)).toEqual(['a', 'a.b']);
            expect(schemaFields({ type: 'string' })).toEqual([]);
        });

        it('collects the schema names an operation references in its body and responses', () => {
            const ticket = zaas.paths['/zaas/api/v1/auth/ticket'].post;
            expect(referencedSchemaNames(ticket).sort()).toEqual(['TicketRequest', 'TicketResponse']);
            expect(operationReferencesSchema(ticket, 'TicketRequest')).toBe(true);
            expect(operationReferencesSchema(ticket, 'TicketResponse')).toBe(true);
            expect(operationReferencesSchema(ticket, 'LoginRequest')).toBe(false);
            expect(operationReferencesSchema(ticket, 'JWK')).toBe(false);
            // Swagger 2: the response schema of the API Catalog fixture points at APIContainer.
            const containers = apicatalog.paths['/apicatalog/api/v1/containers'].get;
            expect(operationReferencesSchema(containers, 'APIContainer')).toBe(true);
            // Without the schema declarations only the direct references are visible.
            expect(operationReferencesSchema(containers, 'Calendar')).toBe(false);
            expect(operationReferencesSchema(undefined, 'APIContainer')).toBe(false);
        });

        it('follows references through the schema declarations without looping on cycles', () => {
            const containers = apicatalog.paths['/apicatalog/api/v1/containers'].get;
            const { definitions } = apicatalog;
            expect(operationReferencesSchema(containers, 'APIService', definitions)).toBe(true);
            expect(operationReferencesSchema(containers, 'Calendar', definitions)).toBe(true);
            expect(operationReferencesSchema(containers, 'TimeZone', definitions)).toBe(true);
            expect(operationReferencesSchema(containers, 'Application', definitions)).toBe(false);
            // OpenAPI 3 components.schemas.
            const zaasTicket = zaas.paths['/zaas/api/v1/auth/ticket'].post;
            expect(operationReferencesSchema(zaasTicket, 'TicketRequest', zaas.components.schemas)).toBe(true);
            expect(operationReferencesSchema(zaasTicket, 'JWK', zaas.components.schemas)).toBe(false);
            const cyclic = {
                A: { $ref: '#/definitions/B' },
                B: { properties: { a: { $ref: '#/definitions/A' } } },
                Lone: { type: 'string' },
            };
            const cycleOperation = { responses: { 200: { schema: { $ref: '#/definitions/A' } } } };
            expect(operationReferencesSchema(cycleOperation, 'A', cyclic)).toBe(true);
            expect(operationReferencesSchema(cycleOperation, 'B', cyclic)).toBe(true);
            expect(operationReferencesSchema(cycleOperation, 'Lone', cyclic)).toBe(false);
        });

        it('reads string lists and ignores everything else', () => {
            expect(stringList(['a', 'b'])).toEqual(['a', 'b']);
            expect(stringList(['a', 1, '', null])).toEqual(['a']);
            expect(stringList('a')).toEqual([]);
            expect(stringList(undefined)).toEqual([]);
        });
    });
});
