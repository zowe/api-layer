/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import type { QueryClient } from '@tanstack/react-query';
import type { RefreshMessage, RefreshResult } from '../../api/staticApi';
import { createDiagnostic } from '../diagnostics/diagnose';
import type { Diagnostic } from '../diagnostics/diagnose';

/**
 * The catalog resources a static API refresh can change: the tile/container list, the service
 * details of any service, the API documents and the comparison documents. Only these queries are
 * invalidated, and only after the server confirmed the refresh.
 */
export const CATALOG_REFRESH_RESOURCES: readonly string[] = ['containers', 'service', 'apidoc', 'diff'];

/** Invalidate the queries a confirmed refresh can affect; other cached answers stay untouched. */
export function invalidateAfterRefresh(queryClient: QueryClient): Promise<void> {
    return queryClient.invalidateQueries({
        predicate: (query) =>
            typeof query.queryKey[2] === 'string' && CATALOG_REFRESH_RESOURCES.includes(query.queryKey[2]),
    });
}

/**
 * A saved static definition whose reload has not succeeded yet. The onboarding wizard marks it
 * after a confirmed save (saving and reloading are separate outcomes); a confirmed refresh clears
 * it. Page-load scoped like the catalog filter memory; nothing is persisted.
 */
export interface PendingStaticChanges {
    serviceId: string;
}

let pending: PendingStaticChanges | null = null;
const pendingListeners = new Set<() => void>();

function notifyPending(): void {
    pendingListeners.forEach((listener) => listener());
}

export function markPendingStaticChanges(serviceId: string): void {
    if (pending !== null && pending.serviceId === serviceId) {
        return;
    }
    pending = { serviceId };
    notifyPending();
}

export function clearPendingStaticChanges(): void {
    if (pending === null) {
        return;
    }
    pending = null;
    notifyPending();
}

export function getPendingStaticChanges(): PendingStaticChanges | null {
    return pending;
}

/**
 * Service ID of an entry the discovery service returns in `registeredServices`. Those entries are
 * static instance IDs in the `STATIC-<host>:<serviceId>:<port>` shape; an entry that cannot be
 * parsed is treated as the service ID itself so an unexpected shape is still counted once.
 */
export function staticServiceId(instanceId: string): string {
    const parts = instanceId.split(':');
    return parts.length === 3 && parts[1].trim() !== '' ? parts[1].trim() : instanceId;
}

/**
 * Clear the pending saved definition only when this reload registered an instance of its service.
 * A reload that did not accept the saved definition leaves the notice in place.
 */
export function clearPendingStaticChangesIfRegistered(registeredServices: readonly string[]): void {
    const current = pending;
    if (current === null) {
        return;
    }
    if (registeredServices.some((instanceId) => staticServiceId(instanceId) === current.serviceId)) {
        clearPendingStaticChanges();
    }
}

export function subscribePendingStaticChanges(listener: () => void): () => void {
    pendingListeners.add(listener);
    return () => {
        pendingListeners.delete(listener);
    };
}

function describeMessage(message: RefreshMessage): string {
    const content = message.messageContent.trim();
    if (message.messageNumber !== undefined) {
        return content === '' ? message.messageNumber : `${message.messageNumber}: ${content}`;
    }
    return content;
}

function describeMessages(messages: readonly RefreshMessage[]): string {
    return messages
        .map(describeMessage)
        .filter((text) => text !== '')
        .join('; ');
}

function instanceOf(messages: readonly RefreshMessage[]): string | null {
    const parts = messages
        .flatMap((message) => [message.messageComponent, message.messageInstanceId, message.messageSource])
        .filter((part): part is string => typeof part === 'string' && part.trim() !== '');
    return parts.length === 0 ? null : parts.join(' · ');
}

/** Diagnosis of any refresh outcome that is not a confirmed success. */
export function refreshFailureDiagnostic(result: Exclude<RefreshResult, { kind: 'success' }>): Diagnostic {
    switch (result.kind) {
        case 'unauthenticated':
            return createDiagnostic({
                kind: 'permission',
                title: 'Sign in required',
                cause: 'Your session has expired or you are not signed in.',
                action: 'Sign in again, then refresh static APIs.',
                messageNumber: result.errors[0]?.messageNumber ?? null,
                instance: instanceOf(result.errors),
                status: result.status,
                retryable: true,
            });
        case 'permission':
            return createDiagnostic({
                kind: 'permission',
                title: 'Permission required',
                cause:
                    result.errors.length > 0
                        ? `The server refused the refresh with status ${result.status}: ${describeMessages(result.errors)}.`
                        : `The server refused the refresh with status ${result.status}. You do not have permission to refresh static APIs.`,
                action: 'Ask an administrator for permission to refresh static API definitions, then try again.',
                messageNumber: result.errors[0]?.messageNumber ?? null,
                instance: instanceOf(result.errors),
                status: result.status,
                retryable: true,
            });
        case 'reported-errors': {
            const reported = describeMessages(result.errors);
            const warnings = describeMessages(result.warnings);
            const applied =
                result.registeredServices.length > 0
                    ? `${result.registeredServices.length} static ${
                          result.registeredServices.length === 1 ? 'instance was' : 'instances were'
                      } registered by this reload.`
                    : 'The reload was applied, but no static instances are registered.';
            return createDiagnostic({
                kind: 'request-failed',
                title: 'Refresh completed with errors',
                cause: `The server reported errors while reloading static API definitions: ${reported}. ${applied}${
                    warnings === '' ? '' : ` Additional notes: ${warnings}.`
                }`,
                action: 'Fix the reported definition problems, then refresh again.',
                messageNumber: result.errors[0]?.messageNumber ?? null,
                instance: instanceOf(result.errors),
                status: result.status,
                retryable: true,
            });
        }
        case 'failed':
            return createDiagnostic({
                kind: 'request-failed',
                title: 'Refresh failed',
                cause: `The refresh request failed with status ${result.status}: ${result.summary}${
                    result.summary.endsWith('.') ? '' : '.'
                }`,
                action: 'Try again. If the problem persists, contact an administrator with the message number.',
                messageNumber: result.errors[0]?.messageNumber ?? null,
                instance: instanceOf(result.errors),
                status: result.status,
                retryable: true,
            });
        case 'unreachable':
            return createDiagnostic({
                kind: 'connectivity',
                title: 'Connection lost',
                cause: result.summary,
                action: 'Check your network connection or VPN, then try again.',
                messageNumber: null,
                instance: null,
                status: 0,
                retryable: true,
            });
        default:
            return createDiagnostic({
                kind: 'request-failed',
                title: 'Refresh failed',
                cause: 'The refresh could not be completed.',
                action: 'Try again.',
                messageNumber: null,
                instance: null,
                status: null,
                retryable: true,
            });
    }
}
