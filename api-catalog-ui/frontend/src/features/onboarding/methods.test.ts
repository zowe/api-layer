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
    findMethod,
    methodById,
    methodDescription,
    OFFERED_METHOD_IDS,
    ONBOARDING_METHODS,
    reviewStepIndex,
} from './methods';
import type { MethodId } from './methods';

describe('onboarding methods', () => {
    it('offers Static Onboarding as the only onboarding method', () => {
        expect(OFFERED_METHOD_IDS).toEqual(['static-onboarding']);
        expect(ONBOARDING_METHODS.map((method) => method.id)).toEqual(['static-onboarding']);
        expect(ONBOARDING_METHODS.map((method) => method.name)).toEqual(['Static Onboarding']);
        expect(ONBOARDING_METHODS.some((method) => /micronaut/i.test(`${method.id} ${method.name}`))).toBe(false);
    });

    it('keeps the enabler definitions configured without offering them in the wizard', () => {
        ['plain-java', 'spring', 'node-js', 'python'].forEach((id) => {
            expect(findMethod(id)?.id).toBe(id);
            expect(ONBOARDING_METHODS.some((method) => method.id === id)).toBe(false);
        });
    });

    it('does not offer the removed Direct Call to Eureka method', () => {
        expect(ONBOARDING_METHODS.some((method) => /direct-eureka|eureka/i.test(`${method.id} ${method.name}`))).toBe(
            false
        );
        expect(findMethod('direct-eureka')).toBeUndefined();
        expect(findMethod('static-onboarding')?.name).toBe('Static Onboarding');
    });

    it('throws from methodById for a method id that is no longer offered', () => {
        expect(() => methodById('direct-eureka' as unknown as MethodId)).toThrow('Unknown onboarding method');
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

    it('gives every remaining method a category list and at least one step before review', () => {
        ONBOARDING_METHODS.forEach((method) => {
            expect(method.categories.length).toBeGreaterThan(0);
            expect(method.steps.map((step) => step.label)).toContain('Method');
            expect(reviewStepIndex(method)).toBeGreaterThan(0);
        });
    });

    it('describes every method for the method step', () => {
        ONBOARDING_METHODS.forEach((method) => {
            expect(methodDescription(method)).not.toBe('');
        });
    });
});
