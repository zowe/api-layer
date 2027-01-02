/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { useEffect, useRef } from 'react';
import { createPortal } from 'react-dom';
import type { ExplorerSystem } from './explorerSystem';
import { layoutOperationId, operationLabel } from './explorerOperations';
import type { ExplorerOperation } from './explorerOperations';

const FOCUSABLE_SELECTOR = [
    'a[href]',
    'button:not([disabled])',
    'input:not([disabled]):not([type="hidden"])',
    'select:not([disabled])',
    'textarea:not([disabled])',
    '[tabindex]:not([tabindex="-1"])',
].join(', ');

function isRendered(element: HTMLElement): boolean {
    if (element.hidden || element.getAttribute('aria-hidden') === 'true') {
        return false;
    }
    if (element.closest('[hidden]') !== null) {
        return false;
    }
    const style = typeof getComputedStyle === 'function' ? getComputedStyle(element) : null;
    return style === null || (style.display !== 'none' && style.visibility !== 'hidden');
}

/**
 * Elements of the sheet that take keyboard focus, in DOM order. Swagger UI renders its own
 * component tree inside the sheet; parts of it are hidden by explorer.css (the operation summary
 * the sheet header replaces, the documented responses the detail already shows), so the focus
 * trap must skip what the browser does not render.
 */
export function sheetFocusables(root: HTMLElement): HTMLElement[] {
    return Array.from(root.querySelectorAll<HTMLElement>(FOCUSABLE_SELECTOR)).filter(isRendered);
}

export interface ExplorerTrySheetProps {
    operation: ExplorerOperation;
    /** Swagger UI's resolved subtree of the operation; undefined until it arrives. */
    resolved: unknown;
    system: ExplorerSystem;
    /** Close the sheet; the layout returns focus to the `explorer-try` trigger. */
    onClose: () => void;
}

/**
 * Try it out side sheet (E6): a modal dialog on the right (<= 520px on desktop, full screen under
 * 720px, explorer.css) that hosts Swagger UI's own try-it-out for the selected operation. The
 * `OperationContainer` component of Swagger UI's system renders the editable parameters and body,
 * Execute and Clear, the request snippets (incl. cURL (CMD)) and the live response; the layout
 * enables its try-it-out state on open. The separate-credentials note lives in the sheet. A 401
 * of the service endpoint is displayed here and never reaches the Catalog session.
 */
export default function ExplorerTrySheet({ operation, resolved, system, onClose }: ExplorerTrySheetProps) {
    const { getComponent, layoutActions } = system;
    const sheetRef = useRef<HTMLDivElement>(null);
    const OperationContainer = typeof getComponent === 'function' ? getComponent('OperationContainer', true) : null;
    const tryItOutKey = ['operations', operation.tag, layoutOperationId(operation), 'try-it-out'];
    // Swagger UI's OperationContainer reads the resolved subtree once at render and is bound to
    // its own store selectors, so a sheet opened before the resolution finished would stay on the
    // empty body. Keying it on the arrival of the subtree remounts it with the operation Swagger
    // UI resolved; the edited parameters and the response live in Swagger UI's store and survive.
    const resolvedKey = resolved === undefined || resolved === null ? 'pending' : 'resolved';

    useEffect(() => {
        layoutActions?.show?.(tryItOutKey, true);
        return () => {
            layoutActions?.show?.(tryItOutKey, false);
        };
    }, [layoutActions, operation]);

    useEffect(() => {
        const previousOverflow = document.body.style.overflow;
        document.body.style.overflow = 'hidden';
        return () => {
            document.body.style.overflow = previousOverflow;
        };
    }, []);

    useEffect(() => {
        const node = sheetRef.current;
        if (node !== null) {
            node.focus();
        }
    }, []);

    // Modal keyboard: Esc closes the sheet, Tab and Shift+Tab stay inside it. A document listener
    // (the Explorer layout's own one stands down while the sheet is open) catches the keys even
    // when focus sits on the sheet itself rather than on one of its controls.
    useEffect(() => {
        const onKeyDown = (event: KeyboardEvent): void => {
            if (event.defaultPrevented) {
                return;
            }
            if (event.key === 'Escape') {
                event.preventDefault();
                event.stopPropagation();
                onClose();
                return;
            }
            if (event.key !== 'Tab') {
                return;
            }
            const root = sheetRef.current;
            if (root === null) {
                return;
            }
            const items = sheetFocusables(root);
            if (items.length === 0) {
                event.preventDefault();
                root.focus();
                return;
            }
            const first = items[0];
            const last = items[items.length - 1];
            const active = document.activeElement as HTMLElement | null;
            const outside = active === null || active === root || !root.contains(active);
            if (event.shiftKey) {
                if (outside || active === first) {
                    event.preventDefault();
                    last.focus();
                }
            } else if (outside || active === last) {
                event.preventDefault();
                first.focus();
            }
        };
        document.addEventListener('keydown', onKeyDown);
        return () => document.removeEventListener('keydown', onKeyDown);
    }, [onClose]);

    return createPortal(
        <>
            <div
                className="explorer-sheet-backdrop"
                data-testid="explorer-sheet-backdrop"
                aria-hidden="true"
                onMouseDown={(event) => {
                    event.preventDefault();
                    onClose();
                }}
            />
            <div
                className="swagger-ui explorer-sheet"
                role="dialog"
                aria-modal="true"
                aria-labelledby="explorer-sheet-title explorer-sheet-operation"
                data-testid="explorer-sheet"
                tabIndex={-1}
                ref={sheetRef}
            >
                <header className="explorer-sheet-head">
                    <div className="explorer-sheet-titles">
                        <h2 className="explorer-sheet-title" id="explorer-sheet-title">
                            Try it out
                        </h2>
                        <p className="explorer-sheet-operation" id="explorer-sheet-operation">
                            {operationLabel(operation)}
                        </p>
                    </div>
                    <button
                        type="button"
                        className="explorer-sheet-close"
                        data-testid="explorer-sheet-close"
                        onClick={onClose}
                    >
                        Close
                    </button>
                </header>
                <div className="explorer-sheet-scroll">
                    <p className="explorer-sheet-note" data-testid="swagger-credentials-note">
                        Try it out sends requests to the service endpoint with the credentials you authorize here. Those
                        credentials are separate from your API Catalog session, so a 401 from Try it out does not sign
                        you out of the Catalog.
                    </p>
                    {OperationContainer !== null ? (
                        <div className="explorer-sheet-body" data-testid="explorer-sheet-body">
                            {/* `allowTryItOut` is left to Swagger UI's own container default, the
                                same way its default layout mounts it, so `supportedSubmitMethods` /
                                `allowTryItOutFor` keep deciding what can be executed. */}
                            <OperationContainer
                                key={resolvedKey}
                                op={operation.node}
                                path={operation.path}
                                method={operation.method}
                                tag={operation.tag}
                                specPath={operation.specPath}
                            />
                        </div>
                    ) : null}
                </div>
            </div>
        </>,
        document.body
    );
}
