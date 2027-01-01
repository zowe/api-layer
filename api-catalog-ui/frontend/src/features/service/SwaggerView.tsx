/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { useCallback, useEffect, useMemo, useState } from 'react';
import SwaggerUi from 'swagger-ui-react';
import type { CatalogContainer, CatalogService } from '../../api/catalog';
import { isApiError } from '../../api/errors';
import { CustomizedSnippedGenerator } from '../../utils/generateSnippets';
import { useApiDocument } from './documentQueries';
import { codeSnippetsFor, transformSwaggerToCurrentHost, updateCsrfHeader } from './swaggerTransforms';
import DiagnosticAlert from '../diagnostics/DiagnosticAlert';
import { diagnose, diagnoseInvalidDocument } from '../diagnostics/diagnose';
import { ExplorerPlugin } from './explorer/ExplorerPlugin';
import { ExplorerViewContext } from './explorer/ExplorerViewContext';
import type { ExplorerViewContextValue } from './explorer/ExplorerViewContext';
import { documentFormat } from './explorer/explorerOperations';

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
    /** Selected operation key (`?op=`) when the page keeps the selection in the URL. */
    operationKey?: string | null;
    /** Called with the chosen operation key; null returns to the list (narrow layout Back). */
    onOperationChange?: (key: string | null, options?: { replace?: boolean }) => void;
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
 *
 * The OpenAPI Explorer layout (F15) replaces Swagger UI's default layout: the `ExplorerPlugin`
 * registers it, and the layout reads the service view from `ExplorerViewContext`, so the page
 * around Swagger UI stays the only owner of the service, the tiles and the selected operation.
 */
export default function SwaggerView({
    service,
    tiles,
    apiKey,
    documentKey,
    generation,
    onUnauthorized,
    operationKey,
    onOperationChange,
}: SwaggerViewProps) {
    const documentQuery = useApiDocument(service.serviceId, documentKey, { generation });
    const unauthorized = isApiError(documentQuery.error) && documentQuery.error.status === 401;

    useEffect(() => {
        if (unauthorized) {
            onUnauthorized?.();
        }
    }, [unauthorized, onUnauthorized]);

    const [localOperation, setLocalOperation] = useState<string | null>(null);
    const selectedOperation = operationKey !== undefined ? operationKey : localOperation;
    const changeOperation = useCallback(
        (key: string | null, options?: { replace?: boolean }) => {
            if (onOperationChange !== undefined) {
                onOperationChange(key, options);
                return;
            }
            setLocalOperation(key);
        },
        [onOperationChange]
    );

    const specData = documentQuery.data;
    const { basePath } = service;
    const spec = useMemo(
        () => (specData === undefined ? undefined : transformSwaggerToCurrentHost(specData, { basePath })),
        [specData, basePath]
    );
    const format = documentFormat(specData);
    const explorerView = useMemo<ExplorerViewContextValue>(
        () => ({
            service,
            tiles,
            apiKey,
            format,
            operationKey: selectedOperation,
            onOperationChange: changeOperation,
        }),
        [service, tiles, apiKey, format, selectedOperation, changeOperation]
    );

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
        layout: 'ExplorerLayout',
        docExpansion: 'full',
        presets: [SwaggerUi.presets.apis],
        requestInterceptor: updateCsrfHeader,
        requestSnippetsEnabled: true,
        plugins: [ExplorerPlugin, CustomizedSnippedGenerator(codeSnippetsFor(service, apiKey))],
    };

    return (
        <ExplorerViewContext.Provider value={explorerView}>
            <div style={{ width: '100%', background: '#ffffff' }}>
                <div id="swaggerContainer" data-testid="swagger">
                    <SwaggerUi key={`${service.serviceId}:${documentKey ?? 'default'}`} {...swaggerProps} />
                </div>
            </div>
        </ExplorerViewContext.Provider>
    );
}
