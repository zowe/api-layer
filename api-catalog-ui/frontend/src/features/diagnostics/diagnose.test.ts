/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { createApiError, createNetworkError } from '../../api/errors';
import { diagnose, diagnoseInvalidDocument, diagnoseUnknownRoute, redactDiagnostic } from './diagnose';

describe('diagnose', () => {
    it('classifies a lost connection and keeps the retry hint', () => {
        const diagnostic = diagnose(createNetworkError(new Error('Failed to fetch')), {
            subject: 'catalog',
            lead: 'The service list could not be retrieved.',
        });

        expect(diagnostic.kind).toEqual('connectivity');
        expect(diagnostic.title).toEqual('Connection lost');
        expect(diagnostic.cause).toEqual(
            'The service list could not be retrieved. The request could not reach the API Catalog. Check your network connection or VPN.'
        );
        expect(diagnostic.action).toEqual('Check your connection, then try again.');
        expect(diagnostic.retryable).toBe(true);
        expect(diagnostic.status).toEqual(0);
        expect(diagnostic.messageNumber).toBeNull();
    });

    it('separates a permission refusal with the server message and permitted instance information', () => {
        const error = createApiError(
            403,
            'Forbidden',
            JSON.stringify({
                messages: [
                    {
                        messageNumber: 'ZWEAS102E',
                        messageContent: 'The request was refused',
                        messageType: 'ERROR',
                        messageComponent: 'apiml-gateway',
                        messageInstanceId: 'gateway-1',
                    },
                ],
            }),
            'application/json'
        );
        const diagnostic = diagnose(error, {
            subject: 'catalog',
            lead: 'The service list could not be retrieved.',
        });

        expect(diagnostic.kind).toEqual('permission');
        expect(diagnostic.title).toEqual('Permission required');
        expect(diagnostic.messageNumber).toEqual('ZWEAS102E');
        expect(diagnostic.instance).toEqual('apiml-gateway · gateway-1');
        expect(diagnostic.cause).toContain('The server answered 403 ZWEAS102E: The request was refused');
        expect(diagnostic.action).toContain('Ask an administrator for access to this resource, then try again.');
        expect(diagnostic.action).not.toContain('Retrying will not help');
        expect(diagnostic.retryable).toBe(true);
    });

    it('classifies an expired session as a sign-in problem', () => {
        const diagnostic = diagnose(createApiError(401, '', JSON.stringify({ messages: [] }), 'application/json'), {
            subject: 'service',
            serviceId: 'zosmf',
        });

        expect(diagnostic.kind).toEqual('permission');
        expect(diagnostic.title).toEqual('Sign in required');
        expect(diagnostic.cause).toContain('Your session has expired or you are not signed in.');
        expect(diagnostic.action).toContain('Sign in again');
        expect(diagnostic.details).toContain('Service: zosmf');
    });

    it('classifies a missing document with the message number and a recovery action', () => {
        const error = createApiError(
            404,
            '',
            JSON.stringify({
                messages: [{ messageNumber: 'ZWEAC104E', messageContent: 'API documentation not found' }],
            }),
            'application/json'
        );
        const diagnostic = diagnose(error, {
            subject: 'document',
            serviceId: 'sample',
            apiKey: 'api.rest v1.0.0',
        });

        expect(diagnostic.kind).toEqual('missing-document');
        expect(diagnostic.title).toEqual('API document not found');
        expect(diagnostic.messageNumber).toEqual('ZWEAC104E');
        expect(diagnostic.cause).toContain('The server answered 404 ZWEAC104E: API documentation not found');
        expect(diagnostic.action).toContain('Choose another API version or service');
        expect(diagnostic.details).toContain('API: api.rest v1.0.0');
    });

    it('classifies a missing service as unavailable rather than a request failure', () => {
        const error = createApiError(404, '', JSON.stringify({ messages: [] }), 'application/json');
        const diagnostic = diagnose(error, {
            subject: 'service',
            serviceId: 'missing',
            lead: 'The service "missing" is not registered with API discovery.',
        });

        expect(diagnostic.kind).toEqual('unavailable-service');
        expect(diagnostic.title).toEqual('Service not found');
        expect(diagnostic.cause).toEqual('The service "missing" is not registered with API discovery.');
        expect(diagnostic.action).toContain('Check the service ID');
        expect(diagnostic.details).toContain('Problem: unavailable-service');
    });

    it('treats a missing catalog endpoint as a request failure, not a missing service', () => {
        const diagnostic = diagnose(createApiError(404, '', JSON.stringify({ messages: [] }), 'application/json'), {
            subject: 'catalog',
            lead: 'The service list could not be retrieved.',
        });

        expect(diagnostic.kind).toEqual('request-failed');
        expect(diagnostic.title).toEqual('Request failed');
        expect(diagnostic.action).toContain('running the same version');
    });

    it('reports a server failure with its message number and the server text', () => {
        const error = createApiError(
            500,
            'Internal Server Error',
            JSON.stringify({ messages: [{ messageNumber: 'ZWEAM101E', messageContent: 'Boom' }] }),
            'application/json'
        );
        const diagnostic = diagnose(error, {
            subject: 'service',
            serviceId: 'svc',
            lead: 'Details for service "svc" could not be retrieved.',
        });

        expect(diagnostic.kind).toEqual('request-failed');
        expect(diagnostic.messageNumber).toEqual('ZWEAM101E');
        expect(diagnostic.cause).toEqual(
            'Details for service "svc" could not be retrieved. The server answered 500 ZWEAM101E: Boom.'
        );
        expect(diagnostic.action).toContain('Try again');
        expect(diagnostic.details).toContain('Message number: ZWEAM101E');
    });

    it('keeps a non-JSON failure body as the reason and never shows the raw JSON of an empty message list', () => {
        const plain = diagnose(createApiError(503, 'Service Unavailable', 'Gateway is starting', 'text/plain'), {
            subject: 'catalog',
        });
        expect(plain.kind).toEqual('request-failed');
        expect(plain.cause).toContain('The server answered 503: Gateway is starting');

        const empty = diagnose(createApiError(404, '', JSON.stringify({ messages: [] }), 'application/json'), {
            subject: 'service',
            serviceId: 'a',
        });
        expect(empty.cause).not.toContain('{');
    });

    it('classifies a 2xx response that is not JSON as an invalid document', () => {
        const error = createApiError(200, 'OK', '<html>not an api doc</html>', 'text/html');
        const diagnostic = diagnose(error, { subject: 'document', serviceId: 'sample' });

        expect(diagnostic.kind).toEqual('invalid-document');
        expect(diagnostic.title).toEqual('API document could not be read');
        expect(diagnostic.action).toContain('Contact the service owner');
        expect(diagnostic.status).toEqual(200);
    });

    it('classifies an unexpected error and keeps it retryable', () => {
        const diagnostic = diagnose(new Error('The screen failed'), { subject: 'overview' });

        expect(diagnostic.kind).toEqual('unexpected');
        expect(diagnostic.title).toEqual('Unexpected error');
        expect(diagnostic.cause).toEqual('The system overview could not be retrieved. The screen failed.');
        expect(diagnostic.retryable).toBe(true);
        expect(diagnostic.status).toBeNull();
    });

    it('describes a JSON document that is not an OpenAPI document', () => {
        const diagnostic = diagnoseInvalidDocument('sample', 'api.rest v1.0.0');

        expect(diagnostic.kind).toEqual('invalid-document');
        expect(diagnostic.cause).toContain('not a readable OpenAPI document');
        expect(diagnostic.details).toContain('Service: sample');
        expect(diagnostic.details).toContain('API: api.rest v1.0.0');
    });

    it('describes an unknown route without offering a retry', () => {
        const diagnostic = diagnoseUnknownRoute('/elsewhere');

        expect(diagnostic.kind).toEqual('unknown-route');
        expect(diagnostic.title).toEqual('Page not found');
        expect(diagnostic.cause).toEqual('No page exists at "/elsewhere".');
        expect(diagnostic.action).toEqual('Check the link, or choose a page from the header.');
        expect(diagnostic.retryable).toBe(false);
    });

    it('redacts credentials and secrets from a diagnosis and its copyable details', () => {
        const raw = [
            'Authorization: Basic dXNlcjpwYXNz',
            'Cookie: apimlAuthenticationToken=super-secret-token; other=1',
            'Bearer eyJhbGciOiJIUzI1NiJ9.payload.signature',
            'password=hunter2 token=abc123',
            'https://user:pass@example.test/path',
            'apimlAuthenticationToken=another-secret',
        ].join('\n');

        const redacted = redactDiagnostic(raw);

        expect(redacted).not.toContain('dXNlcjpwYXNz');
        expect(redacted).not.toContain('super-secret-token');
        expect(redacted).not.toContain('eyJhbGciOiJIUzI1NiJ9');
        expect(redacted).not.toContain('hunter2');
        expect(redacted).not.toContain('abc123');
        expect(redacted).not.toContain('user:pass');
        expect(redacted).not.toContain('another-secret');
        expect(redacted).toContain('[redacted]');
        expect(redacted).toContain('Authorization: [redacted]');

        const error = createApiError(
            500,
            '',
            JSON.stringify({
                messages: [
                    {
                        messageNumber: 'ZWEAM101E',
                        messageContent: `Failed with ${raw.replace(/\n/g, ' ')}`,
                    },
                ],
            }),
            'application/json'
        );
        const diagnostic = diagnose(error, { subject: 'catalog' });
        expect(diagnostic.messageNumber).toEqual('ZWEAM101E');
        expect(diagnostic.cause).not.toContain('super-secret-token');
        expect(diagnostic.details).not.toContain('super-secret-token');
        expect(diagnostic.details).not.toContain('hunter2');
        expect(diagnostic.details).toContain('Message number: ZWEAM101E');
    });
});
