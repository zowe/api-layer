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
import { Link, useParams } from 'react-router';
import Footer from '../../components/Footer/Footer';
import { servicePath } from '../../app/routes';
import { isApiError } from '../../api/errors';
import { customUIStyle } from '../../utils/utilFunctions';
import { useSession } from '../auth/session';
import { useContainers, useServiceDetails } from '../catalog/catalogQueries';
import { catalogReturnPath } from '../catalog/catalogMemory';
import {
    apiBasePath,
    apiIds,
    buildCatalogRows,
    documentationLinks,
    EMPTY_FILTERS,
    ssoLabel,
    statusKey,
    statusLabel,
} from '../catalog/catalogFilters';
import ServiceDocsPanel from './ServiceDocsPanel';
import DiagnosticAlert from '../diagnostics/DiagnosticAlert';
import { diagnose } from '../diagnostics/diagnose';
import './service.css';

function detailName(title: string, serviceId: string): string {
    return title !== '' ? title : serviceId;
}

/**
 * `/#/service/{serviceId}` — service details (brief §2 milestone 3, §5 "Service details").
 *
 * The service is read from the Query-owned `/services/{id}` query; the sidebar and the
 * `hideServiceInfo` visibility rule come from the catalog tiles, which stay on screen while the
 * details load. A 404 is a distinct state and its poll stops (the query treats 404 as terminal).
 */
