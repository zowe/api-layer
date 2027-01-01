/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { methodById } from './methods';
import {
    API_CATEGORY,
    authSchemeDescription,
    fieldLabel,
    gatewayPathChoices,
    isApiGatewayLinked,
    isWideField,
    issueLabel,
    presentationOf,
    ROUTES_CATEGORY,
    shownIssues,
} from './presentation';
import type { FieldIssue } from './wizardState';

const routeSets = (...paths: string[]) => paths.map((gatewayUrl) => ({ gatewayUrl, serviceRelativeUrl: '/x' }));
const apiSets = (...paths: string[]) => paths.map((gatewayUrl) => ({ apiId: 'a', version: '1.0.0', gatewayUrl }));

function issue(category: string, field: string, setIndex: number): FieldIssue {
    return { category, field, setIndex, stepIndex: 1, label: 'Gateway path', message: 'Format: /api/vX' };
}

describe('onboarding presentation', () => {
    it('presents a category without its own settings as plain fields', () => {
        expect(presentationOf('Basic info')).toEqual({});
        expect(isWideField('Basic info', 'serviceId')).toBe(false);
        expect(isWideField('Description', 'description')).toBe(true);
    });

    it('describes every configured authentication scheme and nothing for an unknown one', () => {
        const scheme = methodById('static-onboarding').categories.find((c) => c.text === 'Authentication')?.template
            .scheme;
        (scheme?.options ?? []).forEach((option) => expect(authSchemeDescription(option)).not.toBe(''));
        expect(authSchemeDescription('safIdt')).toBe('');
    });

    it('links an API to the route at its index only while both carry the same gateway path', () => {
        const sets = { [ROUTES_CATEGORY]: routeSets('/api/v1'), [API_CATEGORY]: apiSets('/api/v1', '/api/v1') };
        expect(isApiGatewayLinked(sets, 0)).toBe(true);
        expect(isApiGatewayLinked(sets, 1)).toBe(false);
        expect(isApiGatewayLinked({ ...sets, [API_CATEGORY]: apiSets('/api/v2') }, 0)).toBe(false);
        expect(isApiGatewayLinked({}, 0)).toBe(false);
    });

    it('reports a linked API gateway problem once, through its route', () => {
        const sets = { [ROUTES_CATEGORY]: routeSets('api/v1'), [API_CATEGORY]: apiSets('api/v1', 'api/v1') };
        const issues = [
            issue(ROUTES_CATEGORY, 'gatewayUrl', 0),
            issue(API_CATEGORY, 'gatewayUrl', 0),
            issue(API_CATEGORY, 'gatewayUrl', 1),
        ];
        expect(shownIssues(issues, sets)).toEqual([issues[0], issues[2]]);
    });

    it('offers the distinct route gateway paths and keeps the current value of an API', () => {
        const sets = { [ROUTES_CATEGORY]: routeSets('/api/v1', '/api/v1', '', '/api/v2') };
        expect(gatewayPathChoices(sets, '/api/v2')).toEqual(['/api/v1', '/api/v2']);
        expect(gatewayPathChoices(sets, '/legacy/v0')).toEqual(['/legacy/v0', '/api/v1', '/api/v2']);
        expect(gatewayPathChoices({}, '')).toEqual(['']);
    });

    it('names repeated items in messages and falls back to the field key', () => {
        expect(issueLabel({ category: ROUTES_CATEGORY, setIndex: 1, label: 'Gateway path' })).toBe(
            'Gateway path (Route 2)'
        );
        expect(issueLabel({ category: 'Basic info', setIndex: 0, label: 'Service ID' })).toBe('Service ID');
        const method = methodById('static-onboarding');
        expect(fieldLabel(method, 'Basic info', 'title')).toBe('Display name');
        expect(fieldLabel(method, 'Basic info', 'unknown')).toBe('unknown');
        expect(fieldLabel(method, 'No such category', 'title')).toBe('title');
    });
});
