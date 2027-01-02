/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import type { CategoryConfig, OnboardingMethod } from './methods';
import type { FieldIssue } from './wizardState';
import type { SetValues } from './yamlOutput';

/**
 * How the onboarding form presents the configured categories. The categories and their field
 * definitions stay the single source of the generated YAML; this module only decides headings,
 * the names of repeated items, which optional fields fold away and which fields span the form.
 */
export const INSTANCES_CATEGORY = 'URL for Static';
export const ROUTES_CATEGORY = 'Routes for Static & Node';
export const API_CATEGORY = 'API Info';
export const AUTHENTICATION_CATEGORY = 'Authentication';

export interface CategoryPresentation {
    /** Section heading; without one the fields continue the step. */
    heading?: string;
    /** Name of one repeated set, numbered in the form ("Route 2"). */
    itemLabel?: string;
    /** Title of the disclosure that holds the optional fields of a set. */
    optionalTitle?: string;
    /** Fields that span both columns of the form grid. */
    wideFields?: string[];
}

const PRESENTATION: Record<string, CategoryPresentation> = {
    Description: { wideFields: ['description'] },
    [INSTANCES_CATEGORY]: { heading: 'Service instances', itemLabel: 'Instance', wideFields: ['instanceBaseUrls'] },
    URL: {
        optionalTitle: 'Home, status and health paths',
        wideFields: ['homePageRelativeUrl', 'statusPageRelativeUrl', 'healthCheckRelativeUrl'],
    },
    [ROUTES_CATEGORY]: { heading: 'Routes', itemLabel: 'Route' },
    [API_CATEGORY]: {
        itemLabel: 'API',
        optionalTitle: 'OpenAPI and documentation links',
        wideFields: ['gatewayUrl', 'swaggerUrl', 'documentationUrl'],
    },
};

export function presentationOf(categoryText: string): CategoryPresentation {
    return PRESENTATION[categoryText] ?? {};
}

export function isWideField(categoryText: string, fieldKey: string): boolean {
    return presentationOf(categoryText).wideFields?.includes(fieldKey) === true;
}

const AUTH_SCHEME_DESCRIPTIONS: Record<string, string> = {
    bypass: 'The gateway passes requests through without adding credentials. The service handles authentication itself.',
    zoweJwt: 'The service accepts the Zowe JWT. The gateway passes the token of the authenticated user to the service.',
    httpBasicPassTicket:
        'The gateway generates a PassTicket for the user and sends it to the service as HTTP Basic credentials. Enter the APPLID the PassTicket is generated for.',
    zosmf: 'The service uses z/OSMF authentication. The gateway obtains a z/OSMF token for the user and sends it to the service.',
    x509: 'The service expects the client certificate. The gateway sends the certificate information in the request header you choose.',
};

export function authSchemeDescription(scheme: string): string {
    return AUTH_SCHEME_DESCRIPTIONS[scheme] ?? '';
}

/**
 * The API at index `i` belongs to the route at index `i` (the configuration keeps the API gateway
 * path in step with its route). While both carry the same path the form shows it once, on the route.
 */
export function isApiGatewayLinked(sets: Record<string, SetValues[]>, apiIndex: number): boolean {
    const route = sets[ROUTES_CATEGORY]?.[apiIndex];
    const apiSet = sets[API_CATEGORY]?.[apiIndex];
    if (route === undefined || apiSet === undefined) {
        return false;
    }
    return String(apiSet.gatewayUrl ?? '') === String(route.gatewayUrl ?? '');
}

/** Problems the form shows: a linked API gateway path reports through its route field. */
export function shownIssues(issues: FieldIssue[], sets: Record<string, SetValues[]>): FieldIssue[] {
    return issues.filter(
        (issue) =>
            !(
                issue.category === API_CATEGORY &&
                issue.field === 'gatewayUrl' &&
                isApiGatewayLinked(sets, issue.setIndex)
            )
    );
}

/** Gateway paths an API without its own route can use; the current value is always offered. */
export function gatewayPathChoices(sets: Record<string, SetValues[]>, current: string): string[] {
    const choices: string[] = [];
    (sets[ROUTES_CATEGORY] ?? []).forEach((route) => {
        const path = String(route.gatewayUrl ?? '').trim();
        if (path !== '' && !choices.includes(path)) {
            choices.push(path);
        }
    });
    if (!choices.includes(current)) {
        choices.unshift(current);
    }
    return choices;
}

/** Label of a field for messages: the field name plus its numbered item where items repeat. */
export function issueLabel(issue: Pick<FieldIssue, 'category' | 'setIndex' | 'label'>): string {
    const { itemLabel } = presentationOf(issue.category);
    return itemLabel === undefined ? issue.label : `${issue.label} (${itemLabel} ${issue.setIndex + 1})`;
}

export function fieldLabel(method: OnboardingMethod, categoryText: string, fieldKey: string): string {
    const category: CategoryConfig | undefined = method.categories.find((entry) => entry.text === categoryText);
    return category?.template[fieldKey]?.question ?? fieldKey;
}
