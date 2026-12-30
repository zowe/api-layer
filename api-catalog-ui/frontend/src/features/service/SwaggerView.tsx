/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { createElement, useEffect, useMemo, useRef } from 'react';
import type { ComponentType, MutableRefObject } from 'react';
import SwaggerUi from 'swagger-ui-react';
import type { CatalogContainer, CatalogService } from '../../api/catalog';
import { isApiError } from '../../api/errors';
import { AdvancedFilterPlugin } from '../../utils/filterApis';
import { CustomizedSnippedGenerator } from '../../utils/generateSnippets';
import InstanceInfo from './InstanceInfo';
import { useApiDocument } from './documentQueries';
import { codeSnippetsFor, transformSwaggerToCurrentHost, updateCsrfHeader } from './swaggerTransforms';
import DiagnosticAlert from '../diagnostics/DiagnosticAlert';
import { diagnose, diagnoseInvalidDocument } from '../diagnostics/diagnose';

export interface SwaggerViewProps {
    service: CatalogService;
    tiles: CatalogContainer[];
    /** Effective API key of the service, or null when the service exposes no versions. */
    apiKey: string | null;
    /** Key for the document request; null asks the service's default document endpoint. */
    documentKey: string | null;
    /** Session generation; isolates one account's documents from the next account's. */
    generation: number;
    /** Called when the document request is refused with 401, so the Catalog session can expire. */
    onUnauthorized?: () => void;
}

interface SwaggerRenderContext {
    service: CatalogService;
    tiles: CatalogContainer[];
    apiKey: string | null;
}

/**
 * Swagger UI plugin that shows the instance and API ID above the operations. The plugin object is
 * created once by Swagger UI's system, so the values are read from the latest render through a ref.
 */
function createInstanceInfoPlugin(contextRef: MutableRefObject<SwaggerRenderContext>): Record<string, unknown> {
    return {
        statePlugins: {
            spec: {
                wrapSelectors: {
                    allowTryItOutFor: () => () => true,
                },
            },
        },
        wrapComponents: {
            operations: (Original: ComponentType<Record<string, unknown>>) =>
                function OperationsWithInstanceInfo(props: Record<string, unknown>) {
                    const { service, tiles, apiKey } = contextRef.current;
                    return createElement(
                        'div',
                        null,
                        createElement(InstanceInfo, { service, tiles, selectedVersion: apiKey }),
                        createElement(Original, props)
                    );
                },
        },
    };
}

function setFilterBarStyle(): void {
    const filterInput = document.getElementsByClassName('operation-filter-input');
    if (filterInput.length > 0) {
        const input = filterInput.item(0);
        if (input instanceof HTMLInputElement) {
            input.placeholder = 'Search in endpoints...';
        }
    }
}

/** A Swagger UI spec must at least declare `openapi` (3.x) or `swagger` (2.0). */
function isOpenApiDocument(value: unknown): boolean {
    if (typeof value !== 'object' || value === null || Array.isArray(value)) {
        return false;
    }
    const record = value as Record<string, unknown>;
    return typeof record.openapi === 'string' || typeof record.swagger === 'string';
}

/**
 * Lazy-loaded Swagger UI for the selected API document. One fetch owner per document: the
 * TanStack Query document query requests `/apidoc/{serviceId}` (default) or
 * `/apidoc/{serviceId}/{apiKey}` and the result is handed to Swagger UI as a spec, so Swagger UI
 * never downloads a document of its own. Try it out calls the service endpoint directly and does
 * not pass through the Catalog session; its 401 responses therefore never expire the session.
 */
export default function SwaggerView({
    service,
    tiles,
    apiKey,
    documentKey,
    generation,
    onUnauthorized,
}: SwaggerViewProps) {
    const documentQuery = useApiDocument(service.serviceId, documentKey, { generation });
    const unauthorized = isApiError(documentQuery.error) && documentQuery.error.status === 401;

    useEffect(() => {
        if (unauthorized) {
            onUnauthorized?.();
        }
    }, [unauthorized, onUnauthorized]);

    const contextRef = useRef<SwaggerRenderContext>({ service, tiles, apiKey });
    contextRef.current = { service, tiles, apiKey };

    const specData = documentQuery.data;
    const { basePath } = service;
    const spec = useMemo(
        () => (specData === undefined ? undefined : transformSwaggerToCurrentHost(specData, { basePath })),
        [specData, basePath]
    );

    useEffect(() => {
        if (spec !== undefined) {
            setFilterBarStyle();
        }
    }, [spec]);

    if (documentQuery.isPending) {
        return (
            <p role="status" className="swagger-loading" data-testid="swagger-loading">
                Loading API documentation…
            </p>
        );
    }

    if (documentQuery.isError || spec === undefined || !isOpenApiDocument(specData)) {
        const diagnostic = documentQuery.isError
            ? diagnose(documentQuery.error, {
                  subject: 'document',
                  serviceId: service.serviceId,
                  apiKey,
                  lead: service.apiDocErrorMessage ?? undefined,
              })
            : diagnoseInvalidDocument(service.serviceId, apiKey);
        return (
            <DiagnosticAlert
                diagnostic={diagnostic}
                testId="swagger-error"
                messageTestId="swagger-error-message"
                onRetry={() => {
                    documentQuery.refetch().catch(() => {});
                }}
                retryTestId="swagger-retry"
            />
        );
    }

    const swaggerProps = {
        dom_id: '#swaggerContainer',
        spec,
        presets: [SwaggerUi.presets.apis],
        requestInterceptor: updateCsrfHeader,
        requestSnippetsEnabled: true,
        plugins: [
            createInstanceInfoPlugin(contextRef),
            AdvancedFilterPlugin,
            CustomizedSnippedGenerator(codeSnippetsFor(service, apiKey)),
        ],
        filter: true,
    };

    return (
        <div style={{ width: '100%', background: '#ffffff' }}>
            <div id="swaggerContainer" data-testid="swagger">
                <SwaggerUi key={`${service.serviceId}:${documentKey ?? 'default'}`} {...swaggerProps} />
            </div>
        </div>
    );
}
