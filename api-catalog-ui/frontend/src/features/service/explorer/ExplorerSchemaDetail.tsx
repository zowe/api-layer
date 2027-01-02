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
import type { ExplorerSystem } from './explorerSystem';
import { plain } from './explorerSystem';
import { BodyFields } from './explorerParts';
import { operationLabel } from './explorerOperations';
import type { ExplorerOperation } from './explorerOperations';

interface ExplorerSchemaDetailProps {
    name: string;
    /** The schema as Swagger UI's spec store holds it (Immutable map), or a plain object. */
    schema: unknown;
    /** Path of the schema in the document (`components.schemas.X` or `definitions.X`). */
    specPath: string[];
    system: ExplorerSystem;
    /** Operations whose request body or responses reference the schema (E7). */
    usedBy: ExplorerOperation[];
    onSelect: (operation: ExplorerOperation) => void;
}

function isImmutableMap(value: unknown): boolean {
    return value !== null && value !== undefined && typeof (value as { get?: unknown }).get === 'function';
}

/**
 * Schema view of the Schemas tab (E7): the schema name, Swagger UI's own model component expanded
 * (`getComponent('Model')`, so nested objects, required markers and `$ref`s render the way Swagger
 * UI renders them), and the operations whose request body or responses reference the schema.
 * Selecting one of those operations opens it on the Operations tab.
 */
export default function ExplorerSchemaDetail({
    name,
    schema,
    specPath,
    system,
    usedBy,
    onSelect,
}: ExplorerSchemaDetailProps) {
    const { getComponent, Im, specSelectors } = system;
    const headingRef = useRef<HTMLHeadingElement>(null);
    const previousName = useRef(name);

    useEffect(() => {
        if (previousName.current !== name) {
            previousName.current = name;
            if (headingRef.current !== null) {
                headingRef.current.focus();
            }
        }
    }, [name]);

    const Model = typeof getComponent === 'function' ? getComponent('Model', true) : null;
    const modelName = isImmutableMap(schema) ? 'explorer-model' : 'explorer-model-plain';
    const canRenderModel = Model !== null && isImmutableMap(schema) && Im?.List !== undefined;
    const pathList = canRenderModel ? (Im?.List as (values: unknown[]) => unknown)(specPath) : undefined;

    return (
        <article className="explorer-op" data-testid="explorer-schema-detail" aria-labelledby="explorer-schema-heading">
            <header className="explorer-op-head">
                <h4
                    className="explorer-operation-heading"
                    id="explorer-schema-heading"
                    data-testid="explorer-schema-heading"
                    tabIndex={-1}
                    ref={headingRef}
                >
                    {name}
                </h4>
            </header>
            <section className="explorer-section" aria-labelledby="explorer-schema-model-title">
                <h5 className="explorer-section-title" id="explorer-schema-model-title">
                    Schema
                </h5>
                <div className="explorer-model" data-testid="explorer-schema-model" data-model-name={modelName}>
                    {canRenderModel && Model !== null && pathList !== undefined ? (
                        <Model
                            schema={schema}
                            name={name}
                            specPath={pathList}
                            expandDepth={3}
                            depth={1}
                            specSelectors={specSelectors}
                        />
                    ) : (
                        <BodyFields schema={plain(schema)} />
                    )}
                </div>
            </section>
            <section
                className="explorer-section"
                data-testid="explorer-schema-used-by-section"
                aria-labelledby="explorer-schema-used-by-title"
            >
                <h5 className="explorer-section-title" id="explorer-schema-used-by-title">
                    Used by
                </h5>
                {usedBy.length === 0 ? (
                    <p className="explorer-text" data-testid="explorer-schema-unused">
                        No operation in this document references this schema.
                    </p>
                ) : (
                    <ul className="explorer-schema-used-by-list">
                        {usedBy.map((operation) => (
                            <li key={operation.key}>
                                <button
                                    type="button"
                                    className="explorer-operation explorer-schema-used-by"
                                    data-testid="explorer-schema-used-by"
                                    data-operation-id={operation.key}
                                    onClick={() => onSelect(operation)}
                                >
                                    <span className={`explorer-method explorer-method-${operation.method}`}>
                                        {operation.method.toUpperCase()}
                                    </span>
                                    <span className="explorer-operation-text">
                                        <span className="explorer-operation-summary">{operationLabel(operation)}</span>
                                        <code className="explorer-operation-path">{operation.path}</code>
                                    </span>
                                </button>
                            </li>
                        ))}
                    </ul>
                )}
            </section>
        </article>
    );
}
