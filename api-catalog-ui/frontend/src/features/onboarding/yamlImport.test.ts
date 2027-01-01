/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { readFileSync } from 'fs';
import { join } from 'path';
import { JSON_SCHEMA, load } from 'js-yaml';
import { methodById } from './methods';
import type { OnboardingMethod } from './methods';
import { importYaml } from './yamlImport';
import type { ImportOutcome } from './yamlImport';
import { buildYamlObject } from './yamlOutput';
import { initialState, validateAll, wizardReducer } from './wizardState';
import type { WizardState } from './wizardState';

const FIXTURES = join(__dirname, '..', '..', '..', 'cypress', 'fixtures', 'enabler-test-files');
const STATIC: OnboardingMethod = methodById('static-onboarding');

function fixture(name: string): string {
    return readFileSync(join(FIXTURES, name), 'utf8');
}

function importFixture(name: string, method: OnboardingMethod = STATIC): ImportOutcome {
    return importYaml(fixture(name), method);
}

function stateWithFixture(name: string): WizardState {
    const outcome = importFixture(name);
    if (!outcome.ok) {
        throw new Error(outcome.error);
    }
    const selected = wizardReducer(initialState(), { type: 'select-method', methodId: 'static-onboarding' });
    return wizardReducer(selected, { type: 'import-result', fileName: name, outcome });
}

function outputOf(state: WizardState): unknown {
    return load(JSON.stringify(buildYamlObject(STATIC, state.sets)), { schema: JSON_SCHEMA });
}

