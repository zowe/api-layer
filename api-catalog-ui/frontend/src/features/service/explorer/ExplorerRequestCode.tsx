/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { useContext, useEffect, useId, useRef, useState } from 'react';
import type { ComponentType, ReactNode } from 'react';
import { copyDiagnosticText } from '../../diagnostics/DiagnosticAlert';
import { codeSnippetsFor } from '../swaggerTransforms';
import { ExplorerViewContext } from './ExplorerViewContext';
import { plain } from './explorerSystem';
import {
    DEFAULT_LANGUAGE,
    generateRequestCode,
    languageByKey,
    previewRequest,
    REQUEST_CODE_LANGUAGES,
    redactRequest,
    sensitiveNames,
    staticExamples,
} from './requestCode';
import type { PreviewSystem, RequestCodeGroup } from './requestCode';

/** Local storage key of the last chosen language; a preference, never request data. */
export const LANGUAGE_STORAGE_KEY = 'apiml.catalog.requestCode.language';

const GROUPS: RequestCodeGroup[] = ['Shell', 'Languages and clients'];
const STATUS_RESET_MS = 4000;

function storedLanguage(): string {
    try {
        return window.localStorage.getItem(LANGUAGE_STORAGE_KEY) ?? DEFAULT_LANGUAGE;
    } catch {
        return DEFAULT_LANGUAGE;
    }
}

function storeLanguage(key: string): void {
    try {
        window.localStorage.setItem(LANGUAGE_STORAGE_KEY, key);
    } catch {
        // A blocked storage only costs the remembered choice.
    }
}

interface HighlighterProps {
    language: string;
    className?: string;
    renderPlainText?: (props: {
        children: ReactNode;
        PlainTextViewer: ComponentType<Record<string, unknown>>;
    }) => ReactNode;
    children: string;
}

export interface ExplorerRequestCodeProps extends PreviewSystem {
    path: string;
    method: string;
    getComponent?: (name: string, container?: boolean) => ComponentType<Record<string, unknown>> | null;
}

/**
 * Request code of the Try it out sheet (E13). It previews the request for the values entered
 * above, before and after Execute, in the language chosen from one native select (remembered for
 * the next sheet). Credentials are replaced with placeholders; the service's configured examples
 * are listed apart, as static text. Swagger UI's own snippet tabs under the live response are off.
 */