export default function ServiceDetailsPage() {
    const params = useParams<{ serviceId: string }>();
    const serviceId = params.serviceId ?? '';
    const session = useSession();
    const [sidebarQuery, setSidebarQuery] = useState('');
    // Narrow screens fold the service list and the service facts away so the selected service and
    // its API come first; wide screens always show both (the toggles are hidden by service.css).
    const [switcherOpen, setSwitcherOpen] = useState(false);
    const [factsOpen, setFactsOpen] = useState(false);
    const switcherRef = useRef<HTMLElement>(null);
    const switcherToggleRef = useRef<HTMLButtonElement>(null);
    const switcherOpenRef = useRef(false);

    const containers = useContainers({ generation: session.generation });
    const details = useServiceDetails(serviceId, { generation: session.generation });

    const expired = [containers.error, details.error].some((error) => isApiError(error) && error.status === 401);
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

    // Choosing a service closes the open list. The chosen link is hidden with it, so focus moves to
    // the toggle; on wide screens the list is never "open" and the link keeps the focus.
    useEffect(() => {
        if (switcherOpenRef.current && switcherRef.current?.contains(document.activeElement)) {
            switcherToggleRef.current?.focus();
        }
        setSwitcherOpen(false);
    }, [serviceId]);

    useEffect(() => {
        switcherOpenRef.current = switcherOpen;
    }, [switcherOpen]);

    useEffect(() => {
        if (!switcherOpen) {
            return undefined;
        }
        // Same dismissal as the account menu of the product header: Escape or a press elsewhere.
        const handleKeyDown = (event: KeyboardEvent) => {
            if (event.key !== 'Escape') {
                return;
            }
            // Focus inside the list would be lost with it, so it goes back to the toggle.
            if (switcherRef.current?.contains(document.activeElement)) {
                switcherToggleRef.current?.focus();
            }
            setSwitcherOpen(false);
        };
        const handlePointerDown = (event: MouseEvent) => {
            if (switcherRef.current && event.target instanceof Node && !switcherRef.current.contains(event.target)) {
                setSwitcherOpen(false);
            }
        };
        document.addEventListener('keydown', handleKeyDown);
        document.addEventListener('mousedown', handlePointerDown);
        return () => {
            document.removeEventListener('keydown', handleKeyDown);
            document.removeEventListener('mousedown', handlePointerDown);
        };
    }, [switcherOpen]);

    const sidebarServices = useMemo(() => {
        const needle = sidebarQuery.trim().toLowerCase();
        return buildCatalogRows(containers.data ?? [], EMPTY_FILTERS).filter((row) => {
            if (needle === '') {
                return true;
            }
            return (
                row.service.title.toLowerCase().includes(needle) || row.service.serviceId.toLowerCase().includes(needle)
            );
        });
    }, [containers.data, sidebarQuery]);

    const hideServiceInfo =
        containers.data !== undefined && containers.data.length === 1 ? containers.data[0].hideServiceInfo : false;

    const service = details.data;
    const notFound = isApiError(details.error) && details.error.status === 404;
    const forbidden = isApiError(details.error) && details.error.status === 403;
    const backPath = catalogReturnPath();
    const homePageUrl = service?.homePageUrl ?? '';
    const docs = service === undefined ? [] : documentationLinks(service);

    const renderDetails = () => {
        if (details.isPending) {
            return (
                <p role="status" className="service-loading" data-testid="service-loading">
                    Loading service details…
                </p>
            );
        }
        if (details.isError) {
            const retry = () => {
                details.refetch().catch(() => {});
            };
            if (notFound) {
                return (
                    <DiagnosticAlert
                        diagnostic={diagnose(details.error, {
                            subject: 'service',
                            serviceId,
                            lead: `The service "${serviceId}" is not registered with API discovery.`,
                        })}
                        testId="service-not-found"
                        onRetry={retry}
                        retryTestId="service-not-found-retry"
                    >
                        <Link to={backPath}>Return to the catalog</Link>
                    </DiagnosticAlert>
                );
            }
            if (forbidden) {
                return (
                    <DiagnosticAlert
                        diagnostic={diagnose(details.error, {
                            subject: 'service',
                            serviceId,
                            lead: 'You do not have permission to view this service.',
                        })}
                        testId="service-forbidden"
                        messageTestId="service-forbidden-message"
                        onRetry={retry}
                        retryTestId="service-forbidden-retry"
                    />
                );
            }
            return (
                <DiagnosticAlert
                    diagnostic={diagnose(details.error, {
                        subject: 'service',
                        serviceId,
                        lead: `Details for service "${serviceId}" could not be retrieved.`,
                    })}
                    testId="service-error"
                    messageTestId="service-error-message"
                    onRetry={retry}
                    retryTestId="service-retry"
                />
            );
        }
        if (service === undefined) {
            return null;
        }
        return (
            <>
                <header className="service-header">
                    <h1 id="title" className="service-title" data-testid="service-title">
                        {detailName(service.title, service.serviceId)}
                    </h1>
                    <p
                        className={`service-status service-status-${statusKey(service.status).toLowerCase()}`}
                        data-testid="service-status"
                    >
                        {statusLabel(service.status)}
                    </p>
                    {homePageUrl !== '' &&
                        (service.status === 'UP' ? (
                            <a
                                className="service-homepage"
                                data-testid="service-homepage"
                                href={homePageUrl}
                                target="_blank"
                                rel="noreferrer noopener"
                            >
                                Service homepage
                            </a>
                        ) : (
                            <span
                                className="service-homepage service-homepage-disabled"
                                data-testid="service-homepage"
                                aria-disabled="true"
                                title="The service homepage is unavailable while the service is not running."
                            >
                                Service homepage
                            </span>
                        ))}
                </header>
                <p id="description" className="service-description" data-testid="service-description">
                    {service.description !== '' ? service.description : service.tileDescription}
                </p>
                {service.status !== 'UP' && (
                    <section
                        role="status"
                        className="service-unavailable"
                        data-testid="service-unavailable"
                        aria-labelledby="service-unavailable-heading"
                    >
                        <h2 id="service-unavailable-heading">Service unavailable</h2>
                        <p>
                            {`The service "${service.serviceId}" is registered but not running, so its endpoints may not respond.`}
                        </p>
                        <p>Check again later; the status refreshes with the service list.</p>
                        {!hideServiceInfo && service.baseUrl !== '' && (
                            <p data-testid="service-unavailable-instance">{`Instance: ${service.baseUrl}`}</p>
                        )}
                    </section>
                )}
                <div className={`service-facts${factsOpen ? ' is-open' : ''}`}>
                    <button
                        type="button"
                        className="service-facts-toggle"
                        aria-expanded={factsOpen}
                        aria-controls="service-facts"
                        onClick={() => setFactsOpen((open) => !open)}
                    >
                        Service details
                    </button>
                    <dl id="service-facts" className="service-meta">
                        <div className="service-meta-item">
                            <dt>Service ID</dt>
                            <dd data-testid="service-id">{service.serviceId}</dd>
                        </div>
                        <div className="service-meta-item">
                            <dt>API ID</dt>
                            <dd data-testid="api-id">{apiIds(service).join(', ') || '—'}</dd>
                        </div>
                        <div className="service-meta-item">
                            <dt>API base path</dt>
                            <dd data-testid="base-path">{apiBasePath(service)}</dd>
                        </div>
                        <div className="service-meta-item">
                            <dt>SSO</dt>
                            <dd data-testid="sso" title="All instances of this service claim SSO support">
                                {ssoLabel({ sso: service.ssoAllInstances })}
                            </dd>
                        </div>
                        <div className="service-meta-item">
                            <dt>Instance URL</dt>
                            <dd data-testid="instance-url">{hideServiceInfo ? '' : service.baseUrl}</dd>
                        </div>
                        {docs.length > 0 && (
                            <div className="service-meta-item">
                                <dt>Documentation</dt>
                                <dd data-testid="service-documentation">
                                    {docs.map((doc) => (
                                        <a
                                            key={doc.url}
                                            href={doc.url}
                                            target="_blank"
                                            rel="noreferrer noopener"
                                            className="service-doc-link"
                                        >
                                            {`Documentation for ${doc.apiId}`}
                                        </a>
                                    ))}
                                </dd>
                            </div>
                        )}
                    </dl>
                </div>
                <ServiceDocsPanel service={service} tiles={containers.data ?? []} />
            </>
        );
    };

    return (
        <div className="service-details-page apiml-page">
            <Link
                id="go-back-button"
                data-testid="go-back-button"
                className="apiml-back-link service-back-link"
                to={backPath}
            >
                <span aria-hidden="true">← </span>
                Back to catalog
            </Link>
            <div className="service-details-layout">
                <nav
                    ref={switcherRef}
                    className={`service-sidebar${switcherOpen ? ' is-open' : ''}`}
                    aria-label="Services"
                >
                    <button
                        ref={switcherToggleRef}
                        type="button"
                        className="service-sidebar-toggle"
                        aria-expanded={switcherOpen}
                        aria-controls="service-sidebar-body"
                        onClick={() => setSwitcherOpen((open) => !open)}
                    >
                        Switch service
                    </button>
                    <div id="service-sidebar-body" className="service-sidebar-body">
                        <label htmlFor="service-sidebar-search" className="service-sidebar-label">
                            Search services
                        </label>
                        <input
                            id="service-sidebar-search"
                            type="search"
                            value={sidebarQuery}
                            onChange={(event) => setSidebarQuery(event.target.value)}
                        />
                        {containers.data !== undefined &&
                            (sidebarServices.length === 0 ? (
                                <p className="service-sidebar-empty" data-testid="sidebar-no-match">
                                    No services match this search.
                                </p>
                            ) : (
                                <ul className="service-sidebar-list">
                                    {sidebarServices.map((row) => (
                                        <li key={row.service.serviceId}>
                                            <Link
                                                to={servicePath(row.service.serviceId)}
                                                aria-current={row.service.serviceId === serviceId ? 'page' : undefined}
                                            >
                                                {detailName(row.service.title, row.service.serviceId)}
                                            </Link>
                                        </li>
                                    ))}
                                </ul>
                            ))}
                    </div>
                </nav>
                <div className="main-content2 detail-content service-details-content">
                    {renderDetails()}
                    {service !== undefined && (
                        <div id="detailFooter">
                            <Footer />
                        </div>
                    )}
                </div>
            </div>
        </div>
    );
}
