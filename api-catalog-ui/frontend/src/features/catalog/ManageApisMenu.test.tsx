/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router';
import { AppProviders } from '../../app/AppProviders';
import { createTestQueryClient } from '../../app/test-utils';
import type { RefreshResult } from '../../api/staticApi';
import { useSession } from '../auth/session';
import ManageApisMenu from './ManageApisMenu';
import type { RefreshApi } from './ManageApisMenu';
import { clearPendingStaticChanges, getPendingStaticChanges, markPendingStaticChanges } from './manageApis';

jest.mock('../auth/session', () => ({ useSession: jest.fn() }));

const sessionMock = useSession as jest.Mock;

function LocationProbe() {
    const location = useLocation();
    return <div data-testid="location">{location.pathname}</div>;
}

function renderMenu({ refresh = jest.fn(), client = createTestQueryClient() } = {}) {
    const utils = render(
        <AppProviders client={client}>
            <MemoryRouter initialEntries={['/catalog']}>
                <Routes>
                    <Route path="/catalog" element={<ManageApisMenu refresh={refresh as RefreshApi} />} />
                    <Route path="/onboarding" element={<div data-testid="onboarding-route" />} />
                </Routes>
                <LocationProbe />
            </MemoryRouter>
        </AppProviders>
    );
    return { refresh, client, ...utils };
}

function deferred<T>() {
    let resolve!: (value: T) => void;
    const promise = new Promise<T>((res) => {
        resolve = res;
    });
    return { promise, resolve };
}

function openMenu() {
    const trigger = screen.getByRole('button', { name: /Manage APIs|Refreshing static APIs/ });
    fireEvent.click(trigger);
    return trigger;
}

const SUCCESS: RefreshResult = {
    kind: 'success',
    status: 200,
    registeredServices: ['STATIC-localhost:staticclient:10012', 'STATIC-localhost:mockzosmf:10013'],
    messages: [],
    warnings: [],
};

