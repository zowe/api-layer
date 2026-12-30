/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { isApiError } from '../../api/errors';
import type { ApiError, ApiMessage } from '../../api/errors';

/**
 * Diagnostics (brief §5 "Diagnostics"): every failure the UI shows is classified so the user can
 * tell an unavailable service from a missing or invalid document, a permission refusal, a request
 * failure, a lost connection or an unknown route. Each diagnosis carries the cause, the action the
 * user can take, the APIML message number when the server returned one, permitted instance
 * information (only fields the server already sent to this client) and a redacted copyable text.
 */
export type DiagnosticKind =
    | 'unavailable-service'
    | 'missing-document'
    | 'invalid-document'
    | 'permission'
    | 'request-failed'
    | 'connectivity'
    | 'unknown-route'
    | 'unexpected';

export type DiagnosticSubject = 'catalog' | 'service' | 'document' | 'comparison' | 'overview' | 'route';

export interface DiagnoseContext {
    subject: DiagnosticSubject;
    serviceId?: string;
    apiKey?: string | null;
    /**
     * Existing lead sentence the screen shows before the reason. Screens keep their established
     * wording and the diagnosis appends the server's reason, message number and action.
     */
    lead?: string;
}

export interface Diagnostic {
    kind: DiagnosticKind;
    title: string;
    cause: string;
    action: string;
    messageNumber: string | null;
    instance: string | null;
    status: number | null;
    retryable: boolean;
    details: string;
}

/**
 * Redact credentials from any diagnostic text that can leave the page (clipboard, copy, logs).
 * The patterns cover URL userinfo, Authorization/Cookie headers, bearer/basic tokens, the
 * authentication cookie and password/secret/token key-value pairs.
 */
