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
import type { MethodId, OnboardingMethod } from './methods';
import { importYaml } from './yamlImport';
import type { ImportOutcome } from './yamlImport';
import { buildYamlObject } from './yamlOutput';
import { initialState, validateAll, wizardReducer } from './wizardState';
import type { WizardState } from './wizardState';

const FIXTURES = join(__dirname, '..', '..', '..', 'cypress', 'fixtures', 'enabler-test-files');

function fixture(name: string): string {
    return readFileSync(join(FIXTURES, name), 'utf8');
}

function importFixture(name: string, method: OnboardingMethod): ImportOutcome {
    return importYaml(fixture(name), method);
}

function stateWithFixture(methodId: MethodId, name: string): WizardState {
    const method = methodById(methodId);
    const outcome = importFixture(name, method);
    if (!outcome.ok) {
        throw new Error(outcome.error);
    }
    const selected = wizardReducer(initialState(), { type: 'select-method', methodId });
    return wizardReducer(selected, { type: 'import-result', fileName: name, outcome });
}

function outputOf(methodId: MethodId, state: WizardState): unknown {
    return load(JSON.stringify(buildYamlObject(methodById(methodId), state.sets)), { schema: JSON_SCHEMA });
}

describe('YAML import', () => {
    it('reports a malformed file with the parser location and leaves the inputs unchanged', () => {
        const outcome = importYaml('services:\n  - serviceId: [unclosed\n', methodById('static-onboarding'));
        expect(outcome.ok).toBe(false);
        if (outcome.ok) return;
        expect(outcome.error).toContain('The YAML file is not valid');
        expect(outcome.error).toMatch(/\(\d+:\d+\)/);
    });

    it('rejects an empty file and a non-mapping document', () => {
        const empty = importYaml('   \n', methodById('plain-java'));
        expect(empty).toEqual({ ok: false, error: 'The file is empty. Choose a YAML configuration file.' });
        const list = importYaml('- one\n- two\n', methodById('plain-java'));
        expect(list.ok).toBe(false);
        if (!list.ok) {
            expect(list.error).toContain('mapping of settings');
        }
    });

    it('keeps the current inputs when a malformed file is imported into a filled wizard', () => {
        let state = wizardReducer(initialState(), { type: 'select-method', methodId: 'plain-java' });
        state = wizardReducer(state, {
            type: 'edit-field',
            category: 'Basic info',
            setIndex: 0,
            field: 'serviceId',
            value: 'kept',
        });
        const outcome = importYaml('serviceId: [broken\n', methodById('plain-java'));
        state = wizardReducer(state, { type: 'import-result', fileName: 'broken.yaml', outcome });
        expect(state.importError).toContain('The YAML file is not valid');
        expect(state.sets['Basic info'][0].serviceId).toBe('kept');
        expect(state.importReport).toBeNull();
    });

    it('imports the Plain Java fixture, preserving booleans, lists and placeholders-free values', () => {
        const outcome = importFixture('testEnabler1.yaml', methodById('plain-java'));
        expect(outcome.ok).toBe(true);
        if (!outcome.ok) return;
        expect(outcome.sets['Basic info'][0]).toEqual({
            serviceId: 'enablerjavasampleapp',
            title: 'Onboarding Enabler Java Sample App',
        });
        expect(outcome.sets.Description[0].description).toBe(
            'Example for exposing a Jersey REST API using Onboarding Enabler Java'
        );
        expect(outcome.sets['Base URL'][0].baseUrl).toBe('https://localhost:10016/enablerJavaSampleApp');
        expect(outcome.sets['IP address info'][0].serviceIpAddress).toBe('127.0.0.1');
        expect(outcome.sets['Prefer IP address'][0].preferIpAddress).toBe(true);
        expect(outcome.sets.URL[0]).toEqual({
            statusPageRelativeUrl: '/application/info',
            healthCheckRelativeUrl: '/application/health',
        });
        expect(outcome.sets['Discovery Service URL']).toEqual([
            { discoveryServiceUrls: 'https://localhost:10011/eureka' },
            { discoveryServiceUrls: 'https://localhost:10012/eureka' },
        ]);
        expect(outcome.sets.Routes).toEqual([
            { gatewayUrl: 'api/v1', serviceUrl: '/enablerJavaSampleApp/api/v1' },
            { gatewayUrl: 'ui/v1', serviceUrl: '/' },
        ]);
        expect(outcome.sets['API Info'][0]).toEqual({
            apiId: 'zowe.apiml.enabler.java.sample',
            version: '1.1.1',
            gatewayUrl: 'api/v1',
            swaggerUrl: 'https://localhost:10016/enablerJavaSampleApp/openapi.json',
        });
        expect(outcome.sets.SSL[0]).toMatchObject({
            verifySslCertificatesOfServices: true,
            keyStore: '../keystore/service/service.keystore.p12',
            keyStoreType: 'PKCS12',
            trustStoreType: 'PKCS12',
        });
        expect(outcome.unsupported.map((entry) => entry.path)).toEqual([
            'catalog.tile.id',
            'catalog.tile.title',
            'catalog.tile.description',
            'catalog.tile.version',
        ]);
    });

    it('imports the Spring fixture into the nested apiml.service paths with placeholders kept', () => {
        const outcome = importFixture('testEnabler2.yaml', methodById('spring'));
        expect(outcome.ok).toBe(true);
        if (!outcome.ok) return;
        expect(outcome.sets.Spring[0].name).toBe('${apiml.service.serviceId}');
        expect(outcome.sets.Enable[0]).toEqual({ enabled: true, enableUrlEncodedCharacters: false });
        expect(outcome.sets['Basic info'][0]).toEqual({ serviceId: 'test', title: 'Test' });
        expect(outcome.sets['Scheme info'][0]).toEqual({
            scheme: 'https',
            hostname: 'testhost',
            port: '12345',
            contextPath: '/${apiml.service.serviceId}',
        });
        expect(outcome.sets['Base URL'][0].baseUrl).toBe('https://testhost:12345');
        expect(outcome.sets.URL[0].homePageRelativeUrl).toBe('${apiml.service.contextPath}/');
        expect(outcome.sets['Discovery Service URL']).toEqual([{ discoveryServiceUrls: 'http://testhost:12345' }]);
        expect(outcome.sets.Routes[0]).toEqual({
            gatewayUrl: '/api/v1',
            serviceUrl: '/enablerJavaSampleApp/api/v1',
        });
        expect(outcome.sets['API Info'][0].swaggerUrl).toBe(
            '${apiml.service.scheme}://${apiml.service.hostname}:${apiml.service.port}${apiml.service.contextPath}'
        );
        expect(outcome.sets.Authentication[0].scheme).toBe('bypass');
        expect(outcome.unsupported.map((entry) => entry.path)).toEqual([
            'apiml.service.catalog.tile.id',
            'apiml.service.catalog.tile.title',
            'apiml.service.catalog.tile.description',
            'apiml.service.catalog.tile.version',
        ]);
        // The fixture keeps its placeholders; they resolve against the imported apiml.service fields.
        const state = stateWithFixture('spring', 'testEnabler2.yaml');
        expect(validateAll(state)).toEqual([]);
    });

    it('imports the Node JS fixture, keeps nested metadata and flags structured ports and unknown metadata', () => {
        const outcome = importFixture('testEnabler3.yaml', methodById('node-js'));
        expect(outcome.ok).toBe(true);
        if (!outcome.ok) return;
        expect(outcome.sets.Eureka[0]).toEqual({
            ssl: false,
            host: 'localhost',
            ipAddress: '127.0.0.1',
            port: '10011',
            servicePath: '/eureka/apps/',
            maxRetries: 30,
            requestRetryDelay: 1000,
            registryFetchInterval: 5,
        });
        expect(outcome.sets.Instance[0]).toEqual({
            app: '${serviceId}',
            vipAddress: '${serviceId}',
            instanceId: 'localhost:hwexpress:10039',
            homePageUrl: '${homePageRelativeUrl}',
            hostname: 'localhost',
            ipAddr: '127.0.0.1',
            secureVipAddress: '${serviceId}',
        });
        expect(outcome.sets.Metadata[0]).toEqual({
            'apiml.routes.api_v1.gatewayUrl': '${routes.gatewayUrl}',
            'apiml.routes.api_v1.serviceUrl': '${routes.serviceUrl}',
            'apiml.apiInfo.0.apiId': 'test.test',
            'apiml.apiInfo.0.gatewayUrl': '${routes.gatewayUrl}',
            'apiml.apiInfo.0.swaggerUrl': 'http://localhost:10039/swagger.json',
            'apiml.service.title': 'Test Service',
            'apiml.service.description': 'a service for testing',
        });
        expect(outcome.sets['SSL for Python'][0]).toEqual({
            certificate: 'ssl/localhost.keystore.cer',
            keyStore: 'ssl/localhost.keystore.cer',
            caFile: 'ssl/localhost.kpen',
            keyPassword: '123',
        });
        const unsupported = outcome.unsupported.map((entry) => entry.path);
        expect(unsupported).toContain('instance.port');
        expect(unsupported).toContain('instance.securePort');
        expect(unsupported).toContain('instance.dataCenterInfo.@class');
        expect(unsupported).toContain('instance.metadata.apiml.catalog.tile.id');
        expect(unsupported).not.toContain('instance.metadata.apiml.routes.api_v1.gatewayUrl');
        expect(outcome.unsupported.find((entry) => entry.path === 'instance.port')?.message).toBe(
            'Expected a single value.'
        );
    });

    it('imports the Python fixture with numeric ports and flags the ambiguous host name and scheme fields', () => {
        const outcome = importFixture('testEnabler4.yaml', methodById('python'));
        expect(outcome.ok).toBe(true);
        if (!outcome.ok) return;
        expect(outcome.sets.Eureka[0]).toMatchObject({ ssl: true, port: 10011, servicePath: '/eureka' });
        expect(outcome.sets.Instance[0]).toMatchObject({
            app: 'pythonservice',
            instanceId: 'localhost:pythonservice:10018',
            port: 10018,
            securePort: 10018,
            securePortEnabled: true,
            statusPageUrl: 'https://localhost:10018/pythonservice/application/info',
            healthCheckUrl: 'https://localhost:10018/pythonservice/application/health',
        });
        expect(outcome.sets.Metadata[0]['apiml.apiInfo.0.version']).toBe('1.0.0');
        const unsupported = outcome.unsupported.map((entry) => entry.path);
        expect(unsupported).toContain('instance.scheme');
        expect(unsupported).toContain('instance.hostName');
        expect(unsupported).toContain("instance.nonSecurePortEnabled'");
        expect(unsupported).toContain('instance.metadata.apiml.catalog.tile.title');

        const state = stateWithFixture('python', 'testEnabler4.yaml');
        const missing = validateAll(state)
            .filter((issue) => issue.category === 'Instance' && issue.message === 'A value is required.')
            .map((issue) => issue.field);
        expect(missing).toEqual(['hostname']);
    });

    it('imports the Static Onboarding fixture into one service definition and flags the catalog tile block', () => {
        const outcome = importFixture('testEnabler5.yaml', methodById('static-onboarding'));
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

        const state = stateWithFixture('static-onboarding', 'testEnabler5.yaml');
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
        const outcome = importYaml(text, methodById('static-onboarding'));
        expect(outcome.ok).toBe(true);
        if (!outcome.ok) return;
        expect(outcome.unsupported.map((entry) => entry.path)).toContain('services[1]');
        expect(outcome.unsupported.find((entry) => entry.path === 'services[1]')?.message).toBe(
            'Only the first service definition is handled by the wizard.'
        );
        expect(outcome.sets['Basic info'][0].serviceId).toBe('first');
    });

    it('names a wrong-shaped branch as a field error and still imports the other supported values', () => {
        const text = ['serviceId: keptservice', 'title: Kept', 'routes: not-a-list'].join('\n');
        const outcome = importYaml(text, methodById('plain-java'));
        expect(outcome.ok).toBe(true);
        if (!outcome.ok) return;
        expect(outcome.sets['Basic info'][0]).toEqual({ serviceId: 'keptservice', title: 'Kept' });
        const problem = outcome.unsupported.find((entry) => entry.path === 'routes');
        expect(problem?.message).toBe('Expected a list for this repeated group.');
    });

    it('flags missing mandatory values of a partially imported configuration before export', () => {
        const state = stateWithFixture('node-js', 'testEnabler3.yaml');
        const issues = validateAll(state);
        const missing = issues
            .filter((issue) => issue.category === 'Instance' && issue.message === 'A value is required.')
            .map((issue) => issue.field);
        expect(missing).toEqual(['port', 'securePort']);
    });

    it('round-trips the Plain Java fixture semantically through import and generated output', () => {
        const state = stateWithFixture('plain-java', 'testEnabler1.yaml');
        expect(outputOf('plain-java', state)).toEqual({
            serviceId: 'enablerjavasampleapp',
            title: 'Onboarding Enabler Java Sample App',
            description: 'Example for exposing a Jersey REST API using Onboarding Enabler Java',
            baseUrl: 'https://localhost:10016/enablerJavaSampleApp',
            serviceIpAddress: '127.0.0.1',
            preferIpAddress: true,
            statusPageRelativeUrl: '/application/info',
            healthCheckRelativeUrl: '/application/health',
            discoveryServiceUrls: ['https://localhost:10011/eureka', 'https://localhost:10012/eureka'],
            routes: [
                { gatewayUrl: 'api/v1', serviceUrl: '/enablerJavaSampleApp/api/v1' },
                { gatewayUrl: 'ui/v1', serviceUrl: '/' },
            ],
            authentication: { scheme: 'bypass' },
            apiInfo: [
                {
                    apiId: 'zowe.apiml.enabler.java.sample',
                    version: '1.1.1',
                    gatewayUrl: 'api/v1',
                    swaggerUrl: 'https://localhost:10016/enablerJavaSampleApp/openapi.json',
                },
            ],
            ssl: {
                verifySslCertificatesOfServices: true,
                protocol: 'TLSv1.2',
                keyAlias: 'localhost',
                keyPassword: 'password',
                keyStore: '../keystore/service/service.keystore.p12',
                keyStorePassword: 'password',
                keyStoreType: 'PKCS12',
                trustStore: '../keystore/service/service.truststore.p12',
                trustStorePassword: 'password',
                trustStoreType: 'PKCS12',
            },
        });
        // The fixture's `api/v1` does not carry the leading slash the route format requires.
        const routeIssues = validateAll(state).map((issue) => `${issue.category}.${issue.field}`);
        expect(routeIssues).toEqual(['Routes.gatewayUrl', 'Routes.gatewayUrl', 'API Info.gatewayUrl']);
    });

    it('round-trips the Spring fixture semantically through import and generated output', () => {
        const state = stateWithFixture('spring', 'testEnabler2.yaml');
        expect(outputOf('spring', state)).toEqual({
            spring: { application: { name: '${apiml.service.serviceId}' } },
            apiml: {
                enabled: true,
                enableUrlEncodedCharacters: false,
                service: {
                    serviceId: 'test',
                    title: 'Test',
                    description: 'A test',
                    scheme: 'https',
                    hostname: 'testhost',
                    port: '12345',
                    contextPath: '/${apiml.service.serviceId}',
                    baseUrl: 'https://testhost:12345',
                    homePageRelativeUrl: '${apiml.service.contextPath}/',
                    statusPageRelativeUrl: '${apiml.service.contextPath}/',
                    healthCheckRelativeUrl: '${apiml.service.contextPath}/',
                    discoveryServiceUrls: ['http://testhost:12345'],
                    routes: [{ gatewayUrl: '/api/v1', serviceUrl: '/enablerJavaSampleApp/api/v1' }],
                    apiInfo: [
                        {
                            apiId: 'test',
                            version: '1.0.0',
                            gatewayUrl: '/api/v1',
                            swaggerUrl:
                                '${apiml.service.scheme}://${apiml.service.hostname}:${apiml.service.port}${apiml.service.contextPath}',
                        },
                    ],
                    authentication: { scheme: 'bypass' },
                    ssl: {
                        verifySslCertificatesOfServices: true,
                        protocol: 'TLSv1.2',
                        keyAlias: 'test',
                        keyPassword: 'test',
                        keyStore: 'test',
                        keyStorePassword: 'test',
                        keyStoreType: 'PKCS12',
                        trustStore: 'test',
                        trustStorePassword: 'test',
                        trustStoreType: 'PKCS12',
                    },
                },
            },
        });
    });

    it('round-trips the Static Onboarding fixture semantically through import and generated output', () => {
        const state = stateWithFixture('static-onboarding', 'testEnabler5.yaml');
        expect(outputOf('static-onboarding', state)).toEqual({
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