describe('Manage APIs menu', () => {
    beforeEach(() => {
        clearPendingStaticChanges();
        sessionMock.mockReset();
        sessionMock.mockReturnValue({
            generation: 1,
            markSessionExpired: jest.fn(),
            status: 'authenticated',
            authentication: { showUpdatePassSuccess: false },
            clearUpdatePassSuccess: jest.fn(),
        });
    });

    it('is a keyboard-accessible menu button with Onboard new API and Refresh static APIs', () => {
        renderMenu();
        const trigger = screen.getByRole('button', { name: 'Manage APIs' });
        expect(trigger).toHaveAttribute('id', 'manage-apis-button');
        expect(trigger).toHaveAttribute('aria-haspopup', 'menu');
        expect(trigger).toHaveAttribute('aria-expanded', 'false');
        expect(trigger).toHaveAttribute('aria-controls', 'manage-apis-menu');
        expect(screen.queryByRole('menu')).toBeNull();

        trigger.focus();
        fireEvent.keyDown(trigger, { key: 'ArrowDown' });

        expect(trigger).toHaveAttribute('aria-expanded', 'true');
        const menu = screen.getByRole('menu', { name: 'Manage APIs' });
        expect(menu).toHaveAttribute('id', 'manage-apis-menu');
        const onboard = screen.getByRole('menuitem', { name: /Onboard new API/ });
        const refresh = screen.getByRole('menuitem', { name: /Refresh static APIs/ });
        expect(onboard).toHaveAttribute('href', '/onboarding');
        expect(onboard).toHaveFocus();

        fireEvent.keyDown(onboard, { key: 'ArrowDown' });
        expect(refresh).toHaveFocus();
        fireEvent.keyDown(refresh, { key: 'ArrowDown' });
        expect(onboard).toHaveFocus();
        fireEvent.keyDown(onboard, { key: 'End' });
        expect(refresh).toHaveFocus();
        fireEvent.keyDown(refresh, { key: 'Home' });
        expect(onboard).toHaveFocus();
        fireEvent.keyDown(onboard, { key: 'ArrowUp' });
        expect(refresh).toHaveFocus();

        fireEvent.keyDown(refresh, { key: 'Escape' });
        expect(screen.queryByRole('menu')).toBeNull();
        expect(trigger).toHaveAttribute('aria-expanded', 'false');
        expect(trigger).toHaveFocus();
    });

    it('closes on a click outside and on Tab, and opens the onboarding route', () => {
        renderMenu();
        const trigger = openMenu();
        expect(screen.getByRole('menu')).toBeInTheDocument();

        fireEvent.mouseDown(document.body);
        expect(screen.queryByRole('menu')).toBeNull();

        fireEvent.click(trigger);
        fireEvent.keyDown(screen.getByRole('menu'), { key: 'Tab' });
        expect(screen.queryByRole('menu')).toBeNull();

        fireEvent.click(trigger);
        fireEvent.click(screen.getByRole('menuitem', { name: /Onboard new API/ }));

        expect(screen.getByTestId('location')).toHaveTextContent('/onboarding');
        expect(screen.getByTestId('onboarding-route')).toBeInTheDocument();
    });

    it('shows a busy state, then the actionable result and invalidates the affected queries', async () => {
        const pending = deferred<RefreshResult>();
        const client = createTestQueryClient();
        const keys = {
            containers: [1, 'gw', 'containers'],
            service: [1, 'gw', 'service', 'staticclient'],
            apidoc: [1, 'gw', 'apidoc', 'staticclient', ''],
            diff: [1, 'gw', 'diff', 'staticclient', 'a', 'b'],
            overview: [1, 'gw', 'overview'],
        };
        Object.values(keys).forEach((key) => client.setQueryData(key, { value: 1 }));
        const refresh = jest.fn(() => pending.promise);
        renderMenu({ refresh, client });

        const trigger = openMenu();
        fireEvent.click(screen.getByRole('menuitem', { name: /Refresh static APIs/ }));

        expect(refresh).toHaveBeenCalledTimes(1);
        expect(screen.queryByRole('menu')).toBeNull();
        expect(screen.getByTestId('manage-apis-busy')).toHaveTextContent('Refreshing static API definitions…');
        expect(trigger).toHaveAttribute('aria-busy', 'true');
        expect(trigger).toHaveTextContent('Refreshing static APIs…');
        expect(trigger).toHaveFocus();

        await act(async () => {
            pending.resolve(SUCCESS);
        });

        const result = await screen.findByTestId('manage-apis-result');
        expect(result).toHaveAttribute('role', 'status');
        expect(result).toHaveTextContent(
            'Refreshed static API definitions. 2 static instances registered for 2 services.'
        );
        expect(screen.getByTestId('manage-apis-instances')).toHaveTextContent(
            'STATIC-localhost:staticclient:10012, STATIC-localhost:mockzosmf:10013'
        );
        expect(screen.queryByTestId('manage-apis-busy')).toBeNull();
        expect(trigger).toHaveAttribute('aria-busy', 'false');
        expect(trigger).toHaveTextContent('Manage APIs');
        await waitFor(() => expect(client.getQueryState(keys.containers)?.isInvalidated).toBe(true));
        expect(client.getQueryState(keys.service)?.isInvalidated).toBe(true);
        expect(client.getQueryState(keys.apidoc)?.isInvalidated).toBe(true);
        expect(client.getQueryState(keys.diff)?.isInvalidated).toBe(true);
        expect(client.getQueryState(keys.overview)?.isInvalidated).toBe(false);
    });

    it('counts distinct services when two static instances belong to one service', async () => {
        const refresh = jest.fn().mockResolvedValue({
            kind: 'success',
            status: 200,
            registeredServices: ['STATIC-localhost:staticclient:10012', 'STATIC-localhost:staticclient:10013'],
            messages: [],
            warnings: [],
        } satisfies RefreshResult);
        renderMenu({ refresh });

        openMenu();
        fireEvent.click(screen.getByRole('menuitem', { name: /Refresh static APIs/ }));

        const result = await screen.findByTestId('manage-apis-result');
        expect(result).toHaveTextContent(
            'Refreshed static API definitions. 2 static instances registered for 1 service.'
        );
        expect(result).not.toHaveTextContent('2 services');
        expect(screen.getByTestId('manage-apis-instances')).toHaveTextContent(
            'STATIC-localhost:staticclient:10012, STATIC-localhost:staticclient:10013'
        );
    });

    it('offers onboarding when a confirmed refresh has no registered static services and lists notes redacted', async () => {
        const refresh = jest.fn().mockResolvedValue({
            kind: 'success',
            status: 200,
            registeredServices: [],
            messages: [{ messageContent: 'Reloaded with token=abc123' }],
            warnings: [{ messageNumber: 'ZWEAM601W', messageContent: 'Skipped an empty route' }],
        } satisfies RefreshResult);
        renderMenu({ refresh });

        openMenu();
        fireEvent.click(screen.getByRole('menuitem', { name: /Refresh static APIs/ }));

        const result = await screen.findByTestId('manage-apis-result');
        expect(result).toHaveTextContent('No static services are registered.');
        expect(screen.getByRole('link', { name: 'Onboard a new API' })).toHaveAttribute('href', '/onboarding');
        const notes = screen.getByTestId('manage-apis-notes');
        expect(notes).toHaveTextContent('ZWEAM601W: Skipped an empty route');
        expect(notes).toHaveTextContent('[redacted]');
        expect(notes.textContent).not.toContain('abc123');
    });

    it('keeps an operation failure apart from a permission refusal and retries only on request', async () => {
        const refresh = jest
            .fn()
            .mockResolvedValueOnce({
                kind: 'failed',
                status: 503,
                errors: [{ messageNumber: 'ZWEAC706E', messageContent: 'Service not located' }],
                summary: 'ZWEAC706E: Service not located',
            })
            .mockResolvedValueOnce({
                kind: 'permission',
                status: 403,
                errors: [{ messageNumber: 'ZWEAS102E', messageContent: 'The request was refused' }],
            })
            .mockResolvedValue(SUCCESS);
        renderMenu({ refresh });

        openMenu();
        fireEvent.click(screen.getByRole('menuitem', { name: /Refresh static APIs/ }));

        const failure = await screen.findByTestId('manage-apis-error');
        expect(failure).toHaveAttribute('data-diagnostic-kind', 'request-failed');
        expect(failure).toHaveTextContent('Refresh failed');
        expect(screen.getByTestId('manage-apis-error-number')).toHaveTextContent('ZWEAC706E');
        expect(failure).toHaveTextContent('status 503: ZWEAC706E: Service not located');
        expect(failure).toHaveTextContent('contact an administrator');
        expect(screen.getByTestId('manage-apis-error-copy')).toBeInTheDocument();
        expect(refresh).toHaveBeenCalledTimes(1);

        fireEvent.click(screen.getByTestId('manage-apis-retry'));

        const permission = await screen.findByTestId('manage-apis-error');
        expect(permission).toHaveAttribute('data-diagnostic-kind', 'permission');
        expect(permission).toHaveTextContent('Permission required');
        expect(permission).not.toHaveTextContent('Refresh failed');
        expect(permission).toHaveTextContent(
            'Ask an administrator for permission to refresh static API definitions, then try again.'
        );
        expect(permission).not.toHaveTextContent('Retrying will not help');
        expect(screen.getByTestId('manage-apis-retry')).toBeInTheDocument();
        expect(screen.getByTestId('manage-apis-error-number')).toHaveTextContent('ZWEAS102E');
        expect(refresh).toHaveBeenCalledTimes(2);

        fireEvent.click(screen.getByTestId('manage-apis-retry'));

        expect(await screen.findByTestId('manage-apis-result')).toHaveTextContent(
            '2 static instances registered for 2 services'
        );
        expect(screen.queryByTestId('manage-apis-error')).toBeNull();
        expect(refresh).toHaveBeenCalledTimes(3);
    });

    it('expires the session when the refresh is refused with 401', async () => {
        const markSessionExpired = jest.fn();
        sessionMock.mockReturnValue({
            generation: 1,
            markSessionExpired,
            status: 'authenticated',
            authentication: { showUpdatePassSuccess: false },
            clearUpdatePassSuccess: jest.fn(),
        });
        const refresh = jest.fn().mockResolvedValue({ kind: 'unauthenticated', status: 401, errors: [] });
        renderMenu({ refresh });

        openMenu();
        fireEvent.click(screen.getByRole('menuitem', { name: /Refresh static APIs/ }));

        const alert = await screen.findByTestId('manage-apis-error');
        expect(alert).toHaveAttribute('data-diagnostic-kind', 'permission');
        expect(alert).toHaveTextContent('Sign in required');
        expect(markSessionExpired).toHaveBeenCalledTimes(1);
    });

    it('reports a lost connection as connectivity with a retry', async () => {
        const refresh = jest.fn().mockResolvedValue({
            kind: 'unreachable',
            summary: 'The request could not be sent. Check your network connection or VPN.',
        });
        renderMenu({ refresh });

        openMenu();
        fireEvent.click(screen.getByRole('menuitem', { name: /Refresh static APIs/ }));

        const alert = await screen.findByTestId('manage-apis-error');
        expect(alert).toHaveAttribute('data-diagnostic-kind', 'connectivity');
        expect(alert).toHaveTextContent('Connection lost');
        expect(alert).toHaveTextContent('Check your network connection or VPN');
        expect(screen.getByTestId('manage-apis-retry')).toBeInTheDocument();
        expect(refresh).toHaveBeenCalledTimes(1);
    });

    it('calls the refresh exactly once when it rejects and only again after the retry is clicked', async () => {
        const refresh = jest.fn().mockRejectedValueOnce(new Error('network down')).mockResolvedValueOnce(SUCCESS);
        renderMenu({ refresh });

        openMenu();
        fireEvent.click(screen.getByRole('menuitem', { name: /Refresh static APIs/ }));

        const alert = await screen.findByTestId('manage-apis-error');
        expect(alert).toHaveAttribute('data-diagnostic-kind', 'connectivity');
        expect(alert).toHaveTextContent('The request could not be sent.');
        expect(refresh).toHaveBeenCalledTimes(1);

        // A rejected refresh never schedules another attempt: only the retry button does.
        await act(async () => {
            await Promise.resolve();
        });
        expect(refresh).toHaveBeenCalledTimes(1);
        expect(screen.getByTestId('manage-apis-retry')).toBeInTheDocument();

        fireEvent.click(screen.getByTestId('manage-apis-retry'));

        expect(await screen.findByTestId('manage-apis-result')).toHaveTextContent(
            '2 static instances registered for 2 services'
        );
        expect(refresh).toHaveBeenCalledTimes(2);
        expect(screen.queryByTestId('manage-apis-error')).toBeNull();
    });

    it('keeps a saved definition pending when the refresh fails and clears it on a confirmed retry', async () => {
        markPendingStaticChanges('staticclient');
        const refresh = jest
            .fn()
            .mockResolvedValueOnce({
                kind: 'failed',
                status: 500,
                errors: [],
                summary: 'The server answered without a result, so the refresh is not confirmed.',
            })
            .mockResolvedValueOnce(SUCCESS);
        renderMenu({ refresh });

        expect(getPendingStaticChanges()).toEqual({ serviceId: 'staticclient' });
        const pending = screen.getByTestId('pending-static-changes');
        expect(pending).toHaveAttribute('role', 'status');
        expect(pending).toHaveTextContent('Saved static definition for "staticclient" is not displayed yet.');
        expect(pending).toHaveTextContent('Refresh static APIs to display it.');

        openMenu();
        fireEvent.click(screen.getByRole('menuitem', { name: /Refresh static APIs/ }));
        await screen.findByTestId('manage-apis-error');

        expect(screen.getByTestId('pending-static-changes')).toHaveTextContent(
            'the last refresh did not complete. Retry the refresh to display it.'
        );
        expect(getPendingStaticChanges()).toEqual({ serviceId: 'staticclient' });

        fireEvent.click(screen.getByTestId('manage-apis-retry'));
        await screen.findByTestId('manage-apis-result');

        expect(screen.queryByTestId('pending-static-changes')).toBeNull();
        expect(screen.getByTestId('manage-apis-result')).toHaveTextContent('Refreshed static API definitions.');
        expect(getPendingStaticChanges()).toBeNull();
    });

    it('keeps a pending definition when the refresh did not register its service', async () => {
        markPendingStaticChanges('newservice');
        const refresh = jest.fn().mockResolvedValue(SUCCESS);
        renderMenu({ refresh });

        openMenu();
        fireEvent.click(screen.getByRole('menuitem', { name: /Refresh static APIs/ }));
        await screen.findByTestId('manage-apis-result');

        expect(getPendingStaticChanges()).toEqual({ serviceId: 'newservice' });
        expect(screen.getByTestId('pending-static-changes')).toHaveTextContent(
            'Saved static definition for "newservice" is not displayed yet.'
        );
    });

    it('treats a 200 result with reported errors as a partial reload that still invalidated the catalog', async () => {
        const client = createTestQueryClient();
        const keys = {
            containers: [1, 'gw', 'containers'],
            service: [1, 'gw', 'service', 'staticclient'],
            overview: [1, 'gw', 'overview'],
        };
        Object.values(keys).forEach((key) => client.setQueryData(key, { value: 1 }));
        markPendingStaticChanges('staticclient');
        const refresh = jest.fn().mockResolvedValue({
            kind: 'reported-errors',
            status: 200,
            registeredServices: ['STATIC-localhost:staticclient:10012'],
            errors: [
                {
                    messageNumber: 'ZWESR012E',
                    messageContent: 'Gateway route conflict in otherservice',
                    messageType: 'ERROR',
                },
            ],
            warnings: [{ messageNumber: 'ZWEAM601W', messageContent: 'Skipped an empty route' }],
        } satisfies RefreshResult);
        renderMenu({ refresh, client });

        openMenu();
        fireEvent.click(screen.getByRole('menuitem', { name: /Refresh static APIs/ }));

        const result = await screen.findByTestId('manage-apis-result');
        expect(result).toHaveTextContent('Refreshed static API definitions.');
        expect(result).toHaveTextContent('1 static instance registered for 1 service.');
        expect(screen.getByTestId('manage-apis-instances')).toHaveTextContent('STATIC-localhost:staticclient:10012');
        expect(result).not.toHaveTextContent('No catalog data was changed');

        const alert = screen.getByTestId('manage-apis-error');
        expect(alert).toHaveAttribute('role', 'alert');
        expect(alert).toHaveAttribute('data-diagnostic-kind', 'request-failed');
        expect(alert).toHaveTextContent('Refresh completed with errors');
        expect(alert).toHaveTextContent('ZWESR012E: Gateway route conflict in otherservice');
        expect(alert).not.toHaveTextContent('No catalog data was changed');
        expect(screen.getByTestId('manage-apis-error-number')).toHaveTextContent('ZWESR012E');
        expect(screen.getByTestId('manage-apis-notes')).toHaveTextContent('ZWEAM601W: Skipped an empty route');

        await waitFor(() => expect(client.getQueryState(keys.containers)?.isInvalidated).toBe(true));
        expect(client.getQueryState(keys.service)?.isInvalidated).toBe(true);
        expect(client.getQueryState(keys.overview)?.isInvalidated).toBe(false);
        expect(getPendingStaticChanges()).toBeNull();
        expect(screen.queryByTestId('pending-static-changes')).toBeNull();
    });

    it('keeps the pending definition on a partial reload that did not register it', async () => {
        markPendingStaticChanges('newservice');
        const refresh = jest.fn().mockResolvedValue({
            kind: 'reported-errors',
            status: 200,
            registeredServices: ['STATIC-localhost:staticclient:10012'],
            errors: [{ messageNumber: 'ZWESR012E', messageContent: 'Gateway route conflict' }],
            warnings: [],
        } satisfies RefreshResult);
        renderMenu({ refresh });

        openMenu();
        fireEvent.click(screen.getByRole('menuitem', { name: /Refresh static APIs/ }));
        await screen.findByTestId('manage-apis-error');

        expect(getPendingStaticChanges()).toEqual({ serviceId: 'newservice' });
        expect(screen.getByTestId('pending-static-changes')).toHaveTextContent(
            'the last refresh reported errors and did not register it'
        );
    });

    it('does not start a second refresh while one is in flight', async () => {
        const pending = deferred<RefreshResult>();
        const refresh = jest.fn(() => pending.promise);
        renderMenu({ refresh });

        openMenu();
        fireEvent.click(screen.getByRole('menuitem', { name: /Refresh static APIs/ }));
        expect(refresh).toHaveBeenCalledTimes(1);

        const trigger = screen.getByRole('button', { name: 'Refreshing static APIs…' });
        fireEvent.click(trigger);
        const refreshItem = screen.getByRole('menuitem', { name: /Refresh static APIs/ }) as HTMLButtonElement;
        expect(refreshItem.disabled).toBe(true);
        fireEvent.click(refreshItem);
        fireEvent.keyDown(refreshItem, { key: 'Enter' });
        expect(refresh).toHaveBeenCalledTimes(1);

        await act(async () => {
            pending.resolve(SUCCESS);
        });
        expect(await screen.findByTestId('manage-apis-result')).toBeInTheDocument();
    });
});
