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
import type { SwaggerFn } from './explorerSystem';
import { defaultStatus } from './explorerDetail';
import type { ResponseView } from './explorerDetail';
import { BodyFields, exampleTextFor } from './explorerParts';

interface ExplorerResponsesProps {
    responses: ResponseView[];
    fn: SwaggerFn | undefined;
    /** True while Swagger UI has not resolved the operation yet: only status codes and descriptions. */
    pending?: boolean;
}

/**
 * Responses of the selected operation (E5) for both document shapes: Swagger 2 responses carry a
 * `schema` and take their media type from `produces`, OpenAPI 3 responses carry `content` with one
 * schema per media type. The status codes are a button group (`aria-pressed`, `data-status`) with
 * the first 2xx response preselected; the body shows the description, the media type, and an
 * Example / Schema switch only when the document yields both. A response without a schema and
 * example says so.
 */
export default function ExplorerResponses({ responses, fn, pending = false }: ExplorerResponsesProps) {
    const [status, setStatus] = useState('');
    const [mediaType, setMediaType] = useState('');
    const [view, setView] = useState<'' | 'example' | 'schema'>('');
    const active =
        responses.find((response) => response.status === status) ??
        responses.find((response) => response.status === defaultStatus(responses)) ??
        responses[0];
    if (active === undefined) {
        return null;
    }
    const body = active.bodies.find((entry) => entry.mediaType === mediaType) ?? active.bodies[0];
    const example = body === undefined ? undefined : exampleTextFor(body, fn);
    const hasSchema = body !== undefined && body.schema !== null && body.schema !== undefined;
    const canSwitch = example !== undefined && hasSchema;
    const autoView = example !== undefined ? 'example' : 'schema';
    const shownView = view === '' ? autoView : view;

    const renderBody = () => {
        if (pending) {
            return null;
        }
        if (body === undefined) {
            return (
                <p className="explorer-text" data-testid="explorer-response-empty">
                    No response body.
                </p>
            );
        }
        return (
            <>
                <div className="explorer-response-media">
                    {active.bodies.length > 1 ? (
                        <select
                            className="explorer-media-type"
                            data-testid="explorer-response-media-type-select"
                            aria-label="Response media type"
                            value={body.mediaType}
                            onChange={(event) => {
                                setMediaType(event.target.value);
                                setView('');
                            }}
                        >
                            {active.bodies.map((entry) => (
                                <option key={entry.mediaType} value={entry.mediaType}>
                                    {entry.mediaType}
                                </option>
                            ))}
                        </select>
                    ) : (
                        <span className="explorer-response-media-type" data-testid="explorer-response-media-type">
                            {body.mediaType}
                        </span>
                    )}
                    {canSwitch && (
                        <div className="explorer-switch" role="group" aria-label="Response body view">
                            <button
                                type="button"
                                className="explorer-switch-button"
                                data-testid="explorer-response-example"
                                aria-pressed={shownView === 'example'}
                                onClick={() => setView('example')}
                            >
                                Example
                            </button>
                            <button
                                type="button"
                                className="explorer-switch-button"
                                data-testid="explorer-response-schema"
                                aria-pressed={shownView === 'schema'}
                                onClick={() => setView('schema')}
                            >
                                Schema
                            </button>
                        </div>
                    )}
                </div>
                {shownView === 'example' && example !== undefined ? (
                    <pre className="explorer-code" data-testid="explorer-response-example-body">
                        <code>{example}</code>
                    </pre>
                ) : (
                    <div className="explorer-split-pane" data-testid="explorer-response-schema-body">
                        <BodyFields schema={body.schema} />
                    </div>
                )}
            </>
        );
    };

    return (
        <section
            className="explorer-section"
            data-testid="explorer-responses"
            aria-labelledby="explorer-responses-title"
        >
            <div className="explorer-section-head">
                <h5 className="explorer-section-title" id="explorer-responses-title">
                    Responses
                </h5>
                <div className="explorer-status-group" role="group" aria-label="Response status">
                    {responses.map((response) => (
                        <button
                            key={response.status}
                            type="button"
                            className="explorer-status"
                            data-testid="explorer-status"
                            data-status={response.status}
                            aria-pressed={response.status === active.status}
                            onClick={() => {
                                setStatus(response.status);
                                setMediaType('');
                                setView('');
                            }}
                        >
                            {response.status}
                        </button>
                    ))}
                </div>
            </div>
            <div className="explorer-response" data-testid="explorer-response" data-status={active.status}>
                {active.description !== '' && <p className="explorer-response-description">{active.description}</p>}
                {renderBody()}
            </div>
        </section>
    );
}
