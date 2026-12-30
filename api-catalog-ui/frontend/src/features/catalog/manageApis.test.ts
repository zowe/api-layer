/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { createTestQueryClient } from '../../app/test-utils';
import {
    clearPendingStaticChanges,
    clearPendingStaticChangesIfRegistered,
    getPendingStaticChanges,
    invalidateAfterRefresh,
    markPendingStaticChanges,
    refreshFailureDiagnostic,
    staticServiceId,
    subscribePendingStaticChanges,
} from './manageApis';

describe('manage APIs state', () => {
    afterEach(() => {
        clearPendingStaticChanges();
    });

    it('marks a saved static definition as pending until a refresh succeeds', () => {
        const listener = jest.fn();
        const unsubscribe = subscribePendingStaticChanges(listener);
        try {
            expect(getPendingStaticChanges()).toBeNull();

            markPendingStaticChanges('sample');
            expect(getPendingStaticChanges()).toEqual({ serviceId: 'sample' });
            expect(listener).toHaveBeenCalledTimes(1);

            // Marking the same saved service again does not notify twice.
            markPendingStaticChanges('sample');
            expect(listener).toHaveBeenCalledTimes(1);

            markPendingStaticChanges('other');
            expect(getPendingStaticChanges()).toEqual({ serviceId: 'other' });
            expect(listener).toHaveBeenCalledTimes(2);

            clearPendingStaticChanges();
            expect(getPendingStaticChanges()).toBeNull();
            expect(listener).toHaveBeenCalledTimes(3);

            clearPendingStaticChanges();
            expect(listener).toHaveBeenCalledTimes(3);
        } finally {
            unsubscribe();
            clearPendingStaticChanges();
        }
    });

    it('invalidates only the catalog queries a confirmed refresh can change', async () => {
        const client = createTestQueryClient();
        const keys = [
            [1, 'gw', 'containers'],
            [1, 'gw', 'service', 'sample'],
            [1, 'gw', 'apidoc', 'sample', 'api v1'],
            [1, 'gw', 'diff', 'sample', 'api v1', 'api v2'],
            [1, 'gw', 'overview'],
        ];
        keys.forEach((key) => client.setQueryData(key, { value: 1 }));

        await invalidateAfterRefresh(client);

        expect(client.getQueryState(keys[0])?.isInvalidated).toBe(true);
        expect(client.getQueryState(keys[1])?.isInvalidated).toBe(true);
        expect(client.getQueryState(keys[2])?.isInvalidated).toBe(true);
        expect(client.getQueryState(keys[3])?.isInvalidated).toBe(true);
        expect(client.getQueryState(keys[4])?.isInvalidated).toBe(false);
    });

    it('derives the service of a static instance ID and clears pending only for a registered service', () => {
        expect(staticServiceId('STATIC-localhost:staticclient:10012')).toEqual('staticclient');
        expect(staticServiceId('STATIC-localhost:staticclient:10013')).toEqual('staticclient');
        expect(staticServiceId('mockzosmf')).toEqual('mockzosmf');

        markPendingStaticChanges('staticclient');
        clearPendingStaticChangesIfRegistered([
            'STATIC-localhost:otherservice:10011',
            'STATIC-localhost:mockzosmf:10013',
        ]);
        expect(getPendingStaticChanges()).toEqual({ serviceId: 'staticclient' });

        clearPendingStaticChangesIfRegistered([
            'STATIC-localhost:staticclient:10012',
            'STATIC-localhost:staticclient:10013',
        ]);
        expect(getPendingStaticChanges()).toBeNull();
    });

    it('describes each refresh failure with its cause, action and message number', () => {
        const permission = refreshFailureDiagnostic({
            kind: 'permission',
            status: 403,
            errors: [
                {
                    messageNumber: 'ZWEAS102E',
                    messageContent: 'The request was refused',
                    messageComponent: 'apiml-catalog',
                    messageInstanceId: 'catalog-1',
                },
            ],
        });
        expect(permission.kind).toEqual('permission');
        expect(permission.title).toEqual('Permission required');
        expect(permission.cause).toContain('The server refused the refresh with status 403');
        expect(permission.cause).toContain('ZWEAS102E');
        expect(permission.messageNumber).toEqual('ZWEAS102E');
        expect(permission.instance).toEqual('apiml-catalog · catalog-1');
        expect(permission.action).toEqual(
            'Ask an administrator for permission to refresh static API definitions, then try again.'
        );
        expect(permission.action).not.toContain('Retrying will not help');
        expect(permission.retryable).toBe(true);

        const reported = refreshFailureDiagnostic({
            kind: 'reported-errors',
            status: 200,
            registeredServices: ['STATIC-localhost:staticclient:10012'],
            errors: [{ messageNumber: 'ZWESR012E', messageContent: 'Gateway route conflict' }],
            warnings: [{ messageNumber: 'ZWEAM601W', messageContent: 'Skipped an empty route' }],
        });
        expect(reported.kind).toEqual('request-failed');
        expect(reported.title).toEqual('Refresh completed with errors');
        expect(reported.cause).toContain('ZWESR012E: Gateway route conflict');
        expect(reported.cause).not.toContain('No catalog data was changed');
        expect(reported.cause).toContain('1 static instance was registered by this reload.');
        expect(reported.cause).toContain('ZWEAM601W: Skipped an empty route');
        expect(reported.action).toContain('Fix the reported definition problems');
        expect(reported.messageNumber).toEqual('ZWESR012E');
        expect(reported.retryable).toBe(true);

        const reportedNothingRegistered = refreshFailureDiagnostic({
            kind: 'reported-errors',
            status: 200,
            registeredServices: [],
            errors: [{ messageNumber: 'ZWESR012E', messageContent: 'Gateway route conflict' }],
            warnings: [],
        });
        expect(reportedNothingRegistered.cause).not.toContain('No catalog data was changed');
        expect(reportedNothingRegistered.cause).toContain(
            'The reload was applied, but no static instances are registered.'
        );

        const failed = refreshFailureDiagnostic({
            kind: 'failed',
            status: 503,
            errors: [],
            summary: 'ZWEAC706E: Service not located',
        });
        expect(failed.kind).toEqual('request-failed');
        expect(failed.cause).toContain('status 503: ZWEAC706E: Service not located');

        const unreachable = refreshFailureDiagnostic({
            kind: 'unreachable',
            summary: 'The request could not be sent. Check your network connection or VPN.',
        });
        expect(unreachable.kind).toEqual('connectivity');
        expect(unreachable.title).toEqual('Connection lost');
        expect(unreachable.status).toEqual(0);

        const unauthenticated = refreshFailureDiagnostic({ kind: 'unauthenticated', status: 401, errors: [] });
        expect(unauthenticated.kind).toEqual('permission');
        expect(unauthenticated.title).toEqual('Sign in required');
        expect(unauthenticated.action).toContain('Sign in again');
    });
});
