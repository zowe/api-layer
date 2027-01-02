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
import { SessionProvider, useSession } from './session';
import type { SessionService } from './session';
import { DESTINATION_STORAGE_KEY } from './destination';

interface ChannelStub {
    name: string;
    onmessage: ((event: MessageEvent) => void) | null;
    postMessage: jest.Mock;
    close: jest.Mock;
}

let channels: ChannelStub[] = [];
const originalBroadcastChannel = (globalThis as { BroadcastChannel?: unknown }).BroadcastChannel;

class MockBroadcastChannel implements ChannelStub {
    name: string;

    onmessage: ((event: MessageEvent) => void) | null = null;

    postMessage = jest.fn();

    close = jest.fn();

    constructor(name: string) {
        this.name = name;
        channels.push(this);
    }
}

function createService(overrides: Partial<SessionService> = {}): jest.Mocked<SessionService> {
    return {
        query: jest.fn().mockResolvedValue({ status: 401 }),
        login: jest.fn().mockResolvedValue({}),
        logout: jest.fn().mockResolvedValue({}),
        ...overrides,
    } as jest.Mocked<SessionService>;
}

function Probe({
    onUserChange,
}: {
    onUserChange?: (userId: string | null, options?: { showUpdatePassSuccess?: boolean }) => void;
}) {
    const session = useSession();
    return (
        <div>
            <span data-testid="status">{session.status}</span>
            <span data-testid="user">{session.user ?? 'none'}</span>
            <span data-testid="generation">{session.generation}</span>
            <span data-testid="error">
                {session.authentication.error?.messageNumber ?? session.authentication.error?.status ?? 'none'}
            </span>
            <span data-testid="expired">{String(session.authentication.expired)}</span>
            <span data-testid="expired-warning">{String(session.authentication.expiredWarning)}</span>
            <span data-testid="session-on">{String(session.authentication.sessionOn)}</span>
            <span data-testid="matches">{String(session.authentication.matches)}</span>
            <span data-testid="fetching">{String(session.isFetching)}</span>
            <button
                type="button"
                data-testid="login"
                onClick={() => {
                    session.login({ username: 'jdoe', password: 'secret' });
                }}
            >
                login
            </button>
            <button
                type="button"
                data-testid="login-new-password"
                onClick={() => {
                    session.login({ username: 'jdoe', password: 'secret', newPassword: 'new-secret' });
                }}
            >
                login with new password
            </button>
            <button
                type="button"
                data-testid="logout"
                onClick={() => {
                    session.logout();
                }}
            >
                logout
            </button>
            <button type="button" data-testid="expire" onClick={() => session.markSessionExpired()}>
                expire
            </button>
            <button
                type="button"
                data-testid="expire-twice"
                onClick={() => {
                    session.markSessionExpired();
                    session.markSessionExpired();
                }}
            >
                expire twice
            </button>
            <button
                type="button"
                data-testid="validate"
                onClick={() => session.validateInput({ newPassword: 'a', repeatNewPassword: 'a' })}
            >
                validate
            </button>
            <button
                type="button"
                data-testid="validate-mismatch"
                onClick={() => session.validateInput({ newPassword: 'a', repeatNewPassword: 'b' })}
            >
                validate mismatch
            </button>
            <button type="button" data-testid="return-to-login" onClick={() => session.returnToLogin()}>
                return to login
            </button>
            <button type="button" data-testid="clear-update-pass" onClick={() => session.clearUpdatePassSuccess()}>
                clear password notice
            </button>
            <span data-testid="update-pass">{String(session.authentication.showUpdatePassSuccess)}</span>
            <button
                type="button"
                data-testid="complete-handling"
                onClick={() => session.authentication.onCompleteHandling()}
            >
                complete handling
            </button>
            <span data-testid="on-user-change">{onUserChange ? String(onUserChange) : 'none'}</span>
        </div>
    );
}

function renderSession(service: jest.Mocked<SessionService>, onUserChange = jest.fn()) {
    render(
        <SessionProvider service={service} onUserChange={onUserChange}>
            <Probe onUserChange={onUserChange} />
        </SessionProvider>
    );
    return onUserChange;
}

