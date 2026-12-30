/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import {
    DIRECT_EUREKA_INSTRUCTIONS,
    DIRECT_EUREKA_REQUEST_EXAMPLE,
    methodById,
    methodDescription,
    ONBOARDING_METHODS,
    reviewStepIndex,
} from './methods';

describe('onboarding methods', () => {
    it('keeps the six onboarding methods in order with stable ids and no Micronaut', () => {
        expect(ONBOARDING_METHODS.map((method) => method.id)).toEqual([
            'plain-java',
            'spring',
            'node-js',
            'python',
            'static-onboarding',
            'direct-eureka',
        ]);
        expect(ONBOARDING_METHODS.map((method) => method.name)).toEqual([
            'Plain Java Enabler',
            'Spring Enabler',
            'Node JS Enabler',
            'Python Enabler',
            'Static Onboarding',
            'Direct Call to Eureka',
        ]);
        expect(ONBOARDING_METHODS.some((method) => /micronaut/i.test(`${method.id} ${method.name}`))).toBe(false);
    });

    it('gives the Plain Java method its field order, defaults, dependencies and repeatable groups', () => {
        const method = methodById('plain-java');
        expect(method.categories.map((category) => category.text)).toEqual([
            'Basic info',
            'Description',
            'Base URL',
            'IP address info',
            'Prefer IP address',
            'URL',
            'Discovery Service URL',
            'Routes',
            'Authentication',
            'API Info',
            'SSL',
        ]);
        expect(method.navOrder).toEqual([
            'Basics',
            'IP info',
            'URL',
            'Discovery Service URL',
            'Routes',
            'Authentication',
            'API Info',
            'SSL',
        ]);

        const basic = method.categories[0];
        expect(basic.template.serviceId.maxLength).toBe(40);
        expect(basic.template.serviceId.lowercase).toBe(true);
        expect(basic.template.serviceId.value).toBe('');
        const preferIp = method.categories.find((category) => category.text === 'Prefer IP address');
        expect(preferIp?.template.preferIpAddress.value).toBe(false);
        const ssl = method.categories.find((category) => category.text === 'SSL');
        expect(ssl?.template.protocol).toMatchObject({ value: 'TLSv1.2', hide: true });

        const authentication = method.categories.find((category) => category.text === 'Authentication');
        expect(authentication?.template.scheme.options).toEqual([
            'bypass',
            'zoweJwt',
            'httpBasicPassTicket',
            'zosmf',
            'x509',
        ]);
        expect(authentication?.template.applid.dependencies).toEqual({ scheme: 'httpBasicPassTicket' });
        expect(authentication?.template.headers.dependencies).toEqual({ scheme: 'x509' });

        const routes = method.categories.find((category) => category.text === 'Routes');
        expect(routes?.multiple).toBe(true);
        expect(routes?.minions).toEqual({ 'API Info': ['gatewayUrl'] });
        expect(routes?.template.gatewayUrl.regexRestriction?.[0].value).toBe('^(/[a-z]+\\/v\\d+)$');
        const discovery = method.categories.find((category) => category.text === 'Discovery Service URL');
        expect(discovery).toMatchObject({ multiple: true, noKey: true });
    });

    it('gives the Spring method its nested indentation, hidden defaults and minions', () => {
        const method = methodById('spring');
        expect(method.categories.map((category) => category.nav)).toEqual([
            'Basics',
            'Basics',
            'Basics',
            'Basics',
            'Scheme info',
            'IP & URL',
            'IP & URL',
            'IP & URL',
            'Discovery Service URL',
            'Routes',
            'API Info',
            'Auth & SSL',
            'Auth & SSL',
        ]);
        const spring = method.categories.find((category) => category.text === 'Spring');
        expect(spring?.indentation).toBe('spring/application');
        expect(spring?.template.name).toMatchObject({ value: '${apiml.service.serviceId}', hide: true });
        const enable = method.categories.find((category) => category.text === 'Enable');
        expect(enable?.indentation).toBe('apiml');
        expect(enable?.template.enabled.value).toBe(false);
        const scheme = method.categories.find((category) => category.text === 'Scheme info');
        expect(scheme?.indentation).toBe('apiml/service');
        expect(scheme?.template.scheme.value).toBe('https');
        expect(scheme?.template.contextPath).toMatchObject({ value: '/${apiml.service.serviceId}', hide: true });
        const apiInfo = method.categories.find((category) => category.text === 'API Info');
        expect(apiInfo?.multiple).toBe(true);
        expect(apiInfo?.template.swaggerUrl.hide).toBe(true);
        expect(apiInfo?.template.swaggerUrl.value).toBe(
            '${apiml.service.scheme}://${apiml.service.hostname}:${apiml.service.port}${apiml.service.contextPath}'
        );
        const routes = method.categories.find((category) => category.text === 'Routes');
        expect(routes).toMatchObject({ indentation: 'apiml/service/routes', multiple: true });
        expect(routes?.minions).toEqual({ 'API Info': ['gatewayUrl'] });
    });

    it('gives Node JS and Python the same non-Java fields and defaults', () => {
        const node = methodById('node-js');
        const python = methodById('python');
        expect(node.categories.map((category) => category.text)).toEqual([
            'Eureka',
            'Instance',
            'Metadata',
            'SSL for Python',
        ]);
        expect(python.categories.map((category) => category.text)).toEqual(
            node.categories.map((category) => category.text)
        );
        expect(node.navOrder).toEqual(['Basics', 'Instance', 'Instance metadata', 'SSL']);
        const eureka = node.categories[0];
        expect(eureka.template.maxRetries).toMatchObject({ value: 30, hide: true });
        expect(eureka.template.port.value).toBe('');
        const instance = node.categories[1];
        expect(instance.template.app).toMatchObject({ value: '${serviceId}', hide: true });
        expect(instance.template.homePageUrl.value).toBe('${homePageRelativeUrl}');
        expect(instance.template.securePortEnabled.value).toBe(true);
        const metadata = node.categories[2];
        expect(metadata.indentation).toBe('instance/metadata');
        expect(metadata.template['apiml.routes.api_v1.gatewayUrl']).toMatchObject({
            value: '${routes.gatewayUrl}',
            hide: true,
        });
        expect(metadata.template['apiml.catalog.tile.id']).toBeUndefined();
    });

    it('wraps Static Onboarding inside services and skips the undefined Service info category', () => {
        const method = methodById('static-onboarding');
        expect(method.categories.map((category) => category.text)).toEqual([
            'Basic info',
            'Description',
            'URL for Static',
            'URL',
            'Routes for Static & Node',
            'Authentication',
            'API Info',
        ]);
        expect(method.categories.every((category) => category.inArr)).toBe(true);
        const url = method.categories.find((category) => category.text === 'URL for Static');
        expect(url).toMatchObject({ indentation: 'instanceBaseUrls', multiple: true, noKey: true });
        const routes = method.categories.find((category) => category.text === 'Routes for Static & Node');
        expect(Object.keys(routes?.template ?? {})).toEqual(['gatewayUrl', 'serviceRelativeUrl']);
    });

    it('leaves Direct Call to Eureka without a category list and keeps a copyable request example', () => {
        const method = methodById('direct-eureka');
        expect(method.kind).toBe('direct-eureka');
        expect(method.categories).toEqual([]);
        expect(method.steps.map((step) => step.label)).toEqual(['Method', 'Review']);
        expect(reviewStepIndex(method)).toBe(1);
        expect(DIRECT_EUREKA_INSTRUCTIONS).toContain('POST');
        expect(DIRECT_EUREKA_INSTRUCTIONS).toContain('/apps/');
        expect(DIRECT_EUREKA_INSTRUCTIONS).toContain('does not send this request');
        const example = JSON.parse(DIRECT_EUREKA_REQUEST_EXAMPLE) as { instance: Record<string, unknown> };
        expect(example.instance.app).toBe('<serviceId>');
        expect(example.instance.status).toBe('UP');
        expect(example.instance.securePort).toEqual({ $: '<port>', '@enabled': true });
    });

    it('describes every method for the method step', () => {
        ONBOARDING_METHODS.forEach((method) => {
            expect(methodDescription(method)).not.toBe('');
        });
    });
});
