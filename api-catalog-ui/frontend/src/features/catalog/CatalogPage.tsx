/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { useEffect, useState } from 'react';
import { Link, useLocation, useSearchParams } from 'react-router';
import Footer from '../../components/Footer/Footer';
import { servicePath } from '../../app/routes';
import { isApiError } from '../../api/errors';
import { customUIStyle } from '../../utils/utilFunctions';
import { useSession } from '../auth/session';
import CatalogActions from './CatalogActions';
import { useContainers } from './catalogQueries';
import { rememberCatalogSearch } from './catalogMemory';
import DiagnosticAlert from '../diagnostics/DiagnosticAlert';
import { diagnose } from '../diagnostics/diagnose';
import {
    buildCatalogRows,
    catalogFilterParams,
    countCatalogServices,
    EMPTY_FILTERS,
    hasActiveFilters,
    parseCatalogFilters,
    ssoLabel,
} from './catalogFilters';
import type { CatalogFilters, CatalogStatusKey } from './catalogFilters';
import './catalog.css';

function displayName(title: string, fallback: string): string {
    return title !== '' ? title : fallback;
}

/** The status stays readable as text; the class only adds the coloured marker next to it. */
function statusClass(key: CatalogStatusKey): string {
    return `catalog-status catalog-status-${key.toLowerCase()}`;
}

/**
 * `/#/catalog` — the service list (brief §2 milestone 3, §5 "Discovery").
 *
 * The list is owned by TanStack Query (one owner per feature, brief §2); the filters live in the
 * URL (`?q=&status=&sso=`) so a filtered list is shareable and restored on return. Every state is
 * distinguishable: first load, background refresh, empty registry, no match and failure.
 */