export default function ExplorerRequestCode(props: ExplorerRequestCodeProps) {
    const { path, method, getComponent, fn, specSelectors } = props;
    const view = useContext(ExplorerViewContext);
    const headingId = useId();
    const outputRef = useRef<HTMLDivElement>(null);
    const copyRef = useRef<HTMLButtonElement>(null);
    const [choice, setChoice] = useState(storedLanguage);
    const [wrap, setWrap] = useState(true);
    const [status, setStatus] = useState('');

    useEffect(() => {
        if (status === '') {
            return undefined;
        }
        const timer = window.setTimeout(() => setStatus(''), STATUS_RESET_MS);
        return () => window.clearTimeout(timer);
    }, [status]);

    const examples = staticExamples(view === null ? [] : codeSnippetsFor(view.service, view.apiKey), path);
    const example = examples.find((entry) => entry.key === choice);
    const languageKey = example === undefined && languageByKey(choice) === undefined ? DEFAULT_LANGUAGE : choice;

    let code: string | null;
    let syntax = 'text';
    const notes: string[] = [];
    if (example !== undefined) {
        code = example.code;
        notes.push('Example provided by the service. It does not follow the values entered above.');
    } else {
        const preview = previewRequest(props, path, method);
        const redaction =
            preview === null
                ? null
                : redactRequest(preview.request, sensitiveNames(plain(specSelectors?.securityDefinitions?.())));
        code =
            redaction === null
                ? null
                : generateRequestCode(languageKey, redaction.request, (fn ?? {}) as Record<string, unknown>);
        syntax = languageByKey(languageKey)?.syntax ?? 'text';
        if (code === null) {
            notes.push('Request code is not available for the current values.');
        } else {
            if (preview !== null && preview.missing.length > 0) {
                notes.push(`Enter ${preview.missing.join(', ')} to complete the request.`);
            }
            if (redaction?.redacted === true) {
                notes.push(
                    'Credentials are shown as placeholders such as <credentials>. Replace them with your own before you run the code.'
                );
            }
        }
    }

    const SyntaxHighlighter = (
        typeof getComponent === 'function' ? getComponent('SyntaxHighlighter', true) : null
    ) as ComponentType<HighlighterProps> | null;

    let output: ReactNode = null;
    if (code !== null && SyntaxHighlighter !== null) {
        output = (
            <SyntaxHighlighter
                language={syntax}
                className="explorer-request-code-text"
                renderPlainText={({ children, PlainTextViewer }) => (
                    <PlainTextViewer className="explorer-request-code-text">{children}</PlainTextViewer>
                )}
            >
                {code}
            </SyntaxHighlighter>
        );
    } else if (code !== null) {
        output = <pre className="explorer-request-code-text">{code}</pre>;
    }

    const choose = (key: string) => {
        setChoice(key);
        setStatus('');
        storeLanguage(key);
    };

    const copy = async () => {
        if (code === null) {
            return;
        }
        const copied = await copyDiagnosticText(code);
        // The textarea fallback takes focus; give it back to the button inside the modal sheet.
        copyRef.current?.focus();
        if (copied) {
            setStatus('Copied to clipboard.');
            return;
        }
        const selection = window.getSelection();
        if (selection !== null && outputRef.current !== null) {
            selection.removeAllRanges();
            selection.selectAllChildren(outputRef.current);
        }
        setStatus('Copying is not available in this browser. Select the code and copy it.');
    };

    return (
        <section className="explorer-request-code" data-testid="explorer-request-code" aria-labelledby={headingId}>
            <div className="explorer-request-code-head">
                <h4 id={headingId}>Request code</h4>
                <span className="explorer-request-code-hint">
                    {example === undefined ? 'Preview of the values entered above' : 'Static example'}
                </span>
            </div>
            <div className="explorer-request-code-box">
                <div className="explorer-request-code-tools">
                    <select
                        className="explorer-request-code-language"
                        data-testid="explorer-request-code-language"
                        aria-label="Language or client"
                        value={example === undefined ? languageKey : example.key}
                        onChange={(event) => choose(event.target.value)}
                    >
                        {GROUPS.map((group) => (
                            <optgroup key={group} label={group}>
                                {REQUEST_CODE_LANGUAGES.filter((language) => language.group === group).map(
                                    (language) => (
                                        <option key={language.key} value={language.key}>
                                            {language.label}
                                        </option>
                                    )
                                )}
                            </optgroup>
                        ))}
                        {examples.length > 0 ? (
                            <optgroup label="Service examples">
                                {examples.map((entry) => (
                                    <option key={entry.key} value={entry.key}>
                                        {entry.label}
                                    </option>
                                ))}
                            </optgroup>
                        ) : null}
                    </select>
                    <label className="explorer-request-code-wrap">
                        <input
                            type="checkbox"
                            data-testid="explorer-request-code-wrap"
                            checked={wrap}
                            onChange={(event) => setWrap(event.target.checked)}
                        />
                        Wrap lines
                    </label>
                    <button
                        type="button"
                        ref={copyRef}
                        className="explorer-request-code-copy"
                        data-testid="explorer-request-code-copy"
                        disabled={code === null}
                        onClick={() => {
                            copy().catch(() => {});
                        }}
                    >
                        Copy
                    </button>
                </div>
                <div
                    ref={outputRef}
                    className={`explorer-request-code-output${wrap ? '' : ' explorer-request-code-nowrap'}`}
                    data-testid="explorer-request-code-output"
                >
                    {output}
                </div>
            </div>
            {notes.length > 0 ? (
                <p className="explorer-request-code-note" data-testid="explorer-request-code-note">
                    {notes.join(' ')}
                </p>
            ) : null}
            <p className="explorer-request-code-status" role="status" data-testid="explorer-request-code-status">
                {status}
            </p>
        </section>
    );
}