describe('YAML import', () => {
    it('reports a malformed file with the parser location and leaves the inputs unchanged', () => {
        const outcome = importYaml('services:\n  - serviceId: [unclosed\n', STATIC);
        expect(outcome.ok).toBe(false);
        if (outcome.ok) return;
        expect(outcome.error).toContain('The YAML file is not valid');
        expect(outcome.error).toMatch(/\(\d+:\d+\)/);
    });

    it('rejects an empty file and a non-mapping document', () => {
        const empty = importYaml('   \n', STATIC);
        expect(empty).toEqual({ ok: false, error: 'The file is empty. Choose a YAML configuration file.' });
        const list = importYaml('- one\n- two\n', STATIC);
        expect(list.ok).toBe(false);
        if (!list.ok) {
            expect(list.error).toContain('mapping of settings');
        }
    });

    it('keeps the current inputs when a malformed file is imported into a filled wizard', () => {
        let state = wizardReducer(initialState(), { type: 'select-method', methodId: 'static-onboarding' });
        state = wizardReducer(state, {
            type: 'edit-field',
            category: 'Basic info',
            setIndex: 0,
            field: 'serviceId',
            value: 'kept',
        });
        const outcome = importYaml('serviceId: [broken\n', STATIC);
        state = wizardReducer(state, { type: 'import-result', fileName: 'broken.yaml', outcome });
        expect(state.importError).toContain('The YAML file is not valid');
        expect(state.sets['Basic info'][0].serviceId).toBe('kept');
        expect(state.importReport).toBeNull();
    });

    it('reports a wrong services wrapper instead of failing or importing nothing silently', () => {
        const flat = importYaml('serviceId: keptservice\n', STATIC);
        expect(flat.ok).toBe(true);
        if (flat.ok) {
            expect(flat.sets).toEqual({});
            expect(flat.unsupported.map((entry) => entry.path)).toEqual(['serviceId']);
        }

        const notAList = importYaml('services: not-a-list\n', STATIC);
        expect(notAList.ok).toBe(true);
        if (notAList.ok) {
            expect(notAList.unsupported).toEqual([
                { path: 'services', message: 'Expected a list of service definitions.' },
            ]);
        }

        const emptyList = importYaml('services: []\n', STATIC);
        expect(emptyList.ok).toBe(true);
        if (emptyList.ok) {
            expect(emptyList.sets).toEqual({});
            expect(emptyList.unsupported).toEqual([]);
        }

        const notAMapping = importYaml('services:\n  - just-a-string\n', STATIC);
        expect(notAMapping.ok).toBe(true);
        if (notAMapping.ok) {
            expect(notAMapping.unsupported).toEqual([
                { path: 'services[0]', message: 'Expected a mapping of service settings.' },
            ]);
        }
    });

    it('imports the Static Onboarding fixture into one service definition and flags the catalog tile block', () => {
        const outcome = importFixture('testEnabler5.yaml');
        expect(outcome.ok).toBe(true);
        if (!outcome.ok) return;
        expect(outcome.sets['Basic info'][0]).toEqual({ serviceId: 'sampleservice', title: 'Hello API ML' });
        expect(outcome.sets['URL for Static']).toEqual([{ instanceBaseUrls: 'http://localhost:8080' }]);
        expect(outcome.sets.URL[0]).toEqual({
            homePageRelativeUrl: '/home',
            statusPageRelativeUrl: '/application/info',
            healthCheckRelativeUrl: '/application/health',
        });
        expect(outcome.sets['Routes for Static & Node']).toEqual([
            { gatewayUrl: '/api/v1', serviceRelativeUrl: '/sampleservice/api/v1' },
        ]);
        expect(outcome.sets.Authentication[0]).toEqual({
            scheme: 'bypass',
            applid: '',
            headers: 'X-Certificate-Public',
        });
        expect(outcome.sets['API Info'][0]).toEqual({
            apiId: 'test.test.test',
            version: '1.1.1',
            gatewayUrl: '/api/v1',
        });
        expect(outcome.unsupported.map((entry) => entry.path)).toEqual([
            'catalogUiTiles.apicatalog.title',
            'catalogUiTiles.apicatalog.description',
        ]);

        const state = stateWithFixture('testEnabler5.yaml');
        expect(validateAll(state)).toEqual([]);
    });

    it('flags extra service definitions instead of dropping them silently', () => {
        const text = [
            'services:',
            '  - serviceId: first',
            '    title: First',
            '  - serviceId: second',
            '    title: Second',
        ].join('\n');
        const outcome = importYaml(text, STATIC);
        expect(outcome.ok).toBe(true);
        if (!outcome.ok) return;
        expect(outcome.unsupported.map((entry) => entry.path)).toContain('services[1]');
        expect(outcome.unsupported.find((entry) => entry.path === 'services[1]')?.message).toBe(
            'Only the first service definition is handled by the wizard.'
        );
        expect(outcome.sets['Basic info'][0].serviceId).toBe('first');
    });

    it('names a wrong-shaped branch as a field error and still imports the other supported values', () => {
        const text = [
            'services:',
            '  - serviceId: keptservice',
            '    title: Kept',
            '    routes: not-a-list',
            '    authentication:',
            '      scheme: bypass',
        ].join('\n');
        const outcome = importYaml(text, STATIC);
        expect(outcome.ok).toBe(true);
        if (!outcome.ok) return;
        expect(outcome.sets['Basic info'][0]).toEqual({ serviceId: 'keptservice', title: 'Kept' });
        expect(outcome.sets.Authentication[0]).toEqual({ scheme: 'bypass' });
        const problem = outcome.unsupported.find((entry) => entry.path === 'services[0].routes');
        expect(problem?.message).toBe('Expected a list for this repeated group.');
    });

    it('flags a structured value where a single value belongs', () => {
        const text = [
            'services:',
            '  - serviceId:',
            '      nested: value',
            '    title: Kept',
            '    instanceBaseUrls:',
            '      - http://localhost:8080',
        ].join('\n');
        const outcome = importYaml(text, STATIC);
        expect(outcome.ok).toBe(true);
        if (!outcome.ok) return;
        const problem = outcome.unsupported.find((entry) => entry.path === 'services[0].serviceId');
        expect(problem).toBeDefined();
        expect(outcome.sets['Basic info'][0].title).toBe('Kept');
        expect(outcome.sets['URL for Static']).toEqual([{ instanceBaseUrls: 'http://localhost:8080' }]);
    });

    it('flags missing mandatory values of a partially imported configuration before export', () => {
        let state = stateWithFixture('testEnabler5.yaml');
        state = wizardReducer(state, {
            type: 'edit-field',
            category: 'Description',
            setIndex: 0,
            field: 'description',
            value: '',
        });
        state = wizardReducer(state, {
            type: 'edit-field',
            category: 'Routes for Static & Node',
            setIndex: 0,
            field: 'gatewayUrl',
            value: '',
        });
        const missing = validateAll(state)
            .filter((issue) => issue.message === 'A value is required.')
            .map((issue) => `${issue.category}.${issue.field}`);
        // The API Info gateway URL follows the Routes group it mirrors.
        expect(missing).toEqual([
            'Description.description',
            'Routes for Static & Node.gatewayUrl',
            'API Info.gatewayUrl',
        ]);
    });

    it('round-trips the Static Onboarding fixture semantically through import and generated output', () => {
        const state = stateWithFixture('testEnabler5.yaml');
        expect(outputOf(state)).toEqual({
            services: [
                {
                    serviceId: 'sampleservice',
                    title: 'Hello API ML',
                    description:
                        'Applications which demonstrate how to make a service integrated to the API Mediation Layer ecosystem',
                    instanceBaseUrls: ['http://localhost:8080'],
                    homePageRelativeUrl: '/home',
                    statusPageRelativeUrl: '/application/info',
                    healthCheckRelativeUrl: '/application/health',
                    routes: [{ gatewayUrl: '/api/v1', serviceRelativeUrl: '/sampleservice/api/v1' }],
                    authentication: { scheme: 'bypass' },
                    apiInfo: [{ apiId: 'test.test.test', version: '1.1.1', gatewayUrl: '/api/v1' }],
                },
            ],
        });
    });
});
