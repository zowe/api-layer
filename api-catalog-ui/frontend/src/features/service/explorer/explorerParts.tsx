/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { Fragment } from 'react';
import type { SwaggerFn } from './explorerSystem';
import { schemaFields, schemaTypeLabel } from './explorerDetail';
import type { BodyContent } from './explorerDetail';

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

export function BodyFields({ schema }: { schema: unknown | null }) {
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
