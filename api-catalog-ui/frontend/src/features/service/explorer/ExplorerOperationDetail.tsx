/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { Fragment, useEffect, useMemo, useRef, useState } from 'react';
import type { ExplorerSystem, SwaggerFn } from './explorerSystem';
import { plain } from './explorerSystem';
import {
    authenticationAlternatives,
    authenticationLabel,
    parameterRows,
    requestBodyView,
    schemaFields,
    schemaTypeLabel,
    securityRequirements,
    stringList,
} from './explorerDetail';
import type { BodyContent, RequestBodyView, SecuritySchemeMap } from './explorerDetail';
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
    pager: ExplorerPager;
    onSelect: (operation: ExplorerOperation) => void;
    onClearFilters: () => void;
    /** Opens Swagger UI's own auth dialog (the layout opens the API details disclosure around it). */
    onOpenAuth: () => void;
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

function jsonText(value: unknown): string {
    if (typeof value === 'string') {
        return value;
    }
    try {
        return JSON.stringify(value, null, 2);
    } catch {
        return String(value);
    }
}

/** The example text of one body: the document's own example first, Swagger UI's sample otherwise. */
export function exampleTextFor(content: BodyContent, fn: SwaggerFn | undefined): string | undefined {
    if (content.example !== undefined) {
        return jsonText(content.example);
    }
    if (content.schema === null || content.schema === undefined || fn?.getSampleSchema === undefined) {
        return undefined;
    }
    const sample = fn.getSampleSchema(content.schema, content.mediaType, {
        includeReadOnly: true,
        includeWriteOnly: true,
    });
    if (sample === undefined || sample === null || sample === '') {
        return undefined;
    }
    return typeof sample === 'string' ? sample : jsonText(sample);
}

/** A path that may break after each `/`, so a long route never overflows a narrow pane. */
export function PathText({ path }: { path: string }) {
    const segments = path.split('/');
    return (
        <>
            {segments.map((segment, position) => (
                // eslint-disable-next-line react/no-array-index-key
                <Fragment key={`${position}:${segment}`}>
                    {position > 0 && <wbr />}
                    {position > 0 ? `/${segment}` : segment}
                </Fragment>
            ))}
        </>
    );
}

function BodyFields({ schema }: { schema: unknown | null }) {
    const fields = schemaFields(schema);
    if (fields.length === 0) {
        const label = schemaTypeLabel(schema);
        return <p className="explorer-field-type">{label === '' ? 'No fields.' : label}</p>;
    }
    return (
        <ul className="explorer-field-list">
            {fields.map((field) => (
                <li key={field.name} className="explorer-field" data-testid="explorer-field" data-depth={field.depth}>
                    <span className="explorer-field-name">{field.name}</span>
                    <span className="explorer-field-type">{field.type}</span>
                    {field.required && <span className="explorer-field-required">Required</span>}
                    {field.description !== '' && (
                        <span className="explorer-field-description">{field.description}</span>
                    )}
                </li>
            ))}
        </ul>
    );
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
 * Heading (summary, operationId or `METHOD path`) takes focus when the selection moves; then the
 * description, the route box with its copy button, the authentication requirements with the
 * "Details" button that opens Swagger UI's auth dialog, the deprecated marker, the parameters
 * stacked, the request body fields beside their example, and Previous / Next over the filtered
 * list. Swagger UI's resolved subtree supplies the operation's parameters, body and responses.
 */
export default function ExplorerOperationDetail({
    operation,
    resolved,
    system,
    pager,
    onSelect,
    onClearFilters,
    onOpenAuth,
}: ExplorerOperationDetailProps) {
    const { specSelectors, getComponent, fn } = system;
    const headingRef = useRef<HTMLHeadingElement>(null);
    const fallbackRef = useRef<HTMLInputElement>(null);
    const [copyState, setCopyState] = useState<'idle' | 'copied' | 'failed'>('idle');
    const previousKey = useRef(operation.key);

    useEffect(() => {
        if (previousKey.current !== operation.key) {
            previousKey.current = operation.key;
            if (headingRef.current !== null) {
                headingRef.current.focus();
            }
        }
    }, [operation.key]);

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
                <h4
                    className="explorer-operation-heading"
                    id="explorer-heading"
                    data-testid="explorer-operation-heading"
                    tabIndex={-1}
                    ref={headingRef}
                >
                    {operationLabel(operation)}
                </h4>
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