describe('session context', () => {
    beforeEach(() => {
        channels = [];
        window.localStorage.clear();
        window.sessionStorage.clear();
        (globalThis as { BroadcastChannel?: unknown }).BroadcastChannel = MockBroadcastChannel;
    });

    afterAll(() => {
        (globalThis as { BroadcastChannel?: unknown }).BroadcastChannel = originalBroadcastChannel;
    });

    it('verifies the session on mount and restores a valid server session', async () => {
        const service = createService({ query: jest.fn().mockResolvedValue({ status: 200, userId: 'jdoe' }) });
        const onUserChange = renderSession(service);

        expect(await screen.findByText('authenticated')).toBeInTheDocument();
        expect(screen.getByTestId('user').textContent).toEqual('jdoe');
        expect(service.query).toHaveBeenCalledTimes(1);
        expect(onUserChange).toHaveBeenCalledWith('jdoe');
    });

    it.each([
        ['a non-200 answer', jest.fn().mockResolvedValue({ status: 401 })],
        ['a failed request', jest.fn().mockRejectedValue(new Error('network down'))],
    ])('treats %s as anonymous without an error message', async (_name, query) => {
        const service = createService({ query });
        renderSession(service);

        expect(await screen.findByText('anonymous')).toBeInTheDocument();
        expect(screen.getByTestId('user').textContent).toEqual('none');
        expect(screen.getByTestId('error').textContent).toEqual('none');
    });

    it('signs in through the service, stores the display name and notifies other tabs', async () => {
        const service = createService();
        const onUserChange = renderSession(service);
        await screen.findByText('anonymous');

        fireEvent.click(screen.getByTestId('login'));

        expect(await screen.findByText('authenticated')).toBeInTheDocument();
        expect(service.login).toHaveBeenCalledWith({ username: 'jdoe', password: 'secret' });
        expect(screen.getByTestId('user').textContent).toEqual('jdoe');
        expect(window.localStorage.getItem('username')).toEqual('jdoe');
        expect(onUserChange).toHaveBeenLastCalledWith('jdoe', { showUpdatePassSuccess: false });
        expect(channels[0].postMessage).toHaveBeenCalledWith('login');
    });

    it('reports a password-update sign-in to the legacy screens', async () => {
        const service = createService();
        const onUserChange = renderSession(service);
        await screen.findByText('anonymous');

        fireEvent.click(screen.getByTestId('login-new-password'));

        expect(await screen.findByText('authenticated')).toBeInTheDocument();
        expect(onUserChange).toHaveBeenLastCalledWith('jdoe', { showUpdatePassSuccess: true });
    });

    it('clears the password-update notice without touching the rest of the signed-in session', async () => {
        const service = createService();
        renderSession(service);
        await screen.findByText('anonymous');

        fireEvent.click(screen.getByTestId('login-new-password'));
        expect(await screen.findByText('authenticated')).toBeInTheDocument();
        expect(screen.getByTestId('update-pass').textContent).toEqual('true');

        fireEvent.click(screen.getByTestId('clear-update-pass'));

        expect(screen.getByTestId('update-pass').textContent).toEqual('false');
        expect(screen.getByTestId('status').textContent).toEqual('authenticated');
        expect(screen.getByTestId('user').textContent).toEqual('jdoe');
        expect(screen.getByTestId('session-on').textContent).toEqual('true');
    });

    it('keeps the expired-password message and flags so the login page shows the new-password form', async () => {
        const service = createService({
            login: jest.fn().mockRejectedValue({
                messageNumber: 'ZWEAT412E',
                messageType: 'ERROR',
                messageContent: 'Password expired',
            }),
        });
        renderSession(service);
        await screen.findByText('anonymous');

        fireEvent.click(screen.getByTestId('login'));

        await waitFor(() => expect(screen.getByTestId('error').textContent).toEqual('ZWEAT412E'));
        expect(screen.getByTestId('expired').textContent).toEqual('true');
        expect(screen.getByTestId('expired-warning').textContent).toEqual('true');
        expect(screen.getByTestId('status').textContent).toEqual('anonymous');
    });

    it('keeps the new-password form open when the new password fails validation', async () => {
        const login = jest
            .fn()
            .mockRejectedValueOnce({
                messageNumber: 'ZWEAT412E',
                messageType: 'ERROR',
                messageContent: 'Password expired',
            })
            .mockRejectedValueOnce({
                messageNumber: 'ZWEAT413E',
                messageType: 'ERROR',
                messageContent: 'Invalid password',
            });
        const service = createService({ login });
        renderSession(service);
        await screen.findByText('anonymous');

        fireEvent.click(screen.getByTestId('login'));
        await waitFor(() => expect(screen.getByTestId('error').textContent).toEqual('ZWEAT412E'));
        fireEvent.click(screen.getByTestId('login-new-password'));

        await waitFor(() => expect(screen.getByTestId('error').textContent).toEqual('ZWEAT413E'));
        expect(screen.getByTestId('expired').textContent).toEqual('true');
        expect(screen.getByTestId('expired-warning').textContent).toEqual('false');
    });

    it('keeps the suspended-account message for the login page', async () => {
        const service = createService({
            login: jest.fn().mockRejectedValue({
                messageNumber: 'ZWEAT414E',
                messageType: 'ERROR',
                messageContent: 'Account suspended',
            }),
        });
        renderSession(service);
        await screen.findByText('anonymous');

        fireEvent.click(screen.getByTestId('login'));

        await waitFor(() => expect(screen.getByTestId('error').textContent).toEqual('ZWEAT414E'));
        expect(screen.getByTestId('expired').textContent).toEqual('false');
    });

    it('logs out through the service, announces it to other tabs and clears the user', async () => {
        const service = createService({ query: jest.fn().mockResolvedValue({ status: 200, userId: 'jdoe' }) });
        const onUserChange = renderSession(service);
        await screen.findByText('authenticated');

        fireEvent.click(screen.getByTestId('logout'));

        expect(await screen.findByText('anonymous')).toBeInTheDocument();
        expect(service.logout).toHaveBeenCalledTimes(1);
        expect(screen.getByTestId('user').textContent).toEqual('none');
        expect(channels[0].postMessage).toHaveBeenCalledWith('logout');
        expect(onUserChange).toHaveBeenLastCalledWith(null);
    });

    it('signs out locally before the logout request settles', async () => {
        let settleLogout: (value: unknown) => void = () => {};
        const service = createService({
            query: jest.fn().mockResolvedValue({ status: 200, userId: 'jdoe' }),
            logout: jest.fn(
                () =>
                    new Promise((resolve) => {
                        settleLogout = resolve;
                    })
            ),
        });
        const onUserChange = renderSession(service);
        await screen.findByText('authenticated');
        const generationBefore = Number(screen.getByTestId('generation').textContent);

        fireEvent.click(screen.getByTestId('logout'));

        expect(service.logout).toHaveBeenCalledTimes(1);
        expect(screen.getByTestId('status').textContent).toEqual('anonymous');
        expect(screen.getByTestId('user').textContent).toEqual('none');
        expect(Number(screen.getByTestId('generation').textContent)).toEqual(generationBefore + 1);
        expect(channels[0].postMessage).toHaveBeenCalledWith('logout');
        expect(onUserChange).toHaveBeenLastCalledWith(null);

        await act(async () => {
            settleLogout({});
        });
        expect(screen.getByTestId('status').textContent).toEqual('anonymous');
    });

    it('keeps the local session signed out when the logout request fails', async () => {
        let rejectLogout: (reason: unknown) => void = () => {};
        const service = createService({
            query: jest.fn().mockResolvedValue({ status: 200, userId: 'jdoe' }),
            logout: jest.fn(
                () =>
                    new Promise((_resolve, reject) => {
                        rejectLogout = reject;
                    })
            ),
        });
        renderSession(service);
        await screen.findByText('authenticated');

        fireEvent.click(screen.getByTestId('logout'));

        expect(screen.getByTestId('status').textContent).toEqual('anonymous');
        await act(async () => {
            rejectLogout(new Error('gateway is down'));
        });
        expect(screen.getByTestId('status').textContent).toEqual('anonymous');
        expect(screen.getByTestId('user').textContent).toEqual('none');
    });

    it('does not restore the session when a focus query answers while the logout request is pending', async () => {
        const query = jest.fn().mockResolvedValue({ status: 200, userId: 'jdoe' });
        let settleLogout: (value: unknown) => void = () => {};
        const service = createService({
            query,
            logout: jest.fn(
                () =>
                    new Promise((resolve) => {
                        settleLogout = resolve;
                    })
            ),
        });
        const onUserChange = renderSession(service);
        await screen.findByText('authenticated');

        fireEvent.click(screen.getByTestId('logout'));
        expect(screen.getByTestId('status').textContent).toEqual('anonymous');
        expect(service.logout).toHaveBeenCalledTimes(1);

        await act(async () => {
            window.dispatchEvent(new Event('focus'));
        });

        expect(query).toHaveBeenCalledTimes(2);
        expect(screen.getByTestId('status').textContent).toEqual('anonymous');
        expect(screen.getByTestId('user').textContent).toEqual('none');
        expect(onUserChange).toHaveBeenLastCalledWith(null);

        await act(async () => {
            settleLogout({});
        });
        expect(screen.getByTestId('status').textContent).toEqual('anonymous');
    });

    it('discards a session query that started before the logout and answers while it is pending', async () => {
        let settleQuery: (value: { status: number; userId?: string }) => void = () => {};
        const query = jest
            .fn()
            .mockResolvedValueOnce({ status: 200, userId: 'jdoe' })
            .mockImplementationOnce(
                () =>
                    new Promise((resolve) => {
                        settleQuery = resolve;
                    })
            );
        const service = createService({
            query,
            logout: jest.fn(() => new Promise(() => {})),
        });
        const onUserChange = renderSession(service);
        await screen.findByText('authenticated');

        act(() => {
            window.dispatchEvent(new Event('focus'));
        });
        expect(query).toHaveBeenCalledTimes(2);

        fireEvent.click(screen.getByTestId('logout'));
        expect(screen.getByTestId('status').textContent).toEqual('anonymous');

        await act(async () => {
            settleQuery({ status: 200, userId: 'jdoe' });
        });

        expect(screen.getByTestId('status').textContent).toEqual('anonymous');
        expect(screen.getByTestId('user').textContent).toEqual('none');
        expect(onUserChange).toHaveBeenLastCalledWith(null);
    });

    it('ignores a session query that began before a logout which has already settled', async () => {
        let settleQuery: (value: { status: number; userId?: string }) => void = () => {};
        const query = jest
            .fn()
            .mockResolvedValueOnce({ status: 200, userId: 'jdoe' })
            .mockImplementationOnce(
                () =>
                    new Promise((resolve) => {
                        settleQuery = resolve;
                    })
            );
        const service = createService({ query });
        const onUserChange = renderSession(service);
        await screen.findByText('authenticated');

        act(() => {
            window.dispatchEvent(new Event('focus'));
        });
        expect(query).toHaveBeenCalledTimes(2);

        await act(async () => {
            fireEvent.click(screen.getByTestId('logout'));
        });
        expect(service.logout).toHaveBeenCalledTimes(1);
        expect(screen.getByTestId('status').textContent).toEqual('anonymous');

        await act(async () => {
            settleQuery({ status: 200, userId: 'jdoe' });
        });

        expect(screen.getByTestId('status').textContent).toEqual('anonymous');
        expect(screen.getByTestId('user').textContent).toEqual('none');
        expect(onUserChange).toHaveBeenLastCalledWith(null);
    });

    it('keeps another tab signed out while the logout request there is unsettled', async () => {
        const query = jest.fn().mockResolvedValue({ status: 200, userId: 'jdoe' });
        const service = createService({ query });
        renderSession(service);
        await screen.findByText('authenticated');

        act(() => {
            channels[0].onmessage?.({ data: 'logout' } as MessageEvent);
        });
        expect(screen.getByTestId('status').textContent).toEqual('anonymous');

        await act(async () => {
            window.dispatchEvent(new Event('focus'));
        });
        expect(query).toHaveBeenCalledTimes(2);
        expect(screen.getByTestId('status').textContent).toEqual('anonymous');

        await act(async () => {
            channels[0].onmessage?.({ data: 'logout-settled' } as MessageEvent);
            window.dispatchEvent(new Event('focus'));
        });
        expect(query).toHaveBeenCalledTimes(3);
        expect(screen.getByTestId('status').textContent).toEqual('authenticated');
    });

    it('queries the session normally after signing in again over an unsettled logout', async () => {
        const query = jest
            .fn()
            .mockResolvedValueOnce({ status: 200, userId: 'jdoe' })
            .mockResolvedValue({ status: 401 });
        const service = createService({
            query,
            logout: jest.fn(() => new Promise(() => {})),
        });
        renderSession(service);
        await screen.findByText('authenticated');

        fireEvent.click(screen.getByTestId('logout'));
        fireEvent.click(screen.getByTestId('login'));
        expect(await screen.findByText('authenticated')).toBeInTheDocument();

        await act(async () => {
            window.dispatchEvent(new Event('focus'));
        });

        expect(await screen.findByText('anonymous')).toBeInTheDocument();
        expect(screen.getByTestId('error').textContent).toEqual('401');
    });

    it('follows a sign-in in another tab after an unsettled logout', async () => {
        const query = jest
            .fn()
            .mockResolvedValueOnce({ status: 200, userId: 'jdoe' })
            .mockResolvedValue({ status: 200, userId: 'jane' });
        const service = createService({ query });
        renderSession(service);
        await screen.findByText('authenticated');

        act(() => {
            channels[0].onmessage?.({ data: 'logout' } as MessageEvent);
        });
        expect(screen.getByTestId('status').textContent).toEqual('anonymous');

        await act(async () => {
            channels[0].onmessage?.({ data: 'login' } as MessageEvent);
        });

        expect(await screen.findByText('authenticated')).toBeInTheDocument();
        expect(screen.getByTestId('user').textContent).toEqual('jane');
    });

    it('drops the local session when another tab logs out, without calling the service', async () => {
        const service = createService({ query: jest.fn().mockResolvedValue({ status: 200, userId: 'jdoe' }) });
        renderSession(service);
        await screen.findByText('authenticated');

        act(() => {
            channels[0].onmessage?.({ data: 'logout' } as MessageEvent);
        });

        expect(screen.getByTestId('status').textContent).toEqual('anonymous');
        expect(screen.getByTestId('user').textContent).toEqual('none');
        expect(service.logout).not.toHaveBeenCalled();
    });

    it('re-queries the session when another tab signs in', async () => {
        const query = jest
            .fn()
            .mockResolvedValueOnce({ status: 401 })
            .mockResolvedValueOnce({ status: 200, userId: 'jdoe' });
        const service = createService({ query });
        renderSession(service);
        await screen.findByText('anonymous');

        await act(async () => {
            channels[0].onmessage?.({ data: 'login' } as MessageEvent);
        });

        expect(await screen.findByText('authenticated')).toBeInTheDocument();
        expect(query).toHaveBeenCalledTimes(2);
    });

    it('re-queries the session when the window regains focus', async () => {
        const query = jest
            .fn()
            .mockResolvedValueOnce({ status: 401 })
            .mockResolvedValueOnce({ status: 200, userId: 'jdoe' });
        const service = createService({ query });
        renderSession(service);
        await screen.findByText('anonymous');

        await act(async () => {
            window.dispatchEvent(new Event('focus'));
        });

        expect(await screen.findByText('authenticated')).toBeInTheDocument();
    });

    it('handles a session expiry once even when several requests are refused', async () => {
        const service = createService({ query: jest.fn().mockResolvedValue({ status: 200, userId: 'jdoe' }) });
        renderSession(service);
        await screen.findByText('authenticated');
        const generationBefore = Number(screen.getByTestId('generation').textContent);

        act(() => {
            fireEvent.click(screen.getByTestId('expire'));
            fireEvent.click(screen.getByTestId('expire'));
        });

        expect(screen.getByTestId('status').textContent).toEqual('anonymous');
        expect(screen.getByTestId('error').textContent).toEqual('401');
        expect(screen.getByTestId('session-on').textContent).toEqual('true');
        expect(Number(screen.getByTestId('generation').textContent)).toEqual(generationBefore + 1);

        fireEvent.click(screen.getByTestId('complete-handling'));
        await waitFor(() => expect(screen.getByTestId('session-on').textContent).toEqual('false'));

        fireEvent.click(screen.getByTestId('expire'));
        expect(Number(screen.getByTestId('generation').textContent)).toEqual(generationBefore + 1);
    });

    it('treats two refused requests in the same tick as one expiry', async () => {
        const service = createService({ query: jest.fn().mockResolvedValue({ status: 200, userId: 'jdoe' }) });
        const onUserChange = renderSession(service);
        await screen.findByText('authenticated');
        const generationBefore = Number(screen.getByTestId('generation').textContent);
        onUserChange.mockClear();

        // Both refusals arrive before the state update lands (no render between them).
        fireEvent.click(screen.getByTestId('expire-twice'));

        expect(onUserChange).toHaveBeenCalledTimes(1);
        expect(onUserChange).toHaveBeenCalledWith(null);
        expect(screen.getByTestId('status').textContent).toEqual('anonymous');
        expect(screen.getByTestId('error').textContent).toEqual('401');
        expect(screen.getByTestId('session-on').textContent).toEqual('true');
        expect(Number(screen.getByTestId('generation').textContent)).toEqual(generationBefore + 1);
    });

    it('clears a remembered sign-in destination on logout and on a logout in another tab', async () => {
        const service = createService({ query: jest.fn().mockResolvedValue({ status: 200, userId: 'jdoe' }) });
        renderSession(service);
        await screen.findByText('authenticated');

        window.sessionStorage.setItem(DESTINATION_STORAGE_KEY, '/service/discoverableclient');
        fireEvent.click(screen.getByTestId('logout'));
        expect(await screen.findByText('anonymous')).toBeInTheDocument();
        expect(window.sessionStorage.getItem(DESTINATION_STORAGE_KEY)).toBeNull();

        window.sessionStorage.setItem(DESTINATION_STORAGE_KEY, '/service/discoverableclient');
        act(() => {
            channels[0].onmessage?.({ data: 'logout' } as MessageEvent);
        });
        expect(window.sessionStorage.getItem(DESTINATION_STORAGE_KEY)).toBeNull();
    });

    it('expires the session once when a re-query of an active session is refused', async () => {
        const query = jest
            .fn()
            .mockResolvedValueOnce({ status: 200, userId: 'jdoe' })
            .mockResolvedValue({ status: 401 });
        const service = createService({ query });
        renderSession(service);
        await screen.findByText('authenticated');
        const generationBefore = Number(screen.getByTestId('generation').textContent);

        await act(async () => {
            window.dispatchEvent(new Event('focus'));
            window.dispatchEvent(new Event('focus'));
        });

        await waitFor(() => expect(screen.getByTestId('status').textContent).toEqual('anonymous'));
        expect(screen.getByTestId('error').textContent).toEqual('401');
        expect(Number(screen.getByTestId('generation').textContent)).toEqual(generationBefore + 1);
    });

    it('tracks password confirmation matching and resets the login state', async () => {
        const service = createService({
            login: jest
                .fn()
                .mockRejectedValue({ messageNumber: 'ZWEAT412E', messageType: 'ERROR', messageContent: 'Expired' }),
        });
        renderSession(service);
        await screen.findByText('anonymous');

        fireEvent.click(screen.getByTestId('validate'));
        expect(screen.getByTestId('matches').textContent).toEqual('true');
        fireEvent.click(screen.getByTestId('validate-mismatch'));
        expect(screen.getByTestId('matches').textContent).toEqual('false');

        fireEvent.click(screen.getByTestId('login'));
        await waitFor(() => expect(screen.getByTestId('expired').textContent).toEqual('true'));
        fireEvent.click(screen.getByTestId('return-to-login'));
        expect(screen.getByTestId('error').textContent).toEqual('none');
        expect(screen.getByTestId('expired').textContent).toEqual('false');
        expect(screen.getByTestId('session-on').textContent).toEqual('false');
    });
});
