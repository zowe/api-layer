/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { findMethod, methodById, methodDescription, ONBOARDING_METHODS, reviewStepIndex } from './methods';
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
        expect(method.navOrder).toEqual(['Basics', 'URL', 'Routes', 'Authentication', 'API Info']);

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

    it('skips the undefined Service info category and keeps a step before review', () => {
        const method = methodById('static-onboarding');
        expect(method.categories.some((category) => category.text === 'Service info')).toBe(false);
        expect(method.steps.map((step) => step.label)).toEqual([
            'Method',
            'Basics',
            'URL',
            'Routes',
            'Authentication',
            'API Info',
            'Review',
        ]);
        expect(reviewStepIndex(method)).toBe(6);
        expect(methodDescription(method)).not.toBe('');
    });
});