const REDACTIONS: ReadonlyArray<readonly [RegExp, string]> = [
    [/(\/\/)[^/@\s]+@/g, '$1[redacted]@'],
    [/\b(Authorization|Proxy-Authorization)\s*:\s*[^\n]*/gi, '$1: [redacted]'],
    [/\b(Cookie|Set-Cookie)\s*:\s*[^\n]*/gi, '$1: [redacted]'],
    [/\b(Bearer)\s+[A-Za-z0-9._~+/=-]+/gi, '$1 [redacted]'],
    [/\b(Basic)\s+[A-Za-z0-9+/=]{4,}/gi, '$1 [redacted]'],
    [
        /\b(apimlAuthenticationToken|access_token|id_token|refresh_token|private-token)\b\s*[:=]\s*[^\s;&,"'}]+/gi,
        '$1=[redacted]',
    ],
    [/\b(password|passwd|secret|client_secret|apiKey|token)\b(["']?\s*[:=]\s*["']?)[^\s"',;}&]+/gi, '$1$2[redacted]'],
];

export function redactDiagnostic(text: string): string {
    return REDACTIONS.reduce((current, [pattern, replacement]) => current.replace(pattern, replacement), text);
}

function subjectLabel(context: DiagnoseContext): string {
    switch (context.subject) {
        case 'catalog':
            return 'service list';
        case 'service':
            return 'service details';
        case 'document':
            return 'API documentation';
        case 'comparison':
            return 'API version comparison';
        case 'overview':
            return 'system overview';
        case 'route':
            return 'page';
        default:
            return 'API Catalog';
    }
}

function sentence(text: string): string {
    const trimmed = text.trim();
    if (trimmed === '') {
        return trimmed;
    }
    return /[.!?]$/.test(trimmed) ? trimmed : `${trimmed}.`;
}

function withLead(lead: string | undefined, reason: string | null): string {
    const cleanLead = lead === undefined ? '' : sentence(lead);
    if (reason === null || reason === '') {
        return cleanLead;
    }
    return cleanLead === '' ? sentence(reason) : `${cleanLead} ${sentence(reason)}`;
}

/** Instance fields the server attached to its messages; never derived from local addresses. */
function messageInstance(messages: readonly ApiMessage[]): string | null {
    const candidates = messages
        .map((message) =>
            [message.messageComponent, message.messageInstanceId, message.messageSource].filter(
                (part): part is string => typeof part === 'string' && part.trim() !== ''
            )
        )
        .find((parts) => parts.length > 0);
    return candidates === undefined ? null : redactDiagnostic(candidates.join(' · '));
}

/**
 * Why the server refused or failed the request, as far as the response tells us. Only an APIML
 * message or a plain-text body is surfaced; an empty JSON object carries no reason to show.
 */
function serverReason(error: ApiError): string | null {
    const message = error.messages[0];
    if (message !== undefined) {
        return `The server answered ${error.status} ${message.messageNumber}: ${message.messageContent}`;
    }
    const body = (error.bodyText ?? '').trim();
    if (body !== '' && !body.startsWith('{') && !body.startsWith('[')) {
        return `The server answered ${error.status}: ${body}`;
    }
    return null;
}

function detailsFor(diagnostic: Omit<Diagnostic, 'details'>, context: DiagnoseContext): string {
    const lines = [
        'API Catalog diagnostic',
        `Area: ${subjectLabel(context)}`,
        context.serviceId === undefined ? null : `Service: ${context.serviceId}`,
        context.apiKey === undefined || context.apiKey === null ? null : `API: ${context.apiKey}`,
        `Problem: ${diagnostic.kind}`,
        diagnostic.status === null ? null : `Status: ${diagnostic.status}`,
        diagnostic.messageNumber === null ? null : `Message number: ${diagnostic.messageNumber}`,
        diagnostic.instance === null ? null : `Instance: ${diagnostic.instance}`,
        `Cause: ${diagnostic.cause}`,
        `Action: ${diagnostic.action}`,
    ].filter((line): line is string => line !== null);
    return redactDiagnostic(lines.join('\n'));
}

function finish(diagnostic: Omit<Diagnostic, 'details'>, context: DiagnoseContext): Diagnostic {
    const redacted: Omit<Diagnostic, 'details'> = {
        ...diagnostic,
        cause: redactDiagnostic(diagnostic.cause),
        action: redactDiagnostic(diagnostic.action),
        instance: diagnostic.instance === null ? null : redactDiagnostic(diagnostic.instance),
    };
    return { ...redacted, details: detailsFor(redacted, context) };
}

/** Build a diagnosis for an outcome that is not an HTTP error (for example a refused refresh). */
export function createDiagnostic(
    fields: Omit<Diagnostic, 'details'>,
    context: DiagnoseContext = { subject: 'catalog' }
): Diagnostic {
    return finish(fields, context);
}

const DEFAULT_CAUSE: Record<DiagnosticSubject, string> = {
    catalog: 'The service list could not be retrieved.',
    service: 'The service details could not be retrieved.',
    document: 'The API document could not be retrieved.',
    comparison: 'The comparison could not be retrieved.',
    overview: 'The system overview could not be retrieved.',
    route: 'This page could not be loaded.',
};

/** Classify a failed request or unexpected error into a user-facing diagnosis. */
export function diagnose(error: unknown, context: DiagnoseContext): Diagnostic {
    const fallback = DEFAULT_CAUSE[context.subject];

    if (!isApiError(error)) {
        const unexpectedReason = error instanceof Error ? error.message.trim() : '';
        return finish(
            {
                kind: 'unexpected',
                title: 'Unexpected error',
                cause: withLead(context.lead ?? fallback, unexpectedReason === '' ? null : unexpectedReason),
                action: 'Try again. If the problem persists, reload the page.',
                messageNumber: null,
                instance: null,
                status: null,
                retryable: true,
            },
            context
        );
    }

    const { status } = error;
    const messageNumber = error.messages[0]?.messageNumber ?? null;
    const instance = messageInstance(error.messages);
    const reason = serverReason(error);

    if (status === 0) {
        return finish(
            {
                kind: 'connectivity',
                title: 'Connection lost',
                cause: withLead(
                    context.lead ?? fallback,
                    'The request could not reach the API Catalog. Check your network connection or VPN.'
                ),
                action: 'Check your connection, then try again.',
                messageNumber,
                instance,
                status,
                retryable: true,
            },
            context
        );
    }

    if (status === 401) {
        return finish(
            {
                kind: 'permission',
                title: 'Sign in required',
                cause: withLead(context.lead ?? fallback, 'Your session has expired or you are not signed in.'),
                action: 'Sign in again to continue. Your place on this page is kept while you sign in.',
                messageNumber,
                instance,
                status,
                retryable: true,
            },
            context
        );
    }

    if (status === 403) {
        return finish(
            {
                kind: 'permission',
                title: 'Permission required',
                cause: withLead(context.lead ?? 'You do not have permission for this request.', reason),
                action: 'Ask an administrator for access to this resource. Retrying will not help until your permissions change.',
                messageNumber,
                instance,
                status,
                retryable: true,
            },
            context
        );
    }

    if (status === 404) {
        if (context.subject === 'document') {
            const missing = 'The service does not publish API documentation for this selection.';
            return finish(
                {
                    kind: 'missing-document',
                    title: 'API document not found',
                    cause: withLead(
                        context.lead ?? 'The API document could not be retrieved.',
                        reason === null ? missing : `${reason} ${missing}`
                    ),
                    action: 'Choose another API version or service. If you own this service, check that its API documentation is registered.',
                    messageNumber,
                    instance,
                    status,
                    retryable: true,
                },
                context
            );
        }
        if (context.subject === 'service' || context.subject === 'comparison') {
            return finish(
                {
                    kind: 'unavailable-service',
                    title: 'Service not found',
                    cause: withLead(
                        context.lead ?? 'The service is not registered with API discovery or is currently unavailable.',
                        reason
                    ),
                    action: 'Check the service ID, or return to the catalog and choose a registered service.',
                    messageNumber,
                    instance,
                    status,
                    retryable: true,
                },
                context
            );
        }
        return finish(
            {
                kind: 'request-failed',
                title: 'Request failed',
                cause: withLead(context.lead ?? fallback, reason),
                action: 'Try again. If the problem persists, check that the API Catalog and API ML are running the same version.',
                messageNumber,
                instance,
                status,
                retryable: true,
            },
            context
        );
    }

    if (status >= 200 && status < 300) {
        const document = context.subject === 'document';
        return finish(
            {
                kind: document ? 'invalid-document' : 'request-failed',
                title: document ? 'API document could not be read' : 'Unexpected response',
                cause: withLead(
                    context.lead ?? fallback,
                    document
                        ? 'The server returned a response that is not a readable OpenAPI document. The service may publish an invalid API definition.'
                        : 'The response could not be read.'
                ),
                action: document
                    ? 'Contact the service owner about the API document, or try another API version.'
                    : 'Try again. If the problem persists, contact an administrator.',
                messageNumber,
                instance,
                status,
                retryable: true,
            },
            context
        );
    }

    return finish(
        {
            kind: 'request-failed',
            title: 'Request failed',
            cause: withLead(context.lead ?? fallback, reason ?? `The server answered ${status}.`),
            action: 'Try again. If the problem persists, check the status of the service and contact an administrator with the message number.',
            messageNumber,
            instance,
            status,
            retryable: true,
        },
        context
    );
}

/** A document response that parsed as JSON but is not an OpenAPI/Swagger document. */
export function diagnoseInvalidDocument(serviceId: string, apiKey: string | null = null): Diagnostic {
    return finish(
        {
            kind: 'invalid-document',
            title: 'API document could not be read',
            cause: 'The server returned a response that is not a readable OpenAPI document. The service may publish an invalid API definition.',
            action: 'Contact the service owner about the API document, or try another API version.',
            messageNumber: null,
            instance: null,
            status: null,
            retryable: true,
        },
        { subject: 'document', serviceId, apiKey }
    );
}

/** The client-side router has no page for this path (brief §5 "unknown route"). */
export function diagnoseUnknownRoute(pathname: string): Diagnostic {
    return finish(
        {
            kind: 'unknown-route',
            title: 'Page not found',
            cause: `No page exists at "${pathname}".`,
            action: 'Check the link, or choose a page from the header.',
            messageNumber: null,
            instance: null,
            status: null,
            retryable: false,
        },
        { subject: 'route' }
    );
}
