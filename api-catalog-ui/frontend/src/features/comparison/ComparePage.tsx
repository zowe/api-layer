/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { useEffect, useMemo } from 'react';
import { Link, useLocation, useNavigate, useParams, useSearchParams } from 'react-router';
import Footer from '../../components/Footer/Footer';
import { comparePath, servicePath } from '../../app/routes';
import { navigateQuietly } from '../../app/navigation';
import { isApiError } from '../../api/errors';
import { useSession } from '../auth/session';
import { useServiceDetails } from '../catalog/catalogQueries';
import { defaultVersionKey, resolveCompareSelection } from '../service/apiVersions';
import { useApiDiff } from '../service/documentQueries';
import DiagnosticAlert from '../diagnostics/DiagnosticAlert';
import { diagnose } from '../diagnostics/diagnose';
import ServiceVersionDiff from './ServiceVersionDiff';
import './comparison.css';

export interface CompareRouteState {
    /** `?version=` value the service page had before opening the comparison, or null for none. */
    returnVersion?: string | null;
}

function displayName(title: string, serviceId: string): string {
    return title !== '' ? title : serviceId;
}

/**
 * `/#/service/{serviceId}/compare?from=…&to=…` — API version comparison (brief §3 URL contract,
 * §4 "Comparison query", §5 "Versions").
 *
 * The ordered pair lives in the URL and is validated there: unknown values resolve to the default
 * pair, two equal selections explain the problem without requesting a comparison, and Reverse
 * swaps the pair. The diff is owned by one TanStack Query keyed by the pair, so a response for an
 * older selection stays under its own key and can never overwrite a newer selection. Closing the
 * page returns to the service details with the selection that was active before the comparison.
 */
