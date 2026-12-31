/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { Link } from 'react-router';
import type { OverviewBuildInfo } from '../../api/overview';
import { catalogPath, loginPath } from '../../app/routes';
import { useSession } from '../auth/session';
import DiagnosticAlert from '../diagnostics/DiagnosticAlert';
import { diagnose } from '../diagnostics/diagnose';
import { useOverview } from './useOverview';
import './overview.css';

export function readinessLabel(authenticationReady: boolean | null): string {
    if (authenticationReady === null) {
        return 'Unknown';
    }
    return authenticationReady ? 'Ready' : 'Not ready';
}

function readinessClass(authenticationReady: boolean | null): string {
    if (authenticationReady === null) {
        return 'status-unknown';
    }
    return authenticationReady ? 'status-ready' : 'status-not-ready';
}

/** `0` is a real reading (discovery answered with no instance); only `null` is unknown. */
export function formatInstanceCount(count: number | null): string {
    if (count === null) {
        return 'Unknown';
    }
    return String(count);
}

export function formatBuildInfo(info: OverviewBuildInfo | null): string {
    if (info === null) {
        return 'Unknown';
    }
    if (info.version === null) {
        return info.build === null ? 'Unknown' : `Unknown version (build #${info.build})`;
    }
    return info.build === null ? info.version : `${info.version} (build #${info.build})`;
}

export function formatObservedAt(timestampMs: number): string {
    return new Date(timestampMs).toLocaleTimeString();
}

export function OverviewPage() {
    const session = useSession();
    const overview = useOverview();
    const { data } = overview;
    const authenticated = session.status === 'authenticated';

    return (
        <section className="overview apiml-page" aria-labelledby="overview-title" data-testid="overview-page">
            <div className="overview-hero">
                <h1 id="overview-title">API Catalog</h1>
                <p>Find services registered with API ML, explore endpoints, and try requests on z/OS.</p>
                <Link
                    className="overview-cta"
                    data-testid="overview-cta"
                    to={authenticated ? catalogPath() : loginPath()}
                >
                    {authenticated ? 'Open API Catalog' : 'Sign in to API Catalog'}
                </Link>
            </div>

            {data !== undefined && data.authenticationReady === false && (
                <div className="overview-notice" role="status" data-testid="overview-notice">
                    Authentication is not ready. Sign-in may fail. Check the authentication service or try again later.
                </div>
            )}

            <div className="overview-heading">
                <h2>System overview</h2>
                {data !== undefined && (
                    <div className="overview-observed">
                        <p data-testid="overview-observed">
                            Observed at{' '}
                            <time dateTime={new Date(overview.dataUpdatedAt).toISOString()}>
                                {formatObservedAt(overview.dataUpdatedAt)}
                            </time>
                        </p>
                        <button
                            type="button"
                            data-testid="overview-refresh"
                            onClick={() => {
                                overview.refetch().catch(() => {});
                            }}
                            disabled={overview.isFetching}
                        >
                            {overview.isFetching ? 'Refreshing…' : 'Refresh'}
                        </button>
                    </div>
                )}
            </div>

            {overview.isPending && (
                <p role="status" data-testid="overview-loading">
                    Loading system overview…
                </p>
            )}

            {overview.isError && (
                <DiagnosticAlert
                    diagnostic={diagnose(overview.error, {
                        subject: 'overview',
                        lead: 'The system overview is unavailable right now. You can still sign in and use the API Catalog.',
                    })}
                    testId="overview-error"
                    messageTestId="overview-error-message"
                    onRetry={() => {
                        overview.refetch().catch(() => {});
                    }}
                    retryTestId="overview-retry"
                />
            )}

            {data !== undefined && (
                <div className="overview-grid">
                    <section className="overview-panel" aria-labelledby="overview-status-heading">
                        <h2 id="overview-status-heading">Service status</h2>
                        <dl>
                            <div className="overview-row">
                                <dt>Authentication</dt>
                                <dd>
                                    <span
                                        className={`status-badge ${readinessClass(data.authenticationReady)}`}
                                        data-testid="overview-readiness"
                                    >
                                        {readinessLabel(data.authenticationReady)}
                                    </span>
                                </dd>
                            </div>
                            <div className="overview-row">
                                <dt>API ML instances</dt>
                                <dd data-testid="overview-instance-count">{formatInstanceCount(data.instanceCount)}</dd>
                            </div>
                        </dl>
                    </section>
                    <section className="overview-panel" aria-labelledby="overview-build-heading">
                        <h2 id="overview-build-heading">Build information</h2>
                        <dl>
                            <div className="overview-row">
                                <dt>API ML</dt>
                                <dd data-testid="overview-apiml-version">{formatBuildInfo(data.apiMl)}</dd>
                            </div>
                            <div className="overview-row">
                                <dt>Zowe</dt>
                                <dd data-testid="overview-zowe-version">
                                    {data.zowe === null ? 'Not available' : formatBuildInfo(data.zowe)}
                                </dd>
                            </div>
                        </dl>
                    </section>
                </div>
            )}
        </section>
    );
}
