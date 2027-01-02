/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import * as log from 'loglevel';
import { userService } from '../../services';
import { clearDestination } from './destination';

export type SessionStatus = 'loading' | 'authenticated' | 'anonymous';

/** Error object as the login page reads it: the APIML message from the failed login response. */
export interface SessionError {
    status?: number;
    messageNumber?: string;
    messageType?: string;
    messageContent?: string;
    messageKey?: string;
}

export interface SessionCredentials {
    username: string;
    password: string;
    newPassword?: string;
}

export interface PasswordUpdateInput {
    newPassword?: string | null;
    repeatNewPassword?: string | null;
}

/**
 * Shape the login form consumes. It keeps the field names the Redux authentication reducer exposed
 * (`sessionOn`, `expired`, `expiredWarning`, `matches`, `loginSuccess`), so the login page states
 * (password update, suspended account, invalid credentials, pending, error) stay intact.
 */
export interface AuthenticationState {
    sessionOn: boolean;
    user: string | null;
    error: SessionError | null;
    loginSuccess: boolean;
    expired: boolean;
    expiredWarning: boolean;
    matches: boolean;
    showUpdatePassSuccess: boolean;
    onCompleteHandling: () => void;
}

export interface SessionService {
    login(credentials: SessionCredentials): Promise<unknown>;
    logout(): Promise<unknown>;
    query(): Promise<{ status: number; userId?: string }>;
}

export interface SessionContextValue {
    status: SessionStatus;
    user: string | null;
    /** Increases whenever the signed-in user changes; query keys use it to isolate users' data. */
    generation: number;
    authenticated: boolean;
    authentication: AuthenticationState;
    isFetching: boolean;
    login(credentials: SessionCredentials): Promise<void>;
    logout(): Promise<void>;
    validateInput(credentials: PasswordUpdateInput): void;
    returnToLogin(): void;
    /** Dismiss the password-update success notice without touching the other login state. */
    clearUpdatePassSuccess(): void;
    refresh(): Promise<void>;
    markSessionExpired(): void;
}

export interface SessionProviderProps {
    children: ReactNode;
    service?: SessionService;
    /**
     * Called when the signed-in user changes, with the new user id (null when signed out) and whether
     * a password update succeeded. Optional: the session context is the only owner of the state, the
     * shell passes no observer.
     */
    onUserChange?: (userId: string | null, options?: { showUpdatePassSuccess?: boolean }) => void;
}

interface SessionState {
    status: SessionStatus;
    user: string | null;
    generation: number;
    error: SessionError | null;
    loginSuccess: boolean;
    expired: boolean;
    expiredWarning: boolean;
    matches: boolean;
    sessionOn: boolean;
    showUpdatePassSuccess: boolean;
    isFetching: boolean;
}

const INITIAL: SessionState = {
    status: 'loading',
    user: null,
    generation: 0,
    error: null,
    loginSuccess: false,
    expired: false,
    expiredWarning: false,
    matches: false,
    sessionOn: false,
    showUpdatePassSuccess: false,
    isFetching: false,
};

const SessionContext = createContext<SessionContextValue | null>(null);

const MESSAGE_PASSWORD_EXPIRED = 'ZWEAT412E';
const MESSAGE_INVALID_NEW_PASSWORD = 'ZWEAT413E';
const MESSAGE_NEW_PASSWORD_RULE = 'ZWEAT604E';

function isRecord(value: unknown): value is Record<string, unknown> {
    return typeof value === 'object' && value !== null;
}

function toSessionError(error: unknown): SessionError {
    if (isRecord(error)) {
        const result: SessionError = {};
        if (typeof error.status === 'number') {
            result.status = error.status;
        }
        if (typeof error.messageNumber === 'string') {
            result.messageNumber = error.messageNumber;
        }
        if (typeof error.messageType === 'string') {
            result.messageType = error.messageType;
        }
        if (typeof error.messageContent === 'string') {
            result.messageContent = error.messageContent;
        }
        if (typeof error.messageKey === 'string') {
            result.messageKey = error.messageKey;
        }
        if (Object.keys(result).length > 0) {
            return result;
        }
    }
    return { messageContent: typeof error === 'string' && error !== '' ? error : 'Login failed' };
}

/**
 * Small session context (brief §4 "Session provider"). It owns the signed-in user only:
 *
 * - restoration is server-verified through `/auth/query` on mount, on tab focus and when another
 *   tab announces a sign-in, so stale client state never grants a session;
 * - the session cookie is the only credential; nothing is written to storage except the display
 *   name the catalog screens read and the internal destination of a pending sign-in;
 * - an expired session is handled once (`markSessionExpired` is idempotent until the next sign-in)
 *   and the login page shows the "session expired" message through `sessionOn`;
 * - `auth_channel` keeps tabs in step: `logout` drops the local session, `login` re-queries.
 */
