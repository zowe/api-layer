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

function fillStatic(): WizardState {
    let state = select('static-onboarding');
    state = edit(state, 'Basic info', 0, 'serviceId', 'sampleservice');
    state = edit(state, 'Basic info', 0, 'title', 'Hello API ML');
    state = edit(state, 'Description', 0, 'description', 'Example service');
    state = edit(state, 'URL for Static', 0, 'instanceBaseUrls', 'http://localhost:8080');
    state = edit(state, 'Routes for Static & Node', 0, 'gatewayUrl', '/api/v1');
    state = edit(state, 'Routes for Static & Node', 0, 'serviceRelativeUrl', '/sampleservice/api/v1');
    state = edit(state, 'API Info', 0, 'apiId', 'zowe.apiml.sampleservice');
    state = edit(state, 'API Info', 0, 'version', '1.0.0');
    state = edit(state, 'API Info', 0, 'gatewayUrl', '/api/v1');
    return state;
}

describe('onboarding wizard state', () => {
    it('seeds the configured defaults and starts on the method step', () => {
        const state = select('static-onboarding');
        expect(state.methodId).toBe('static-onboarding');
        expect(state.stepIndex).toBe(0);
        expect(state.sets.Authentication[0].scheme).toBe('bypass');
        expect(state.sets.Authentication[0].headers).toBe('X-Certificate-Public');
        expect(state.sets['Basic info'][0].serviceId).toBe('');
        expect(state.sets['URL for Static']).toHaveLength(1);
        expect(state.sets['Routes for Static & Node']).toHaveLength(1);
        expect(state.sets['API Info']).toHaveLength(1);
        expect(validateStep(state)).toEqual([]);
    });

    it('ignores a stale method id that is no longer offered instead of failing', () => {
        const stale = 'direct-eureka' as unknown as MethodId;
        const fresh = wizardReducer(initialState(), { type: 'select-method', methodId: stale });
        expect(fresh).toEqual(initialState());
        expect(validateAll(fresh)).toEqual([]);
        // A valid choice already made is kept when a stale id arrives afterwards.
        const chosen = select('static-onboarding');
        expect(wizardReducer(chosen, { type: 'select-method', methodId: stale })).toBe(chosen);
        // A method that was removed from the configuration behaves like any stale id.
        const removed = 'plain-java' as unknown as MethodId;
        expect(wizardReducer(initialState(), { type: 'select-method', methodId: removed })).toEqual(initialState());
    });

    it('validates a step before advancing and keeps the user on the step with errors', () => {
        let state = select('static-onboarding');
        state = wizardReducer(state, { type: 'continue' });
        expect(state.stepIndex).toBe(1);
        state = wizardReducer(state, { type: 'continue' });
        expect(state.stepIndex).toBe(1);
        expect(state.stepAttempted).toBe(true);
        const issues = validateStep(state);
        expect(issues.map((issue) => issue.field)).toEqual(['serviceId', 'title', 'description']);
        expect(issues.every((issue) => issue.message === 'A value is required.')).toBe(true);

        state = edit(state, 'Basic info', 0, 'serviceId', 'MYSERVICE');
        expect(state.sets['Basic info'][0].serviceId).toBe('myservice');
        state = edit(state, 'Basic info', 0, 'title', 'Hello API ML');
        expect(validateStep(state).map((issue) => issue.field)).toEqual(['description']);
    });

    it('reports regex problems for the fields that declare them', () => {
        let state = fillStatic();
        state = edit(state, 'Routes for Static & Node', 0, 'gatewayUrl', 'api/v1');
        state = edit(state, 'URL', 0, 'statusPageRelativeUrl', 'https://example.com/status');
        state = edit(state, 'API Info', 0, 'version', '1.0');
        const issues = validateAll(state);
        const gateway = issues.find(
            (issue) => issue.category === 'Routes for Static & Node' && issue.field === 'gatewayUrl'
        );
        expect(gateway?.message).toBe('Format: /api/vX, Example: /api/v1');
        const status = issues.find((issue) => issue.field === 'statusPageRelativeUrl');
        expect(status?.message).toBe('The relative URL has to be valid, example: /application/info');
        const version = issues.find((issue) => issue.field === 'version');
        expect(version?.message).toBe('Semantic versioning expected, example: 1.0.7');

        state = edit(state, 'Routes for Static & Node', 0, 'gatewayUrl', '/api/v1');
        state = edit(state, 'URL', 0, 'statusPageRelativeUrl', '/application/info');
        state = edit(state, 'API Info', 0, 'version', '1.0.0');
        expect(validateAll(state)).toEqual([]);
    });

    it('keeps dependent authentication fields hidden until their scheme is selected', () => {
        let state = select('static-onboarding');
        const category = methodById('static-onboarding').categories.find((entry) => entry.text === 'Authentication');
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
        const output = buildYamlObject(methodById('static-onboarding'), {
            ...state.sets,
            Authentication: [{ scheme: 'bypass', applid: 'ZOWEAPPL', headers: 'X-Certificate-Public' }],
        });
        expect((output.services as Record<string, unknown>[])[0].authentication).toEqual({ scheme: 'bypass' });
    });

    it('preserves deliberate edits when navigating back and forward', () => {
        let state = fillStatic();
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
        let state = fillStatic();
        state = wizardReducer(state, { type: 'add-set', category: 'Routes for Static & Node' });
        expect(state.sets['Routes for Static & Node']).toHaveLength(2);
        expect(state.sets['API Info']).toHaveLength(2);
        expect(state.sets['API Info'][1].gatewayUrl).toBe('');

        state = edit(state, 'Routes for Static & Node', 1, 'gatewayUrl', '/api/v2');
        expect(state.sets['API Info'][1].gatewayUrl).toBe('/api/v2');

        state = wizardReducer(state, { type: 'remove-set', category: 'Routes for Static & Node', setIndex: 1 });
        expect(state.sets['Routes for Static & Node']).toHaveLength(1);
        expect(state.sets['API Info']).toHaveLength(1);
        expect(wizardReducer(state, { type: 'remove-set', category: 'Routes for Static & Node', setIndex: 0 })).toBe(
            state
        );
    });

    it('wraps Static Onboarding output in services and derives the service ID for saving', () => {
        const state = fillStatic();
        const output = buildYamlObject(methodById('static-onboarding'), state.sets);
        expect(output).toEqual({
            services: [
                {
                    serviceId: 'sampleservice',
                    title: 'Hello API ML',
                    description: 'Example service',
                    instanceBaseUrls: ['http://localhost:8080'],
                    routes: [{ gatewayUrl: '/api/v1', serviceRelativeUrl: '/sampleservice/api/v1' }],
                    authentication: { scheme: 'bypass' },
                    apiInfo: [{ apiId: 'zowe.apiml.sampleservice', version: '1.0.0', gatewayUrl: '/api/v1' }],
                },
            ],
        });
        const text = yamlTextFor(methodById('static-onboarding'), state.sets);
        expect(text).toContain('serviceId: sampleservice');
        expect(text).toContain('instanceBaseUrls:');
        expect(text).not.toContain('applid');
        expect(serviceIdFor(state)).toBe('sampleservice');
        expect(validateAll(state)).toEqual([]);
    });

    it('flags unresolved placeholders before export and resolves them once their source is filled', () => {
        let state = select('static-onboarding');
        state = edit(state, 'Basic info', 0, 'title', 'Hello ${serviceId}');
        expect(findUnresolvedPlaceholders(state)).toEqual([
            { category: 'Basic info', field: 'title', setIndex: 0, token: 'serviceId' },
        ]);
        state = edit(state, 'Basic info', 0, 'serviceId', 'sampleservice');
        expect(findUnresolvedPlaceholders(state)).toEqual([]);

        let routed = fillStatic();
        routed = edit(routed, 'Description', 0, 'description', 'Via ${routes.gatewayUrl} and ${routes.missing}');
        expect(findUnresolvedPlaceholders(routed)).toEqual([
            { category: 'Description', field: 'description', setIndex: 0, token: 'routes.missing' },
        ]);
    });

    it('moves to the review step only through validated steps', () => {
        let state = fillStatic();
        const method = methodById('static-onboarding');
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
