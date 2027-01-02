/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { useEffect, useRef, useState, useSyncExternalStore } from 'react';
import type { FocusEvent, KeyboardEvent } from 'react';
import { Link } from 'react-router';
import { useQueryClient } from '@tanstack/react-query';
import { apiClient } from '../../api/http';
import { refreshStaticApis } from '../../api/staticApi';
import type { RefreshResult } from '../../api/staticApi';
import { onboardingPath } from '../../app/routes';
import { useSession } from '../auth/session';
import DiagnosticAlert from '../diagnostics/DiagnosticAlert';
import { redactDiagnostic } from '../diagnostics/diagnose';
import {
    clearPendingStaticChangesIfRegistered,
    getPendingStaticChanges,
    invalidateAfterRefresh,
    refreshFailureDiagnostic,
    staticServiceId,
    subscribePendingStaticChanges,
} from './manageApis';
import type { PendingStaticChanges } from './manageApis';

export type RefreshApi = (options?: { signal?: AbortSignal }) => Promise<RefreshResult>;

export interface ManageApisMenuProps {
    /** Refresh implementation; tests inject a deterministic one. */
    refresh?: RefreshApi;
}

const defaultRefresh: RefreshApi = (options) => refreshStaticApis(apiClient, options ?? {});

type RefreshState =
    | { kind: 'idle' }
    | { kind: 'running' }
    | { kind: 'refreshed'; result: Extract<RefreshResult, { kind: 'success' }> }
    | { kind: 'partial'; result: Extract<RefreshResult, { kind: 'reported-errors' }> }
    | { kind: 'failed'; result: Exclude<RefreshResult, { kind: 'success' | 'reported-errors' }> };

function menuItems(menu: HTMLDivElement | null): HTMLElement[] {
    if (menu === null) {
        return [];
    }
    return Array.from(menu.querySelectorAll<HTMLElement>('[role="menuitem"]:not([disabled])'));
}

function messageText(message: { messageNumber?: string; messageContent: string }): string {
    const content = message.messageContent.trim();
    if (message.messageNumber !== undefined && content !== '') {
        return `${message.messageNumber}: ${content}`;
    }
    return message.messageNumber ?? content;
}

/**
 * "Manage APIs" menu (brief §5 "Manage APIs"): a keyboard-accessible menu button with Onboard new
 * API and Refresh static APIs. The refresh runs `POST /static-api/refresh` once per activation:
 * it shows a busy state, reports the server's actual result, offers a safe retry (a refresh is
 * idempotent and is never replayed automatically), keeps permission refusals apart from operation
 * failures and leaves a pending-changes notice when a saved definition was not displayed yet
 * because the refresh failed.
 *
 * A 200 answer with per-definition errors is a partial reload: the server registered the instances
 * it accepted and cancelled the removed ones, so the catalog queries are invalidated and the
 * registered instances are listed beside the errors instead of claiming nothing changed.
 */