export function SessionProvider({ children, service = userService, onUserChange }: SessionProviderProps) {
    const [state, setState] = useState<SessionState>(INITIAL);
    const statusRef = useRef<SessionStatus>('loading');
    const expiredHandledRef = useRef(false);
    const channelRef = useRef<BroadcastChannel | null>(null);
    /** Increases whenever a logout starts, so a query that began earlier cannot restore the session. */
    const logoutEpochRef = useRef(0);
    /** Logout requests (local or announced by another tab) that have not settled yet. */
    const pendingLogoutsRef = useRef(0);

    useEffect(() => {
        statusRef.current = state.status;
    }, [state.status]);

    const broadcast = useCallback((message: 'login' | 'logout' | 'logout-settled') => {
        try {
            channelRef.current?.postMessage(message);
        } catch (error) {
            log.debug('Could not notify other tabs', error);
        }
    }, []);

    const becomeAnonymous = useCallback(
        (error: SessionError | null) => {
            onUserChange?.(null);
            setState((prev) => ({ ...INITIAL, status: 'anonymous', generation: prev.generation + 1, error }));
        },
        [onUserChange]
    );

    /**
     * Mark the session as expired after a protected request was refused. Repeated refusals (several
     * requests failing in the same expiry) must not re-handle the expiry: the guard makes the first
     * call the only one that changes state, until the next successful sign-in clears it.
     */
    const markSessionExpired = useCallback(() => {
        if (expiredHandledRef.current || statusRef.current !== 'authenticated') {
            return;
        }
        expiredHandledRef.current = true;
        log.debug('The API Catalog session expired');
        onUserChange?.(null);
        setState((prev) => {
            if (prev.status !== 'authenticated') {
                return prev;
            }
            return {
                ...prev,
                status: 'anonymous',
                user: null,
                generation: prev.generation + 1,
                error: { status: 401 },
                loginSuccess: false,
                expired: false,
                expiredWarning: false,
                sessionOn: true,
                showUpdatePassSuccess: false,
                isFetching: false,
            };
        });
    }, [onUserChange]);

    // Never rejects: the service call is caught and logged below, so callers treat the query as
    // fire-and-forget and consume its promise only so a rejection cannot go unhandled.
    const querySession = useCallback(async () => {
        const logoutEpoch = logoutEpochRef.current;
        let response: { status: number; userId?: string } | null | undefined = null;
        try {
            response = await service.query();
        } catch (error) {
            log.debug('Session query failed', error);
        }

        // Until the logout request invalidates the cookie, `/auth/query` can still answer 200. A query
        // that started before a logout or answered while one is unsettled must not sign the user back in.
        if (logoutEpochRef.current !== logoutEpoch || pendingLogoutsRef.current > 0) {
            return;
        }

        if (
            response !== null &&
            response !== undefined &&
            response.status === 200 &&
            typeof response.userId === 'string' &&
            response.userId !== ''
        ) {
            const { userId } = response;
            expiredHandledRef.current = false;
            onUserChange?.(userId);
            setState((prev) => {
                const sameUser = prev.status === 'authenticated' && prev.user === userId;
                return {
                    ...prev,
                    status: 'authenticated',
                    user: userId,
                    error: null,
                    loginSuccess: sameUser ? prev.loginSuccess : false,
                    expired: false,
                    expiredWarning: false,
                    sessionOn: true,
                    isFetching: false,
                    generation: sameUser ? prev.generation : prev.generation + 1,
                };
            });
            return;
        }

        if (statusRef.current === 'authenticated') {
            markSessionExpired();
        } else if (statusRef.current === 'loading') {
            becomeAnonymous(null);
        }
        // While already anonymous the page keeps its state (a login error or the expired message).
    }, [service, onUserChange, becomeAnonymous, markSessionExpired]);

    const login = useCallback(
        async (credentials: SessionCredentials) => {
            setState((prev) => ({ ...prev, isFetching: true, error: null, loginSuccess: false }));
            try {
                await service.login(credentials);
                try {
                    window.localStorage.setItem('username', credentials.username);
                } catch (error) {
                    log.debug('Could not store the display name', error);
                }
                expiredHandledRef.current = false;
                pendingLogoutsRef.current = 0;
                const passwordUpdated = typeof credentials.newPassword === 'string' && credentials.newPassword !== '';
                onUserChange?.(credentials.username, { showUpdatePassSuccess: passwordUpdated });
                broadcast('login');
                setState((prev) => ({
                    ...prev,
                    status: 'authenticated',
                    user: credentials.username,
                    error: null,
                    loginSuccess: true,
                    expired: false,
                    expiredWarning: false,
                    sessionOn: true,
                    showUpdatePassSuccess: passwordUpdated,
                    isFetching: false,
                    generation: prev.generation + 1,
                }));
            } catch (error) {
                const failure = toSessionError(error);
                const passwordExpired = failure.messageNumber === MESSAGE_PASSWORD_EXPIRED;
                setState((prev) => ({
                    ...prev,
                    status: 'anonymous',
                    user: null,
                    error: failure,
                    loginSuccess: false,
                    isFetching: false,
                    sessionOn: false,
                    showUpdatePassSuccess: false,
                    expired:
                        passwordExpired ||
                        ((failure.messageNumber === MESSAGE_INVALID_NEW_PASSWORD ||
                            failure.messageNumber === MESSAGE_NEW_PASSWORD_RULE) &&
                            prev.expired),
                    expiredWarning: passwordExpired,
                    generation: prev.generation + 1,
                }));
            }
        },
        [service, onUserChange, broadcast]
    );

    const logout = useCallback(async () => {
        // The local sign-out is immediate and does not depend on the logout request: a slow or
        // unanswered request must not keep the UI signed in. While it is unsettled, session queries
        // that still see the old cookie are ignored.
        logoutEpochRef.current += 1;
        pendingLogoutsRef.current += 1;
        broadcast('logout');
        clearDestination();
        expiredHandledRef.current = false;
        onUserChange?.(null);
        setState((prev) => ({ ...INITIAL, status: 'anonymous', generation: prev.generation + 1 }));
        try {
            await service.logout();
        } catch (error) {
            log.debug('Logout request failed', error);
        } finally {
            pendingLogoutsRef.current = Math.max(0, pendingLogoutsRef.current - 1);
            broadcast('logout-settled');
        }
    }, [service, broadcast, onUserChange]);

    const validateInput = useCallback((credentials: PasswordUpdateInput) => {
        setState((prev) => ({ ...prev, matches: credentials.newPassword === credentials.repeatNewPassword }));
    }, []);

    const returnToLogin = useCallback(() => {
        setState((prev) => ({
            ...prev,
            error: null,
            expired: false,
            expiredWarning: false,
            sessionOn: false,
            matches: false,
            loginSuccess: false,
            showUpdatePassSuccess: false,
        }));
    }, []);

    const onCompleteHandling = useCallback(() => {
        // The login page calls this while rendering the expired-session message; defer the state
        // update so it never updates the provider during another component's render.
        Promise.resolve()
            .then(() => {
                setState((prev) => (prev.sessionOn ? { ...prev, sessionOn: false } : prev));
            })
            .catch(() => {});
    }, []);

    const clearUpdatePassSuccess = useCallback(() => {
        setState((prev) => (prev.showUpdatePassSuccess ? { ...prev, showUpdatePassSuccess: false } : prev));
    }, []);

    useEffect(() => {
        if (typeof globalThis.BroadcastChannel !== 'function') {
            return undefined;
        }
        const channel = new BroadcastChannel('auth_channel');
        channel.onmessage = (event: MessageEvent) => {
            if (event.data === 'logout') {
                logoutEpochRef.current += 1;
                pendingLogoutsRef.current += 1;
                clearDestination();
                expiredHandledRef.current = false;
                onUserChange?.(null);
                setState((prev) => ({ ...INITIAL, status: 'anonymous', generation: prev.generation + 1 }));
            } else if (event.data === 'logout-settled') {
                pendingLogoutsRef.current = Math.max(0, pendingLogoutsRef.current - 1);
            } else if (event.data === 'login') {
                pendingLogoutsRef.current = 0;
                querySession().catch(() => {});
            }
        };
        channelRef.current = channel;
        return () => {
            channel.onmessage = null;
            channel.close();
            channelRef.current = null;
        };
    }, [querySession, onUserChange]);

    useEffect(() => {
        querySession().catch(() => {});
        const handleFocus = () => {
            querySession().catch(() => {});
        };
        window.addEventListener('focus', handleFocus);
        return () => {
            window.removeEventListener('focus', handleFocus);
        };
    }, [querySession]);

    const authentication = useMemo<AuthenticationState>(
        () => ({
            sessionOn: state.sessionOn,
            user: state.user,
            error: state.error,
            loginSuccess: state.loginSuccess,
            expired: state.expired,
            expiredWarning: state.expiredWarning,
            matches: state.matches,
            showUpdatePassSuccess: state.showUpdatePassSuccess,
            onCompleteHandling,
        }),
        [state, onCompleteHandling]
    );

    const value = useMemo<SessionContextValue>(
        () => ({
            status: state.status,
            user: state.user,
            generation: state.generation,
            authenticated: state.status === 'authenticated',
            authentication,
            isFetching: state.isFetching,
            login,
            logout,
            validateInput,
            returnToLogin,
            clearUpdatePassSuccess,
            refresh: querySession,
            markSessionExpired,
        }),
        [
            state.status,
            state.user,
            state.generation,
            state.isFetching,
            authentication,
            login,
            logout,
            validateInput,
            returnToLogin,
            clearUpdatePassSuccess,
            querySession,
            markSessionExpired,
        ]
    );

    return <SessionContext.Provider value={value}>{children}</SessionContext.Provider>;
}

export function useSession(): SessionContextValue {
    const value = useContext(SessionContext);
    if (value === null) {
        throw new Error('useSession must be used inside a SessionProvider');
    }
    return value;
}
