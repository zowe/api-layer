/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { useEffect, useMemo, useRef, useState } from 'react';
import type { ExplorerSystem, SwaggerFn } from './explorerSystem';
import { plain } from './explorerSystem';
import {
    authenticationAlternatives,
    authenticationLabel,
    parameterRows,
    requestBodyView,
    responseViews,
    securityRequirements,
    stringList,
} from './explorerDetail';
import type { RequestBodyView, SecuritySchemeMap } from './explorerDetail';
import { BodyFields, PathText, exampleTextFor } from './explorerParts';
import ExplorerResponses from './ExplorerResponses';
import { operationLabel } from './explorerOperations';
import type { ExplorerOperation } from './explorerOperations';

export interface ExplorerPager {
    previous: ExplorerOperation | null;
    next: ExplorerOperation | null;
    /** Position of the selected operation in the filtered list, -1 when the filter hides it. */
    index: number;
    /** Number of operations the filter leaves. */
    total: number;
    filtering: boolean;
}

interface ExplorerOperationDetailProps {
    operation: ExplorerOperation;
    /** Swagger UI's resolved subtree of the selected operation, or undefined while it resolves. */
    resolved: unknown;
    system: ExplorerSystem;
    /** True when the detail is explicitly selected (the narrow layout shows the detail pane). */
    open: boolean;
    /** True when the detail pane is visible, so a pending selection focus can land. */
    visible: boolean;
    /** Bumped by every selection the user makes, so the heading takes focus even on the same key. */
    focusRequest: number;
    /** Consumes the layout's pending selection focus; false when no user selection is waiting. */
    claimFocus: () => boolean;
    pager: ExplorerPager;
    onSelect: (operation: ExplorerOperation) => void;
    onClearFilters: () => void;
    /** Opens Swagger UI's own auth dialog (the layout opens the API details disclosure around it). */
    onOpenAuth: () => void;
    /** Opens the Try it out side sheet (E6) for the selected operation. */
    onOpenTryItOut: () => void;
}

function documentValue(specJson: unknown, key: string): unknown {
    if (specJson === null || specJson === undefined) {
        return undefined;
    }
    const getter = (specJson as { get?: unknown }).get;
    const value =
        typeof getter === 'function'
            ? (specJson as { get: (name: string) => unknown }).get(key)
            : (specJson as Record<string, unknown>)[key];
    return plain(value);
}

function RequestBodySection({ body, fn }: { body: RequestBodyView; fn: SwaggerFn | undefined }) {
    const [mediaType, setMediaType] = useState('');
    const active = body.contents.find((content) => content.mediaType === mediaType) ?? body.contents[0];
    const example = active === undefined ? undefined : exampleTextFor(active, fn);
    return (
        <section
            className="explorer-section"
            data-testid="explorer-request-body"
            aria-labelledby="explorer-request-body-title"
        >
            <div className="explorer-section-head">
                <h5 className="explorer-section-title" id="explorer-request-body-title">
                    Request body
                </h5>
                {body.required && <span className="explorer-required">Required</span>}
                {body.contents.length > 1 && (
                    <select
                        className="explorer-media-type"
                        data-testid="explorer-body-media-type"
                        aria-label="Request media type"
                        value={active?.mediaType ?? ''}
                        onChange={(event) => setMediaType(event.target.value)}
                    >
                        {body.contents.map((content) => (
                            <option key={content.mediaType} value={content.mediaType}>
                                {content.mediaType}
                            </option>
                        ))}
                    </select>
                )}
            </div>
            {body.description !== '' && <p className="explorer-text">{body.description}</p>}
            {active !== undefined && (
                <div className="explorer-split">
                    <div className="explorer-split-pane" data-testid="explorer-body-fields">
                        <p className="explorer-pane-title">Fields</p>
                        <BodyFields schema={active.schema} />
                    </div>
                    {example !== undefined && (
                        <div className="explorer-split-pane" data-testid="explorer-body-example">
                            <p className="explorer-pane-title">{`Example · ${active.mediaType}`}</p>
                            <pre className="explorer-code">
                                <code>{example}</code>
                            </pre>
                        </div>
                    )}
                </div>
            )}
        </section>
    );
}

/**
 * Operation detail of the OpenAPI Explorer (E5): the selected operation only, always expanded.
 * Heading (summary, operationId or `METHOD path`) takes focus when a selection opens or moves the
 * detail; then the description, the route box with its copy button, the authentication
 * requirements with the "Details" button that opens Swagger UI's auth dialog, the deprecated
 * marker, the parameters stacked, the request body fields beside their example, and Previous /
 * Next over the filtered list. Swagger UI's resolved subtree supplies the operation's parameters,
 * body and responses.
 */