export default function ManageApisMenu({ refresh = defaultRefresh }: ManageApisMenuProps) {
    const queryClient = useQueryClient();
    const session = useSession();
    const [menuOpen, setMenuOpen] = useState(false);
    const [state, setState] = useState<RefreshState>({ kind: 'idle' });
    const containerRef = useRef<HTMLDivElement>(null);
    const menuRef = useRef<HTMLDivElement>(null);
    const triggerRef = useRef<HTMLButtonElement>(null);
    const runningRef = useRef(false);
    const mountedRef = useRef(true);
    const pending = useSyncExternalStore<PendingStaticChanges | null>(
        subscribePendingStaticChanges,
        getPendingStaticChanges,
        getPendingStaticChanges
    );

    useEffect(
        () => () => {
            mountedRef.current = false;
        },
        []
    );

    useEffect(() => {
        if (!menuOpen) {
            return;
        }
        const first = menuItems(menuRef.current)[0];
        if (first !== undefined) {
            first.focus();
        }
        const handlePointerDown = (event: MouseEvent) => {
            if (containerRef.current !== null && !containerRef.current.contains(event.target as Node)) {
                setMenuOpen(false);
            }
        };
        document.addEventListener('mousedown', handlePointerDown);
        return () => document.removeEventListener('mousedown', handlePointerDown);
    }, [menuOpen]);

    const busy = state.kind === 'running';

    const closeAndRestoreFocus = () => {
        setMenuOpen(false);
        triggerRef.current?.focus();
    };

    const handleTriggerKeyDown = (event: KeyboardEvent<HTMLButtonElement>) => {
        if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
            event.preventDefault();
            setMenuOpen(true);
        } else if (event.key === 'Escape' && menuOpen) {
            event.preventDefault();
            closeAndRestoreFocus();
        }
    };

    const handleMenuKeyDown = (event: KeyboardEvent<HTMLDivElement>) => {
        if (event.key === 'Escape') {
            event.preventDefault();
            closeAndRestoreFocus();
            return;
        }
        if (event.key === 'Tab') {
            // Let focus leave the menu naturally; the menu closes so it does not stay over the page.
            setMenuOpen(false);
            return;
        }
        const items = menuItems(menuRef.current);
        if (items.length === 0) {
            return;
        }
        const currentIndex = items.indexOf(document.activeElement as HTMLElement);
        let nextIndex: number | null = null;
        if (event.key === 'ArrowDown') {
            nextIndex = currentIndex < 0 ? 0 : (currentIndex + 1) % items.length;
        } else if (event.key === 'ArrowUp') {
            nextIndex = currentIndex < 0 ? items.length - 1 : (currentIndex - 1 + items.length) % items.length;
        } else if (event.key === 'Home') {
            nextIndex = 0;
        } else if (event.key === 'End') {
            nextIndex = items.length - 1;
        }
        if (nextIndex !== null) {
            event.preventDefault();
            items[nextIndex].focus();
        }
    };

    const handleMenuBlur = (event: FocusEvent<HTMLDivElement>) => {
        const next = event.relatedTarget as Node | null;
        if (next === null || containerRef.current === null || !containerRef.current.contains(next)) {
            setMenuOpen(false);
        }
    };

    const startRefresh = async () => {
        // Never rejects: every outcome, including a request that could not be sent, becomes state here.
        if (runningRef.current || busy) {
            return;
        }
        runningRef.current = true;
        setMenuOpen(false);
        triggerRef.current?.focus();
        setState({ kind: 'running' });
        try {
            const result = await refresh();
            if (!mountedRef.current) {
                return;
            }
            if (result.kind === 'success') {
                clearPendingStaticChangesIfRegistered(result.registeredServices);
                invalidateAfterRefresh(queryClient).catch(() => {});
                setState({ kind: 'refreshed', result });
            } else if (result.kind === 'reported-errors') {
                clearPendingStaticChangesIfRegistered(result.registeredServices);
                invalidateAfterRefresh(queryClient).catch(() => {});
                setState({ kind: 'partial', result });
            } else {
                if (result.kind === 'unauthenticated') {
                    session.markSessionExpired();
                }
                setState({ kind: 'failed', result });
            }
        } catch {
            if (mountedRef.current) {
                setState({
                    kind: 'failed',
                    result: { kind: 'unreachable', summary: 'The request could not be sent.' },
                });
            }
        } finally {
            runningRef.current = false;
        }
    };

    const renderResult = () => {
        if (state.kind === 'idle') {
            return null;
        }
        if (state.kind === 'running') {
            return (
                <p role="status" className="manage-apis-busy" data-testid="manage-apis-busy">
                    Refreshing static API definitions…
                </p>
            );
        }
        if (state.kind === 'failed') {
            return (
                <DiagnosticAlert
                    diagnostic={refreshFailureDiagnostic(state.result)}
                    testId="manage-apis-error"
                    messageTestId="manage-apis-error-message"
                    onRetry={() => {
                        startRefresh().catch(() => {});
                    }}
                    retryTestId="manage-apis-retry"
                />
            );
        }
        const { registeredServices, warnings } = state.result;
        const messages = state.result.kind === 'success' ? state.result.messages : [];
        const notes = [...messages, ...warnings].map(messageText).filter((text) => text !== '');
        const serviceCount = new Set(registeredServices.map(staticServiceId)).size;
        const resultPanel = (
            <div role="status" className="manage-apis-result" data-testid="manage-apis-result">
                <p>
                    {registeredServices.length > 0
                        ? `Refreshed static API definitions. ${registeredServices.length} static ${
                              registeredServices.length === 1 ? 'instance' : 'instances'
                          } registered for ${serviceCount} ${serviceCount === 1 ? 'service' : 'services'}.`
                        : 'Refreshed static API definitions. No static services are registered.'}
                </p>
                {registeredServices.length > 0 && (
                    <p className="manage-apis-instances" data-testid="manage-apis-instances">
                        {registeredServices.map(redactDiagnostic).join(', ')}
                    </p>
                )}
                {registeredServices.length === 0 && (
                    <p>
                        <Link to={onboardingPath()}>Onboard a new API</Link> to add a static definition, then refresh
                        again.
                    </p>
                )}
                {notes.length > 0 && (
                    <ul className="manage-apis-notes" data-testid="manage-apis-notes">
                        {notes.map((note) => (
                            <li key={note}>{redactDiagnostic(note)}</li>
                        ))}
                    </ul>
                )}
            </div>
        );
        if (state.kind === 'partial') {
            return (
                <>
                    {resultPanel}
                    <DiagnosticAlert
                        diagnostic={refreshFailureDiagnostic(state.result)}
                        testId="manage-apis-error"
                        messageTestId="manage-apis-error-message"
                        onRetry={() => {
                            startRefresh().catch(() => {});
                        }}
                        retryTestId="manage-apis-retry"
                    />
                </>
            );
        }
        return resultPanel;
    };

    const pendingText = ((): string | null => {
        if (pending === null) {
            return null;
        }
        if (state.kind === 'failed') {
            return `Saved static definition for "${pending.serviceId}" is not displayed yet: the last refresh did not complete. Retry the refresh to display it.`;
        }
        if (state.kind === 'partial') {
            return `Saved static definition for "${pending.serviceId}" is not displayed yet: the last refresh reported errors and did not register it. Fix the reported problems, then refresh again.`;
        }
        return `Saved static definition for "${pending.serviceId}" is not displayed yet. Refresh static APIs to display it.`;
    })();

    return (
        <>
            <div className="manage-apis" ref={containerRef}>
                <button
                    ref={triggerRef}
                    id="manage-apis-button"
                    type="button"
                    className="manage-apis-button"
                    aria-haspopup="menu"
                    aria-expanded={menuOpen}
                    aria-controls="manage-apis-menu"
                    aria-busy={busy}
                    onClick={() => setMenuOpen((open) => !open)}
                    onKeyDown={handleTriggerKeyDown}
                >
                    {busy ? 'Refreshing static APIs…' : 'Manage APIs'}
                    <span className="manage-apis-caret" aria-hidden="true">
                        ▾
                    </span>
                </button>
                {menuOpen && (
                    <div
                        id="manage-apis-menu"
                        ref={menuRef}
                        className="manage-apis-menu"
                        role="menu"
                        aria-label="Manage APIs"
                        tabIndex={-1}
                        onKeyDown={handleMenuKeyDown}
                        onBlur={handleMenuBlur}
                    >
                        <Link
                            id="onboard-wizard-button"
                            role="menuitem"
                            className="manage-apis-item"
                            to={onboardingPath()}
                            onClick={() => setMenuOpen(false)}
                        >
                            <span className="manage-apis-item-title">Onboard new API</span>
                            <span className="manage-apis-item-hint">Configure a service and its routes</span>
                        </Link>
                        <button
                            id="refresh-api-button"
                            type="button"
                            role="menuitem"
                            className="manage-apis-item"
                            disabled={busy}
                            onClick={() => {
                                startRefresh().catch(() => {});
                            }}
                        >
                            <span className="manage-apis-item-title">Refresh static APIs</span>
                            <span className="manage-apis-item-hint">Reload static service definitions</span>
                        </button>
                    </div>
                )}
            </div>
            {renderResult()}
            {pendingText !== null && (
                <p role="status" className="manage-apis-pending" data-testid="pending-static-changes">
                    {pendingText}
                </p>
            )}
        </>
    );
}