export default function CatalogPage() {
    const session = useSession();
    const location = useLocation();
    const [searchParams, setSearchParams] = useSearchParams();
    const filters = parseCatalogFilters(searchParams);
    const [searchText, setSearchText] = useState(filters.q);
    const containers = useContainers({ generation: session.generation });

    useEffect(() => {
        setSearchText(filters.q);
    }, [filters.q]);

    useEffect(() => {
        rememberCatalogSearch(location.search);
    }, [location.search]);

    const expired = isApiError(containers.error) && containers.error.status === 401;
    useEffect(() => {
        if (expired) {
            session.markSessionExpired();
        }
    }, [expired, session]);

    const firstContainer = containers.data?.[0];
    const customStyle = firstContainer?.customStyleConfig;
    useEffect(() => {
        if (customStyle) {
            customUIStyle(customStyle).catch(() => {});
        }
    }, [customStyle]);

    const applyFilters = (next: CatalogFilters) => {
        setSearchParams(catalogFilterParams(next), { replace: true });
    };

    const { data } = containers;
    const total = data === undefined ? 0 : countCatalogServices(data);
    const rows = data === undefined ? [] : buildCatalogRows(data, filters);
    const activeFilters = hasActiveFilters(filters);
    const emptyRegistry = data !== undefined && total === 0;
    const refreshing = containers.isFetching && !containers.isPending;

    return (
        <div className="main-content dashboard-content catalog-page apiml-page">
            <div className="catalog-header">
                <h1 className="catalog-heading">API Catalog</h1>
                <div className="catalog-summary">
                    {data !== undefined && !emptyRegistry && (
                        <p className="catalog-count" aria-live="polite" data-testid="catalog-count">
                            {`${rows.length} of ${total} services`}
                        </p>
                    )}
                    {refreshing && (
                        <p className="catalog-refreshing" data-testid="catalog-refreshing">
                            Refreshing the service list…
                        </p>
                    )}
                </div>
                <CatalogActions />
            </div>

            <div className="catalog-panel">
                <section className="catalog-filters" aria-label="Service filters">
                    <div className="catalog-field catalog-field-search">
                        <label htmlFor="catalog-search">Search services</label>
                        <input
                            id="catalog-search"
                            type="search"
                            placeholder="Search by service name or ID"
                            value={searchText}
                            onChange={(event) => {
                                const { value } = event.target;
                                setSearchText(value);
                                applyFilters({ ...filters, q: value });
                            }}
                        />
                    </div>
                    <div className="catalog-field catalog-field-status">
                        <label htmlFor="catalog-status">Service status</label>
                        <select
                            id="catalog-status"
                            value={filters.status}
                            onChange={(event) => {
                                applyFilters({ ...filters, status: event.target.value as CatalogFilters['status'] });
                            }}
                        >
                            <option value="">All statuses</option>
                            <option value="UP">Running</option>
                            <option value="DOWN">Unavailable</option>
                            <option value="UNKNOWN">Unknown</option>
                        </select>
                    </div>
                    <div className="catalog-field catalog-field-checkbox">
                        <input
                            id="catalog-sso"
                            type="checkbox"
                            checked={filters.sso}
                            onChange={(event) => {
                                applyFilters({ ...filters, sso: event.target.checked });
                            }}
                        />
                        <label htmlFor="catalog-sso">SSO only</label>
                    </div>
                    {activeFilters && (
                        <button
                            type="button"
                            id="clear-filters"
                            className="catalog-clear"
                            onClick={() => {
                                setSearchText('');
                                applyFilters(EMPTY_FILTERS);
                            }}
                        >
                            Clear filters
                        </button>
                    )}
                </section>

                {containers.isPending && (
                    <p role="status" className="catalog-status-message" data-testid="catalog-loading">
                        Loading the service list…
                    </p>
                )}

                {containers.isError && (
                    <DiagnosticAlert
                        diagnostic={diagnose(containers.error, {
                            subject: 'catalog',
                            lead: 'The service list could not be retrieved.',
                        })}
                        testId="catalog-error"
                        messageTestId="catalog-error-message"
                        onRetry={() => {
                            containers.refetch().catch(() => {});
                        }}
                        retryTestId="catalog-retry"
                    />
                )}

                {data !== undefined && emptyRegistry && (
                    <section className="catalog-empty" data-testid="catalog-empty">
                        <h2>No services are registered yet</h2>
                        <p>Services appear here once they are registered with API discovery.</p>
                    </section>
                )}

                {data !== undefined && !emptyRegistry && rows.length === 0 && (
                    <p className="catalog-no-match" data-testid="catalog-no-match">
                        No services match these filters.
                    </p>
                )}

                {data !== undefined && !emptyRegistry && rows.length > 0 && (
                    <table className="catalog-table" data-testid="catalog-table">
                        <caption>Registered services</caption>
                        <thead>
                            <tr>
                                <th scope="col" className="catalog-col-service">
                                    Service
                                </th>
                                <th scope="col" className="catalog-col-id">
                                    Service ID
                                </th>
                                <th scope="col" className="catalog-col-group">
                                    Group
                                </th>
                                <th scope="col" className="catalog-col-status">
                                    Status
                                </th>
                                <th scope="col" className="catalog-col-sso">
                                    SSO
                                </th>
                            </tr>
                        </thead>
                        <tbody>
                            {rows.map((row) => (
                                <tr key={row.service.serviceId} data-testid="service-row">
                                    <th scope="row" className="catalog-service-cell catalog-col-service">
                                        <Link className="catalog-service-link" to={servicePath(row.service.serviceId)}>
                                            {displayName(row.service.title, row.service.serviceId)}
                                        </Link>
                                    </th>
                                    <td className="catalog-service-id catalog-col-id" data-testid="service-row-id">
                                        {row.service.serviceId}
                                    </td>
                                    <td className="catalog-tile-title catalog-col-group" data-testid="service-group">
                                        {row.container.title !== '' ? row.container.title : '—'}
                                    </td>
                                    <td
                                        className={`catalog-col-status ${statusClass(row.statusKey)}`}
                                        data-testid="service-status"
                                    >
                                        {row.statusLabel}
                                    </td>
                                    <td className="catalog-col-sso" data-testid="service-sso">
                                        {ssoLabel(row.service)}
                                    </td>
                                </tr>
                            ))}
                        </tbody>
                    </table>
                )}
            </div>

            {data !== undefined && (
                <div id="dashboardFooter">
                    <Footer />
                </div>
            )}
        </div>
    );
}