export default function ComparePage() {
    const params = useParams<{ serviceId: string }>();
    const serviceId = params.serviceId ?? '';
    const session = useSession();
    const navigate = useNavigate();
    const location = useLocation();
    const [searchParams] = useSearchParams();
    const details = useServiceDetails(serviceId, { generation: session.generation });
    const service = details.data;
    const fromParam = searchParams.get('from');
    const toParam = searchParams.get('to');
    const selection = useMemo(
        () => (service === undefined ? null : resolveCompareSelection(service, fromParam, toParam)),
        [service, fromParam, toParam]
    );
    const fromKey = selection?.pair?.from ?? null;
    const toKey = selection?.pair?.to ?? null;
    const diff = useApiDiff(serviceId, fromKey, toKey, { generation: session.generation });

    const expired =
        (isApiError(details.error) && details.error.status === 401) ||
        (isApiError(diff.error) && diff.error.status === 401);
    useEffect(() => {
        if (expired) {
            session.markSessionExpired();
        }
    }, [expired, session]);

    useEffect(() => {
        if (selection !== null && selection.pair !== null && selection.shouldNormalize) {
            navigateQuietly(navigate, comparePath(serviceId, selection.pair), { replace: true });
        }
    }, [selection, serviceId, navigate]);

    const updatePair = (nextFrom: string, nextTo: string) => {
        navigateQuietly(navigate, comparePath(serviceId, { from: nextFrom, to: nextTo }), { replace: true });
    };

    const state = location.state as CompareRouteState | null;
    const hasReturnState = state !== null && typeof state === 'object' && 'returnVersion' in state;
    let closePath = servicePath(serviceId);
    if (hasReturnState) {
        const prior = state.returnVersion ?? null;
        closePath = servicePath(serviceId, prior !== null && prior !== '' ? { version: prior } : {});
    } else if (service !== undefined && selection !== null && selection.from !== null) {
        closePath =
            selection.from === defaultVersionKey(service)
                ? servicePath(serviceId)
                : servicePath(serviceId, { version: selection.from });
    }

    const notFound = isApiError(details.error) && details.error.status === 404;
    const forbidden = isApiError(details.error) && details.error.status === 403;

    const renderContent = () => {
        if (details.isPending) {
            return (
                <p role="status" className="compare-loading" data-testid="compare-service-loading">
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
                            subject: 'comparison',
                            serviceId,
                            lead: `The service "${serviceId}" is not registered with API discovery.`,
                        })}
                        testId="compare-service-not-found"
                        headingLevel="h1"
                        onRetry={retry}
                        retryTestId="compare-service-not-found-retry"
                    />
                );
            }
            if (forbidden) {
                return (
                    <DiagnosticAlert
                        diagnostic={diagnose(details.error, {
                            subject: 'comparison',
                            serviceId,
                            lead: 'You do not have permission to view this service.',
                        })}
                        testId="compare-service-forbidden"
                        onRetry={retry}
                        retryTestId="compare-service-forbidden-retry"
                    />
                );
            }
            return (
                <DiagnosticAlert
                    diagnostic={diagnose(details.error, {
                        subject: 'comparison',
                        serviceId,
                        lead: `Details for service "${serviceId}" could not be retrieved.`,
                    })}
                    testId="compare-service-error"
                    messageTestId="compare-service-error-message"
                    onRetry={retry}
                    retryTestId="compare-service-retry"
                />
            );
        }
        if (service === undefined || selection === null) {
            return null;
        }
        return (
            <>
                <div className="compare-header">
                    <h1 className="compare-title" data-testid="compare-title">
                        {displayName(service.title, service.serviceId)}
                    </h1>
                    <h2 className="compare-heading">Compare API versions</h2>
                </div>
                {selection.status === 'none' || selection.status === 'single' ? (
                    <p className="compare-unavailable" data-testid="compare-unavailable">
                        This service provides fewer than two API versions, so there is nothing to compare.
                    </p>
                ) : (
                    <div className="api-diff-container" data-testid="compare-container">
                        <div className="api-diff-form">
                            <div className="compare-field">
                                <label htmlFor="compare-from">From version</label>
                                <select
                                    id="compare-from"
                                    data-testid="compare-from"
                                    value={selection.from ?? ''}
                                    onChange={(event) => updatePair(event.target.value, selection.to ?? '')}
                                >
                                    {selection.versions.map((version) => (
                                        <option key={version} value={version}>
                                            {version}
                                        </option>
                                    ))}
                                </select>
                            </div>
                            <span className="compare-with" data-testid="label-with">
                                with
                            </span>
                            <div className="compare-field">
                                <label htmlFor="compare-to">To version</label>
                                <select
                                    id="compare-to"
                                    data-testid="compare-to"
                                    value={selection.to ?? ''}
                                    onChange={(event) => updatePair(selection.from ?? '', event.target.value)}
                                >
                                    {selection.versions.map((version) => (
                                        <option key={version} value={version}>
                                            {version}
                                        </option>
                                    ))}
                                </select>
                            </div>
                            <button
                                type="button"
                                className="compare-reverse"
                                data-testid="compare-reverse"
                                disabled={selection.status !== 'ready'}
                                onClick={() => {
                                    if (selection.from !== null && selection.to !== null) {
                                        updatePair(selection.to, selection.from);
                                    }
                                }}
                            >
                                Reverse
                            </button>
                        </div>
                        {selection.status === 'same' && (
                            <p role="alert" className="compare-validation" data-testid="compare-validation">
                                Select two different API versions to compare.
                            </p>
                        )}
                        {selection.status === 'ready' && diff.isPending && (
                            <p role="status" className="compare-loading" data-testid="compare-loading">
                                Loading comparison…
                            </p>
                        )}
                        {selection.status === 'ready' && diff.isError && (
                            <DiagnosticAlert
                                diagnostic={diagnose(diff.error, {
                                    subject: 'comparison',
                                    serviceId,
                                    lead: 'The comparison could not be retrieved.',
                                })}
                                testId="compare-error"
                                messageTestId="compare-error-message"
                                onRetry={() => {
                                    diff.refetch().catch(() => {});
                                }}
                                retryTestId="compare-retry"
                            />
                        )}
                        {selection.status === 'ready' && diff.isSuccess && diff.data !== undefined && (
                            <ServiceVersionDiff html={diff.data} />
                        )}
                    </div>
                )}
            </>
        );
    };

    return (
        <div className="compare-page apiml-page">
            <Link id="go-back-button" data-testid="compare-close" className="apiml-back-link" to={closePath}>
                <span aria-hidden="true">← </span>
                Back to service
            </Link>
            {renderContent()}
            {service !== undefined && (
                <div id="detailFooter">
                    <Footer />
                </div>
            )}
        </div>
    );
}
