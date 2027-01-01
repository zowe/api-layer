/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { findMethod, methodById, ONBOARDING_METHODS, reviewStepIndex, stepCopy } from './methods';
import type { MethodId } from './methods';

describe('onboarding methods', () => {
    it('offers Static Onboarding as the only onboarding method', () => {
        expect(ONBOARDING_METHODS.map((method) => method.id)).toEqual(['static-onboarding']);
        expect(ONBOARDING_METHODS.map((method) => method.name)).toEqual(['Static Onboarding']);
        expect(ONBOARDING_METHODS.some((method) => /micronaut/i.test(`${method.id} ${method.name}`))).toBe(false);
    });

    it('does not resolve the removed enabler or Direct Call to Eureka methods', () => {
        ['plain-java', 'spring', 'node-js', 'python', 'direct-eureka'].forEach((id) => {
            expect(findMethod(id)).toBeUndefined();
        });
        expect(ONBOARDING_METHODS.some((method) => /direct-eureka|eureka/i.test(`${method.id} ${method.name}`))).toBe(
            false
        );
        expect(findMethod('static-onboarding')?.name).toBe('Static Onboarding');
    });

    it('throws from methodById for a method id that is not configured', () => {
        expect(() => methodById('plain-java' as unknown as MethodId)).toThrow('Unknown onboarding method');
        expect(() => methodById('direct-eureka' as unknown as MethodId)).toThrow('Unknown onboarding method');
    });

    it('gives Static Onboarding its field order, defaults, dependencies and repeatable groups', () => {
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
        // Categories keep their order (it is the key order of the generated YAML); the steps group them.
        expect(method.navOrder).toEqual(['Service', 'Routes & APIs', 'Authentication']);
        expect(method.categories.map((category) => category.nav)).toEqual([
            'Service',
            'Service',
            'Service',
            'Service',
            'Routes & APIs',
            'Authentication',
            'Routes & APIs',
        ]);

        const basic = method.categories[0];
        expect(basic.template.serviceId.maxLength).toBe(40);
        expect(basic.template.serviceId.lowercase).toBe(true);
        expect(basic.template.serviceId.value).toBe('');

        const url = method.categories.find((category) => category.text === 'URL for Static');
        expect(url).toMatchObject({ indentation: 'instanceBaseUrls', multiple: true, noKey: true });

        const routes = method.categories.find((category) => category.text === 'Routes for Static & Node');
        expect(Object.keys(routes?.template ?? {})).toEqual(['gatewayUrl', 'serviceRelativeUrl']);
        expect(routes?.multiple).toBe(true);
        expect(routes?.indentation).toBe('routes');
        expect(routes?.minions).toEqual({ 'API Info': ['gatewayUrl'] });
        expect(routes?.template.gatewayUrl.regexRestriction?.[0].value).toBe('^(/[a-z]+\\/v\\d+)$');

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
    });

    it('skips the undefined Service info category and starts on the service without a method step', () => {
        const method = methodById('static-onboarding');
        expect(method.categories.some((category) => category.text === 'Service info')).toBe(false);
        expect(method.steps.map((step) => step.label)).toEqual([
            'Service',
            'Routes & APIs',
            'Authentication',
            'Review',
        ]);
        expect(method.steps.map((step) => step.index)).toEqual([0, 1, 2, 3]);
        expect(reviewStepIndex(method)).toBe(3);
    });

    it('gives every step a heading and a one-line purpose', () => {
        const method = methodById('static-onboarding');
        expect(method.steps.map((step) => stepCopy(step).title)).toEqual([
            'Service details',
            'Routes & APIs',
            'Authentication',
            'Review definition',
        ]);
        method.steps.forEach((step) => expect(stepCopy(step).description).not.toBe(''));
    });

    it('labels the fields with short names and puts examples into the hint', () => {
        const method = methodById('static-onboarding');
        const field = (category: string, key: string) =>
            method.categories.find((entry) => entry.text === category)?.template[key];
        expect(field('Basic info', 'serviceId')?.question).toBe('Service ID');
        expect(field('Basic info', 'title')?.question).toBe('Display name');
        expect(field('Description', 'description')).toMatchObject({ question: 'Description', type: 'textarea' });
        expect(field('URL for Static', 'instanceBaseUrls')?.question).toBe('Base URL');
        expect(field('Routes for Static & Node', 'gatewayUrl')?.question).toBe('Gateway path');
        expect(field('Routes for Static & Node', 'serviceRelativeUrl')?.question).toBe('Service path');
        expect(field('Authentication', 'scheme')?.question).toBe('Authentication scheme');
        expect(field('Authentication', 'applid')?.question).toBe('Application ID (APPLID)');
        expect(field('API Info', 'apiId')?.question).toBe('API ID');
        expect(field('API Info', 'version')?.question).toBe('API version');
        // The gateway path of an API uses the same leading-slash format the validation expects.
        expect(field('API Info', 'gatewayUrl')?.tooltip).toBe('Format: /api/vX, Example: /api/v1');
        method.categories.forEach((category) =>
            Object.values(category.template).forEach((entry) => expect(entry.question).not.toMatch(/[:?]$/))
        );
    });
});
