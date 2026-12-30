/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { useState } from 'react';
import type { ReactNode } from 'react';
import type { Diagnostic } from './diagnose';
import './diagnostics.css';

export interface DiagnosticAlertProps {
    diagnostic: Diagnostic;
    /** Test hook of the alert element. */
    testId?: string;
    /** Test hook of the cause paragraph (kept from the screens that rendered the raw message). */
    messageTestId?: string;
    onRetry?: () => void;
    retryLabel?: string;
    retryTestId?: string;
    copyTestId?: string;
    headingLevel?: 'h1' | 'h2' | 'h3';
    className?: string;
    /** Extra content of the alert (for example navigation links). */
    children?: ReactNode;
}

/**
 * Copy text to the clipboard without depends-on-HTTP: the async Clipboard API when the browser
 * exposes it, otherwise a hidden textarea with `execCommand('copy')`. Resolves false when the
 * browser offers neither, so the caller can omit its "copied" status.
 */
export async function copyDiagnosticText(text: string): Promise<boolean> {
    const clipboard = typeof navigator === 'undefined' ? undefined : navigator.clipboard;
    if (clipboard !== undefined && typeof clipboard.writeText === 'function') {
        try {
            await clipboard.writeText(text);
            return true;
        } catch {
            // fall through to the textarea fallback
        }
    }
    if (typeof document === 'undefined' || typeof document.execCommand !== 'function') {
        return false;
    }
    const area = document.createElement('textarea');
    area.value = text;
    area.setAttribute('readonly', 'readonly');
    area.style.position = 'fixed';
    area.style.opacity = '0';
    document.body.appendChild(area);
    try {
        area.select();
        return document.execCommand('copy');
    } catch {
        return false;
    } finally {
        document.body.removeChild(area);
    }
}

/**
 * One accessible alert for every diagnosis: cause, action, server message number, permitted
 * instance information, an explicit retry when the failure can be retried and a redacted copy of
 * the details. It is a role="alert" element, so it is announced when it appears; a poll that
 * repeats the same diagnosis keeps the same element and does not re-announce it.
 */
export default function DiagnosticAlert({
    diagnostic,
    testId,
    messageTestId,
    onRetry,
    retryLabel = 'Try again',
    retryTestId,
    copyTestId,
    headingLevel = 'h2',
    className,
    children,
}: DiagnosticAlertProps) {
    const [copied, setCopied] = useState(false);
    const Heading = headingLevel;
    const classes = ['diagnostic-alert', className ?? ''].filter((name) => name !== '').join(' ');

    const handleCopy = () => {
        copyDiagnosticText(diagnostic.details).then(
            (ok) => setCopied(ok),
            () => setCopied(false)
        );
    };

    return (
        <div role="alert" className={classes} data-testid={testId} data-diagnostic-kind={diagnostic.kind}>
            <Heading className="diagnostic-title">{diagnostic.title}</Heading>
            <p className="diagnostic-cause" data-testid={messageTestId}>
                {diagnostic.cause}
            </p>
            {(diagnostic.messageNumber !== null || diagnostic.instance !== null) && (
                <dl className="diagnostic-facts">
                    {diagnostic.messageNumber !== null && (
                        <div className="diagnostic-fact">
                            <dt>Message number</dt>
                            <dd data-testid={testId === undefined ? undefined : `${testId}-number`}>
                                <code>{diagnostic.messageNumber}</code>
                            </dd>
                        </div>
                    )}
                    {diagnostic.instance !== null && (
                        <div className="diagnostic-fact">
                            <dt>Instance</dt>
                            <dd data-testid={testId === undefined ? undefined : `${testId}-instance`}>
                                {diagnostic.instance}
                            </dd>
                        </div>
                    )}
                </dl>
            )}
            <p className="diagnostic-action">{diagnostic.action}</p>
            {children}
            <div className="diagnostic-actions">
                {onRetry !== undefined && diagnostic.retryable && (
                    <button type="button" className="diagnostic-retry" data-testid={retryTestId} onClick={onRetry}>
                        {retryLabel}
                    </button>
                )}
                <button
                    type="button"
                    className="diagnostic-copy"
                    data-testid={copyTestId ?? (testId === undefined ? undefined : `${testId}-copy`)}
                    onClick={handleCopy}
                >
                    Copy details
                </button>
            </div>
            {copied && (
                <p
                    role="status"
                    className="diagnostic-copied"
                    data-testid={testId === undefined ? undefined : `${testId}-copied`}
                >
                    Copied the redacted details to the clipboard.
                </p>
            )}
        </div>
    );
}
