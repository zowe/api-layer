/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import type { MethodId } from './methods';
import { methodById, reviewStepIndex } from './methods';
import { buildYamlObject, yamlTextFor } from './yamlOutput';
import {
    findUnresolvedPlaceholders,
    initialState,
    isReviewStep,
    serviceIdFor,
    validateAll,
    validateStep,
    visibleFields,
    wizardReducer,
} from './wizardState';
import type { WizardState } from './wizardState';

function select(methodId: Parameters<typeof methodById>[0]): WizardState {
    return wizardReducer(initialState(), { type: 'select-method', methodId });
}

function edit(
    state: WizardState,
    category: string,
    setIndex: number,
    field: string,
    value: string | number | boolean
): WizardState {
    return wizardReducer(state, { type: 'edit-field', category, setIndex, field, value });
}

function fillPlainJava(): WizardState {
    let state = select('plain-java');
    state = edit(state, 'Basic info', 0, 'serviceId', 'sampleservice');
    state = edit(state, 'Basic info', 0, 'title', 'Hello API ML');
    state = edit(state, 'Description', 0, 'description', 'Example service');
    state = edit(state, 'Base URL', 0, 'baseUrl', 'https://localhost:10016/sampleservice');
    state = edit(state, 'IP address info', 0, 'serviceIpAddress', '127.0.0.1');
    state = edit(state, 'URL', 0, 'statusPageRelativeUrl', '/application/info');
    state = edit(state, 'URL', 0, 'healthCheckRelativeUrl', '/application/health');
    state = edit(state, 'Discovery Service URL', 0, 'discoveryServiceUrls', 'https://localhost:10011/eureka');
    state = edit(state, 'Routes', 0, 'gatewayUrl', '/api/v1');
    state = edit(state, 'Routes', 0, 'serviceUrl', '/sampleservice/api/v1');
    state = edit(state, 'API Info', 0, 'apiId', 'zowe.apiml.sampleservice');
    state = edit(state, 'API Info', 0, 'version', '1.0.0');
    state = edit(state, 'API Info', 0, 'gatewayUrl', '/api/v1');
    state = edit(state, 'SSL', 0, 'keyAlias', 'localhost');
    state = edit(state, 'SSL', 0, 'keyPassword', 'password');
    state = edit(state, 'SSL', 0, 'keyStore', 'keystore/localhost.keystore.p12');
    state = edit(state, 'SSL', 0, 'keyStorePassword', 'password');
    state = edit(state, 'SSL', 0, 'trustStore', 'keystore/localhost.truststore.p12');
    state = edit(state, 'SSL', 0, 'trustStorePassword', 'password');
    return state;
}

