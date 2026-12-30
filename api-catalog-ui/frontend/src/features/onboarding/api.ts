/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import getBaseUrl from '../../helpers/urls';

/**
 * Onboarding wizard contracts (brief §4 "Wizard permission" and "Static mutations").
 *
 * - `POST /gateway/auth/check` with the ZOWE / APIML.SERVICES / READ payload: a 204 enables direct
 *   saving; any other answer (denial, unknown permission, a failed check) leaves copying available.
 * - `POST /static-api/generate` with the raw YAML body and the `Service-Id` header: 201 succeeds,
 *   409 requires an explicit confirmation and then `POST /static-api/override` with the same
 *   reviewed payload and service ID. The server remains decisive: a refusal is shown as a
 *   permission outcome and never overwrites an existing definition.
 */
export const AUTHORIZATION_BODY = {
    resourceClass: 'ZOWE',
    resourceName: 'APIML.SERVICES',
    accessLevel: 'READ',
} as const;

export interface AuthorizationResult {
    granted: boolean;
    /** Why direct saving is unavailable; shown next to the copyable output. */
    reason?: string;
}

export interface StaticSaveResult {
    status: 'created' | 'conflict' | 'error';
    statusCode: number;
    message?: string;
}

export interface OnboardingApi {
    checkAuthorization(): Promise<AuthorizationResult>;
    generateStaticDefinition(yaml: string, serviceId: string): Promise<StaticSaveResult>;
    overrideStaticDefinition(yaml: string, serviceId: string): Promise<StaticSaveResult>;
}

function gatewayBase(): string {
    const configured = import.meta.env.VITE_GATEWAY_URL;
    return typeof configured === 'string' ? configured : '';
}

async function postAuthorizationCheck(fetchImpl: typeof fetch): Promise<AuthorizationResult> {
    try {
        const response = await fetchImpl(`${gatewayBase()}/gateway/auth/check`, {
            method: 'POST',
            credentials: 'include',
            headers: {
                'Content-Type': 'application/json',
                'X-Requested-With': 'XMLHttpRequest',
            },
            body: JSON.stringify(AUTHORIZATION_BODY),
        });
        if (response.status === 204) {
            return { granted: true };
        }
        return {
            granted: false,
            reason: `The authorization check answered ${response.status}; direct saving is unavailable.`,
        };
    } catch {
        return {
            granted: false,
            reason: 'The authorization check could not be completed; direct saving is unavailable.',
        };
    }
}

async function postStaticDefinition(
    fetchImpl: typeof fetch,
    endpoint: 'generate' | 'override',
    yaml: string,
    serviceId: string
): Promise<StaticSaveResult> {
    const base = String(getBaseUrl(undefined, undefined));
    try {
        const response = await fetchImpl(`${base}/static-api/${endpoint}`, {
            method: 'POST',
            credentials: 'include',
            headers: {
                'Content-Type': 'text/plain;charset=UTF-8',
                'X-Requested-With': 'XMLHttpRequest',
                'Service-Id': serviceId,
            },
            body: yaml,
        });
        const message = await response.text().catch(() => '');
        const trimmed = message.trim();
        if (response.status === 201) {
            return { status: 'created', statusCode: 201, ...(trimmed === '' ? {} : { message: trimmed }) };
        }
        if (response.status === 409) {
            return { status: 'conflict', statusCode: 409, ...(trimmed === '' ? {} : { message: trimmed }) };
        }
        return {
            status: 'error',
            statusCode: response.status,
            message: trimmed === '' ? `Request failed with status ${response.status}` : trimmed,
        };
    } catch {
        return { status: 'error', statusCode: 0, message: 'The request could not be sent.' };
    }
}

/** The application's API adapter; tests replace it through the component's `api` prop. */
export const onboardingApi: OnboardingApi = {
    checkAuthorization: () => postAuthorizationCheck((...args) => fetch(...args)),
    generateStaticDefinition: (yaml, serviceId) =>
        postStaticDefinition((...args) => fetch(...args), 'generate', yaml, serviceId),
    overrideStaticDefinition: (yaml, serviceId) =>
        postStaticDefinition((...args) => fetch(...args), 'override', yaml, serviceId),
};