export default function ExplorerOperationDetail({
    operation,
    resolved,
    system,
    open,
    visible,
    focusRequest,
    claimFocus,
    pager,
    onSelect,
    onClearFilters,
    onOpenAuth,
    onOpenTryItOut,
}: ExplorerOperationDetailProps) {
    const { specSelectors, getComponent, fn } = system;
    const headingRef = useRef<HTMLHeadingElement>(null);
    const fallbackRef = useRef<HTMLInputElement>(null);
    const [copyState, setCopyState] = useState<'idle' | 'copied' | 'failed'>('idle');
    const mounted = useRef(false);
    const previous = useRef({ open, focusRequest });

    // The first page render never takes focus, even with an operation selected in the URL. A detail
    // that mounts after a user selection does, and so does every later selection the user makes:
    // `selectOperation` records a pending focus and bumps `focusRequest` on every selection
    // (including the already default one), and the narrow layout flips `open` when the detail
    // opens. Only a pending selection is consumed, once: a detail that mounts or re-renders without
    // one (filtering through zero results, browser Back, a changed derived default) leaves focus
    // where it is, so typing in the search field or method filter is never interrupted (WCAG 3.2.2
    // On Input). A hidden pane keeps the request pending until it shows.
    useEffect(() => {
        const first = !mounted.current;
        const last = previous.current;
        mounted.current = true;
        previous.current = { open, focusRequest };
        const selectionChanged = !first && (last.focusRequest !== focusRequest || (!last.open && open));
        if (visible && (first || selectionChanged) && claimFocus() && headingRef.current !== null) {
            headingRef.current.focus();
        }
    }, [open, visible, focusRequest]);

    useEffect(() => {
        setCopyState('idle');
    }, [operation.key]);

    useEffect(() => {
        if (copyState === 'failed' && fallbackRef.current !== null) {
            fallbackRef.current.focus();
            fallbackRef.current.select();
        }
    }, [copyState]);

    const resolvedOperation = useMemo(() => plain<Record<string, unknown>>(resolved), [resolved]);
    const specJson = typeof specSelectors.specJson === 'function' ? specSelectors.specJson() : undefined;
    const isOAS3 = typeof specSelectors.isOAS3 === 'function' ? specSelectors.isOAS3() === true : false;

    const schemeMap = plain<SecuritySchemeMap>(
        typeof specSelectors.securityDefinitions === 'function' ? specSelectors.securityDefinitions() : undefined
    );
    const requirements = securityRequirements(
        resolvedOperation?.security !== undefined ? resolvedOperation.security : operation.security,
        documentValue(specJson, 'security')
    );
    const authentication = authenticationLabel(authenticationAlternatives(requirements, schemeMap));

    const parameters = parameterRows(resolvedOperation?.parameters);
    const operationConsumes = stringList(resolvedOperation?.consumes);
    const consumes = operationConsumes.length > 0 ? operationConsumes : stringList(documentValue(specJson, 'consumes'));
    const body = requestBodyView(resolvedOperation, { isOAS3, consumes });
    const operationProduces = stringList(resolvedOperation?.produces ?? operation.document?.produces);
    const produces = operationProduces.length > 0 ? operationProduces : stringList(documentValue(specJson, 'produces'));
    // Swagger UI resolves the selected operation asynchronously. Until it does, the status codes and
    // descriptions the document itself declares are shown, so the responses section is never blank.
    const pending = resolvedOperation === undefined;
    const responses = responseViews(pending ? operation.document : resolvedOperation, { isOAS3, produces });

    const { description } = operation;
    const Markdown = typeof getComponent === 'function' ? getComponent('Markdown', true) : null;

    const copyRoute = (): void => {
        const clipboard = typeof navigator === 'undefined' ? undefined : navigator.clipboard;
        if (clipboard === undefined || typeof clipboard.writeText !== 'function') {
            setCopyState('failed');
            return;
        }
        clipboard.writeText(operation.path).then(
            () => setCopyState('copied'),
            () => setCopyState('failed')
        );
    };

    const routeLabel = `${operation.method.toUpperCase()} ${operation.path}`;

    return (
        <article className="explorer-op" data-testid="explorer-operation-detail" aria-labelledby="explorer-heading">
            <header className="explorer-op-head">
                <div className="explorer-op-title">
                    <h4
                        className="explorer-operation-heading"
                        id="explorer-heading"
                        data-testid="explorer-operation-heading"
                        tabIndex={-1}
                        ref={headingRef}
                    >
                        {operationLabel(operation)}
                    </h4>
                    <button type="button" className="explorer-try" data-testid="explorer-try" onClick={onOpenTryItOut}>
                        Try it out
                    </button>
                </div>
                {operation.deprecated && (
                    <p className="explorer-deprecated" data-testid="explorer-deprecated">
                        Deprecated
                    </p>
                )}
                {description !== '' && (
                    <div className="explorer-operation-description" data-testid="explorer-operation-description">
                        {Markdown !== null ? <Markdown source={description} /> : description}
                    </div>
                )}
                <div className="explorer-route" data-testid="explorer-route">
                    <span className={`explorer-method explorer-method-${operation.method}`}>
                        {operation.method.toUpperCase()}
                    </span>
                    <code className="explorer-route-path" aria-label={routeLabel}>
                        <PathText path={operation.path} />
                    </code>
                    <button
                        type="button"
                        className="explorer-copy"
                        data-testid="explorer-copy-route"
                        aria-label={`Copy the route ${operation.path}`}
                        onClick={copyRoute}
                    >
                        Copy
                    </button>
                    {copyState === 'copied' && (
                        <span className="explorer-copy-status" role="status" data-testid="explorer-copy-status">
                            Copied
                        </span>
                    )}
                </div>
                {copyState === 'failed' && (
                    <div className="explorer-copy-fallback" data-testid="explorer-route-fallback">
                        <label className="explorer-copy-fallback-label" htmlFor="explorer-route-fallback-input">
                            Copy failed. Select the route and copy it manually.
                        </label>
                        <input
                            id="explorer-route-fallback-input"
                            className="explorer-copy-fallback-input"
                            data-testid="explorer-route-fallback-input"
                            readOnly
                            value={operation.path}
                            ref={fallbackRef}
                        />
                    </div>
                )}
                {authentication !== '' && (
                    <div className="explorer-auth" data-testid="explorer-authentication">
                        <span className="explorer-auth-label">Authentication</span>
                        <strong className="explorer-auth-value">{authentication}</strong>
                        <button
                            type="button"
                            className="explorer-auth-details"
                            data-testid="explorer-auth-details"
                            onClick={onOpenAuth}
                        >
                            Details
                        </button>
                    </div>
                )}
            </header>

            {parameters.length > 0 && (
                <section
                    className="explorer-section"
                    data-testid="explorer-parameters"
                    aria-labelledby="explorer-parameters-title"
                >
                    <h5 className="explorer-section-title" id="explorer-parameters-title">
                        Parameters
                    </h5>
                    <ul className="explorer-parameter-list">
                        {parameters.map((parameter) => (
                            <li
                                key={`${parameter.location}.${parameter.name}`}
                                className="explorer-parameter"
                                data-testid="explorer-parameter"
                            >
                                <span className="explorer-parameter-head">
                                    <span className="explorer-parameter-name">{parameter.name}</span>
                                    <span className="explorer-parameter-type">{parameter.type}</span>
                                    <span className="explorer-parameter-in">{parameter.location}</span>
                                    {parameter.required && <span className="explorer-required">Required</span>}
                                </span>
                                {parameter.description !== '' && (
                                    <span className="explorer-parameter-description">{parameter.description}</span>
                                )}
                            </li>
                        ))}
                    </ul>
                </section>
            )}

            {body !== null && <RequestBodySection body={body} fn={fn} />}

            {responses.length > 0 && (
                <ExplorerResponses key={operation.key} responses={responses} fn={fn} pending={pending} />
            )}

            {pager.index < 0 ? (
                <div className="explorer-pager" data-testid="explorer-pager">
                    <span className="explorer-position" data-testid="explorer-position">
                        Outside the current filter
                    </span>
                    {pager.filtering && (
                        <button
                            type="button"
                            className="explorer-clear"
                            data-testid="explorer-clear-filters-detail"
                            onClick={onClearFilters}
                        >
                            Clear filters
                        </button>
                    )}
                </div>
            ) : (
                <div className="explorer-pager" data-testid="explorer-pager">
                    <button
                        type="button"
                        className="explorer-pager-button"
                        data-testid="explorer-prev"
                        disabled={pager.previous === null}
                        onClick={() => pager.previous !== null && onSelect(pager.previous)}
                    >
                        <span aria-hidden="true">← </span>
                        Previous
                    </button>
                    <span className="explorer-position" data-testid="explorer-position">
                        {`${pager.index + 1} of ${pager.total}`}
                    </span>
                    <button
                        type="button"
                        className="explorer-pager-button"
                        data-testid="explorer-next"
                        disabled={pager.next === null}
                        onClick={() => pager.next !== null && onSelect(pager.next)}
                    >
                        Next
                        <span aria-hidden="true"> →</span>
                    </button>
                </div>
            )}
        </article>
    );
}