describe('onboarding wizard state', () => {
    it('seeds method defaults and starts on the method step', () => {
        const state = select('plain-java');
        expect(state.methodId).toBe('plain-java');
        expect(state.stepIndex).toBe(0);
        expect(state.sets['Prefer IP address'][0].preferIpAddress).toBe(false);
        expect(state.sets.SSL[0].protocol).toBe('TLSv1.2');
        expect(state.sets.Authentication[0].scheme).toBe('bypass');
        expect(state.sets['Basic info'][0].serviceId).toBe('');
        expect(validateStep(state)).toEqual([]);
    });

    it('ignores a stale method id that is no longer offered instead of failing', () => {
        const stale = 'direct-eureka' as unknown as MethodId;
        const fresh = wizardReducer(initialState(), { type: 'select-method', methodId: stale });
        expect(fresh).toEqual(initialState());
        expect(validateAll(fresh)).toEqual([]);
        // A valid choice already made is kept when a stale id arrives afterwards.
        const chosen = select('plain-java');
        expect(wizardReducer(chosen, { type: 'select-method', methodId: stale })).toBe(chosen);
    });

    it('validates a step before advancing and keeps the user on the step with errors', () => {
        let state = select('plain-java');
        state = wizardReducer(state, { type: 'continue' });
        expect(state.stepIndex).toBe(1);
        state = wizardReducer(state, { type: 'continue' });
        expect(state.stepIndex).toBe(1);
        expect(state.stepAttempted).toBe(true);
        const issues = validateStep(state);
        expect(issues.map((issue) => issue.field)).toEqual(['serviceId', 'title', 'description', 'baseUrl']);
        expect(issues.every((issue) => issue.message === 'A value is required.')).toBe(true);

        state = edit(state, 'Basic info', 0, 'serviceId', 'MYSERVICE');
        expect(state.sets['Basic info'][0].serviceId).toBe('myservice');
        state = edit(state, 'Description', 0, 'description', 'Example service');
        state = edit(state, 'Base URL', 0, 'baseUrl', 'https://localhost:10016/sampleservice');
        expect(validateStep(state).map((issue) => issue.field)).toEqual(['title']);
    });

    it('reports regex and URL problems for the fields that declare them', () => {
        let state = fillPlainJava();
        state = edit(state, 'Routes', 0, 'gatewayUrl', 'api/v1');
        state = edit(state, 'Base URL', 0, 'baseUrl', 'not a url');
        const issues = validateAll(state);
        const gateway = issues.find((issue) => issue.category === 'Routes' && issue.field === 'gatewayUrl');
        expect(gateway?.message).toBe('Format: /api/vX, Example: /api/v1');
        const baseUrl = issues.find((issue) => issue.field === 'baseUrl');
        expect(baseUrl?.message).toBe('The URL has to be valid, example: https://localhost:10014');

        state = edit(state, 'Routes', 0, 'gatewayUrl', '/api/v1');
        state = edit(state, 'Base URL', 0, 'baseUrl', 'https://localhost:10016/sampleservice');
        expect(validateAll(state)).toEqual([]);
    });

    it('keeps dependent authentication fields hidden until their scheme is selected', () => {
        let state = select('plain-java');
        const category = methodById('plain-java').categories.find((entry) => entry.text === 'Authentication');
        expect(category).toBeDefined();
        if (category === undefined) return;
        expect(visibleFields(category, state.sets.Authentication[0]).map((field) => field.key)).toEqual(['scheme']);

        state = edit(state, 'Authentication', 0, 'scheme', 'x509');
        expect(visibleFields(category, state.sets.Authentication[0]).map((field) => field.key)).toEqual([
            'scheme',
            'headers',
        ]);
        state = edit(state, 'Authentication', 0, 'scheme', 'httpBasicPassTicket');
        expect(visibleFields(category, state.sets.Authentication[0]).map((field) => field.key)).toEqual([
            'scheme',
            'applid',
        ]);
        const output = buildYamlObject(methodById('plain-java'), {
            ...state.sets,
            Authentication: [{ scheme: 'bypass', applid: 'ZOWEAPPL', headers: 'X-Certificate-Public' }],
        });
        expect(output.authentication).toEqual({ scheme: 'bypass' });
    });

    it('preserves deliberate edits when navigating back and forward', () => {
        let state = fillPlainJava();
        state = wizardReducer(state, { type: 'continue' });
        state = wizardReducer(state, { type: 'continue' });
        expect(state.stepIndex).toBe(2);
        state = edit(state, 'Basic info', 0, 'title', 'Edited title');
        const advanced = wizardReducer(state, { type: 'continue' });
        expect(advanced.stepIndex).toBe(3);
        const back = wizardReducer(advanced, { type: 'back' });
        expect(back.stepIndex).toBe(2);
        expect(back.sets['Basic info'][0].title).toBe('Edited title');
        const forward = wizardReducer(back, { type: 'continue' });
        expect(forward.stepIndex).toBe(3);
        expect(forward.sets['Basic info'][0].title).toBe('Edited title');
        expect(back.saveOutcome).toEqual({ kind: 'idle' });
    });

    it('adds and removes repeatable groups and keeps the minion API Info group in step', () => {
        let state = fillPlainJava();
        state = wizardReducer(state, { type: 'add-set', category: 'Routes' });
        expect(state.sets.Routes).toHaveLength(2);
        expect(state.sets['API Info']).toHaveLength(2);
        expect(state.sets['API Info'][1].gatewayUrl).toBe('');

        state = edit(state, 'Routes', 1, 'gatewayUrl', '/api/v2');
        expect(state.sets['API Info'][1].gatewayUrl).toBe('/api/v2');

        state = wizardReducer(state, { type: 'remove-set', category: 'Routes', setIndex: 1 });
        expect(state.sets.Routes).toHaveLength(1);
        expect(state.sets['API Info']).toHaveLength(1);
        expect(wizardReducer(state, { type: 'remove-set', category: 'Routes', setIndex: 0 })).toBe(state);
    });

    it('builds the Plain Java configuration from the filled fields with defaults', () => {
        const state = fillPlainJava();
        const output = buildYamlObject(methodById('plain-java'), state.sets);
        expect(output).toEqual({
            serviceId: 'sampleservice',
            title: 'Hello API ML',
            description: 'Example service',
            baseUrl: 'https://localhost:10016/sampleservice',
            serviceIpAddress: '127.0.0.1',
            preferIpAddress: false,
            statusPageRelativeUrl: '/application/info',
            healthCheckRelativeUrl: '/application/health',
            discoveryServiceUrls: ['https://localhost:10011/eureka'],
            routes: [{ gatewayUrl: '/api/v1', serviceUrl: '/sampleservice/api/v1' }],
            authentication: { scheme: 'bypass' },
            apiInfo: [{ apiId: 'zowe.apiml.sampleservice', version: '1.0.0', gatewayUrl: '/api/v1' }],
            ssl: {
                verifySslCertificatesOfServices: false,
                protocol: 'TLSv1.2',
                keyAlias: 'localhost',
                keyPassword: 'password',
                keyStore: 'keystore/localhost.keystore.p12',
                keyStorePassword: 'password',
                keyStoreType: 'PKCS12',
                trustStore: 'keystore/localhost.truststore.p12',
                trustStorePassword: 'password',
                trustStoreType: 'PKCS12',
            },
        });
        const text = yamlTextFor(methodById('plain-java'), state.sets);
        expect(text).toContain('serviceId: sampleservice');
        expect(text).toContain('protocol: TLSv1.2');
        expect(text).not.toContain('applid');
    });

    it('builds the Spring configuration nested under apiml.service with its hidden defaults', () => {
        let state = select('spring');
        state = edit(state, 'Enable', 0, 'enabled', true);
        state = edit(state, 'Basic info', 0, 'serviceId', 'test');
        state = edit(state, 'Basic info', 0, 'title', 'Test');
        const output = buildYamlObject(methodById('spring'), state.sets);
        expect(output).toEqual(
            expect.objectContaining({
                spring: { application: { name: '${apiml.service.serviceId}' } },
                apiml: expect.objectContaining({
                    enabled: true,
                    service: expect.objectContaining({
                        serviceId: 'test',
                        title: 'Test',
                        scheme: 'https',
                        contextPath: '/${apiml.service.serviceId}',
                        homePageRelativeUrl: '${apiml.service.contextPath}/',
                        ssl: expect.objectContaining({
                            verifySslCertificatesOfServices: false,
                            protocol: 'TLSv1.2',
                            keyStoreType: 'PKCS12',
                        }),
                    }),
                }),
            })
        );
        const apiml = output.apiml as {
            enabled?: boolean;
            enableUrlEncodedCharacters?: boolean;
            service: Record<string, unknown>;
        };
        expect(apiml.enableUrlEncodedCharacters).toBe(false);
        expect(apiml.service.authentication).toEqual({ scheme: 'bypass' });
    });

    it('wraps Static Onboarding output in services and derives the service ID for saving', () => {
        let state = select('static-onboarding');
        state = edit(state, 'Basic info', 0, 'serviceId', 'sampleservice');
        state = edit(state, 'Basic info', 0, 'title', 'Hello API ML');
        state = edit(state, 'Description', 0, 'description', 'Static service');
        state = edit(state, 'URL for Static', 0, 'instanceBaseUrls', 'http://localhost:8080');
        state = edit(state, 'Routes for Static & Node', 0, 'gatewayUrl', '/api/v1');
        state = edit(state, 'Routes for Static & Node', 0, 'serviceRelativeUrl', '/sampleservice/api/v1');
        state = edit(state, 'API Info', 0, 'apiId', 'test.test.test');
        state = edit(state, 'API Info', 0, 'version', '1.1.1');
        state = edit(state, 'API Info', 0, 'gatewayUrl', '/api/v1');
        const output = buildYamlObject(methodById('static-onboarding'), state.sets);
        expect(output).toEqual({
            services: [
                {
                    serviceId: 'sampleservice',
                    title: 'Hello API ML',
                    description: 'Static service',
                    instanceBaseUrls: ['http://localhost:8080'],
                    routes: [{ gatewayUrl: '/api/v1', serviceRelativeUrl: '/sampleservice/api/v1' }],
                    authentication: { scheme: 'bypass' },
                    apiInfo: [{ apiId: 'test.test.test', version: '1.1.1', gatewayUrl: '/api/v1' }],
                },
            ],
        });
        expect(serviceIdFor(state)).toBe('sampleservice');
        expect(validateAll(state)).toEqual([]);
    });

    it('flags unresolved placeholders before export and resolves them once their source is filled', () => {
        let spring = select('spring');
        const fresh = findUnresolvedPlaceholders(spring);
        expect(fresh.some((entry) => entry.token === 'apiml.service.serviceId')).toBe(true);
        expect(fresh.some((entry) => entry.token === 'apiml.service.hostname')).toBe(true);

        spring = edit(spring, 'Basic info', 0, 'serviceId', 'test');
        spring = edit(spring, 'Scheme info', 0, 'hostname', 'testhost');
        spring = edit(spring, 'Scheme info', 0, 'port', '12345');
        expect(findUnresolvedPlaceholders(spring)).toEqual([]);

        const node = select('node-js');
        const nodePlaceholders = findUnresolvedPlaceholders(node);
        const tokens = nodePlaceholders.map((entry) => entry.token);
        expect(tokens).toContain('routes.gatewayUrl');
        expect(tokens).toContain('serviceId');
        expect(tokens).toContain('homePageRelativeUrl');
    });

    it('moves to the review step only through validated steps', () => {
        let state = fillPlainJava();
        const method = methodById('plain-java');
        const reviewIndex = reviewStepIndex(method);
        let guard = 0;
        while (state.stepIndex < reviewIndex && guard < 20) {
            state = wizardReducer(state, { type: 'continue' });
            guard += 1;
        }
        expect(guard).toBeLessThan(20);
        expect(isReviewStep(state)).toBe(true);
        expect(state.stepIndex).toBe(reviewIndex);
        expect(state.stepAttempted).toBe(false);
        // A review step does not advance any further.
        expect(wizardReducer(state, { type: 'continue' })).toBe(state);
    });
});
