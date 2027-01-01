/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { lazy, Suspense, useEffect } from 'react';
import { useLocation, useNavigate } from 'react-router';
import Shield from '../../components/ErrorBoundary/Shield/Shield';
import type { CatalogContainer, CatalogService } from '../../api/catalog';
import { comparePath, parseServiceRouteQuery, servicePath } from '../../app/routes';
import { navigateQuietly } from '../../app/navigation';
import { useSession } from '../auth/session';
import { graphqlUrl } from '../catalog/catalogFilters';
import { defaultComparePair, resolveApiVersion } from './apiVersions';
import './service.css';

/** Swagger UI is a large bundle; it loads only when a service page shows an OpenAPI document. */
const AsyncSwaggerView = lazy(() => import('./SwaggerView'));

/** GraphiQL is another large bundle; it loads only when a service page advertises a GraphQL URL. */
const AsyncGraphQLView = lazy(() => import('../graphql/GraphQLView'));

export interface ServiceDocsPanelProps {
    service: CatalogService;
    tiles: CatalogContainer[];
}

function SwaggerPending() {
    return (
        <p role="status" className="swagger-pending" data-testid="swagger-pending">
            Loading API documentation…
        </p>
    );
}

function GraphQLPending() {
    return (
        <p role="status" className="graphql-pending" data-testid="graphql-pending">
            Loading the GraphQL playground…
        </p>
    );
}

/**
 * Developer tools of the service page: Swagger or GraphiQL for the selected API version and the
 * link to the comparison route. The version lives in the URL (`?version=`), so a selection is
 * shareable and survives coming back from the comparison page. Version controls appear only when
 * the service offers a choice.
 */
export default function ServiceDocsPanel({ service, tiles }: ServiceDocsPanelProps) {
    const session = useSession();
    const navigate = useNavigate();
    const location = useLocation();
    const route = parseServiceRouteQuery(location.search);
    const selection = resolveApiVersion(service, route.version);
    const graphql = graphqlUrl(service);
    const comparePair = defaultComparePair(service);
    const hasVersions = selection.versions.length > 0;
    const multipleVersions = selection.versions.length > 1;
    const title = graphql === null ? 'Swagger' : 'GraphQL';

    useEffect(() => {
        if (selection.shouldNormalize) {
            navigateQuietly(navigate, servicePath(service.serviceId, { op: route.op ?? undefined }), {
                replace: true,
            });
        }
    }, [selection.shouldNormalize, service.serviceId, route.op, navigate]);

    const selectVersion = (nextKey: string) => {
        const nextPath = servicePath(service.serviceId, nextKey === selection.defaultKey ? {} : { version: nextKey });
        navigateQuietly(navigate, nextPath, { replace: true });
    };

    // The selected operation lives in the URL (`?op=`, E4): selecting pushes a history entry, so
    // Back returns to the previous operation; Back to the list replaces the entry.
    const changeOperation = (key: string | null, options?: { replace?: boolean }) => {
        const version = selection.explicit ? (selection.key ?? undefined) : undefined;
        const nextPath = servicePath(service.serviceId, { version, op: key ?? undefined });
        navigateQuietly(navigate, nextPath, options?.replace === true ? { replace: true } : undefined);
    };

    const openCompare = () => {
        if (comparePair === null) {
            return;
        }
        navigateQuietly(navigate, comparePath(service.serviceId, comparePair), {
            state: { returnVersion: selection.explicit ? selection.key : null },
        });
    };

    return (
        <Shield title="The API documentation was retrieved but could not be displayed.">
            <div className="serviceTab service-docs">
                <div className="service-docs-header">
                    <h2 id="swagger-label" className="service-docs-heading">
                        {title}
                    </h2>
                    {graphql === null && (
                        <div className="service-docs-toolbar">
                            {hasVersions && multipleVersions && (
                                <label id="version-label" className="version-label" htmlFor="version-menu">
                                    Service ID and Version:
                                </label>
                            )}
                            {hasVersions && !multipleVersions && (
                                <>
                                    <span id="version-label" className="version-label">
                                        Service ID and Version:
                                    </span>
                                    <span className="version-text" data-testid="single-api-version">
                                        {selection.key ?? ''}
                                    </span>
                                </>
                            )}
                            {multipleVersions && (
                                <select
                                    id="version-menu"
                                    data-testid="version-menu"
                                    className="version-select"
                                    value={selection.key ?? ''}
                                    onChange={(event) => selectVersion(event.target.value)}
                                >
                                    {selection.versions.map((version) => (
                                        <option key={version} value={version}>
                                            {version}
                                        </option>
                                    ))}
                                </select>
                            )}
                            {multipleVersions && (
                                <button
                                    type="button"
                                    id="compare-button"
                                    data-testid="diff-button"
                                    className="compare-button"
                                    onClick={openCompare}
                                >
                                    <span className="version-text">Compare API Versions</span>
                                </button>
                            )}
                        </div>
                    )}
                </div>
                {graphql === null && (
                    <>
                        <p className="service-docs-credentials-note" data-testid="swagger-credentials-note">
                            Try it out sends requests to the service endpoint with the credentials you authorize here.
                            Those credentials are separate from your API Catalog session, so a 401 from Try it out does
                            not sign you out of the Catalog.
                        </p>
                        <Suspense fallback={<SwaggerPending />}>
                            <AsyncSwaggerView
                                service={service}
                                tiles={tiles}
                                apiKey={selection.key}
                                documentKey={selection.documentKey}
                                generation={session.generation}
                                onUnauthorized={session.markSessionExpired}
                                operationKey={route.op}
                                onOperationChange={changeOperation}
                            />
                        </Suspense>
                    </>
                )}
                {graphql !== null && (
                    <Suspense fallback={<GraphQLPending />}>
                        <AsyncGraphQLView graphqlUrl={graphql} />
                    </Suspense>
                )}
            </div>
        </Shield>
    );
}
