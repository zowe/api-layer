/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { lazy, Suspense, useCallback, useEffect, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { Link, Navigate, Outlet, Route, Routes, useLocation, useNavigate } from 'react-router';
import { ErrorBoundary } from 'react-error-boundary';
import type { FallbackProps } from 'react-error-boundary';
import { useQueryClient } from '@tanstack/react-query';
import { ToastContainer } from 'react-toastify';
import * as log from 'loglevel';
import DiagnosticAlert from '../features/diagnostics/DiagnosticAlert';
import { diagnose, diagnoseUnknownRoute } from '../features/diagnostics/diagnose';
import { SessionProvider, useSession } from '../features/auth/session';
import { LoginRoute } from '../features/auth/LoginRoute';
import { clearDestinationAt, peekDestination } from '../features/auth/destination';
import { OverviewPage } from '../features/overview/OverviewPage';
import { useCatalogDocLink } from '../features/catalog/catalogQueries';
import { resetCatalogMemory } from '../features/catalog/catalogMemory';
import { clearPendingStaticChanges } from '../features/catalog/manageApis';
import { catalogPath, loginPath, overviewPath } from './routes';
import { navigateQuietly } from './navigation';
import { legacyEntryRedirect } from './entry';
import { documentTitle } from './routeMeta';
import { ProductHeader } from './ProductHeader';
import './app-shell.css';

const AsyncCatalogPage = lazy(() => import('../features/catalog/CatalogPage'));
const AsyncServiceDetailsPage = lazy(() => import('../features/service/ServiceDetailsPage'));
const AsyncComparePage = lazy(() => import('../features/comparison/ComparePage'));
const AsyncOnboardingPage = lazy(() => import('../features/onboarding/OnboardingPage'));

interface RouteBoundaryProps {
    name: string;
    children: ReactNode;
}

function RouteFallback({ error, resetErrorBoundary }: FallbackProps) {
    return (
        <DiagnosticAlert
            diagnostic={diagnose(error, { subject: 'route', lead: 'This page could not be loaded.' })}
            testId="route-error"
            className="route-error"
            onRetry={resetErrorBoundary}
            retryTestId="route-error-retry"
        >
            <p>
                The rest of the API Catalog is still available. Try loading this page again, or open another page from
                the header.
            </p>
            <Link to={overviewPath()} className="route-error-link">
                Go to Overview
            </Link>
        </DiagnosticAlert>
    );
}

/** Route-level error boundary: a failing screen (or a lazy chunk that failed to load) never takes down the header. */
function RouteBoundary({ name, children }: RouteBoundaryProps) {
    return (
        <ErrorBoundary
            FallbackComponent={RouteFallback}
            onError={(error: unknown) => log.error(`The ${name} page failed to render`, error)}
        >
            {children}
        </ErrorBoundary>
    );
}

function RouteLoading({ label }: { label: string }) {
    return (
        <p role="status" className="route-loading" data-testid="route-loading">
            {label}
        </p>
    );
}

interface RequireSessionProps {
    children: ReactNode;
}

/**
 * Protected routes: an anonymous or unvalidated visitor is sent to `/login`, which returns them here afterwards.
 * Reaching this route is the arrival that forgets a remembered sign-in destination: the navigation
 * that carried the visitor here really happened.
 */
function RequireSession({ children }: RequireSessionProps) {
    const session = useSession();
    const location = useLocation();
    const destination = `${location.pathname}${location.search}`;

    useEffect(() => {
        if (session.status === 'authenticated') {
            clearDestinationAt(destination);
        }
    }, [session.status, destination]);

    if (session.status === 'loading') {
        return <RouteLoading label="Checking your session…" />;
    }
    if (session.status !== 'authenticated') {
        return <Navigate to={loginPath()} replace state={{ from: destination }} />;
    }
    return children;
}

interface OverviewRouteProps {
    /** Entry target of the first location of this page load, or null when the hash route applies. */
    entryTarget: string | null;
    onEntryHandled: () => void;
}

/**
 * `/` — the public Overview, except on the legacy Catalog entry points without a hash route, where the
 * existing Catalog entry behaviour is kept (`legacyEntryRedirect`). That entry behaviour belongs to the
 * first location of a page load only: an in-app visit to `#/` (header Overview, brand, "Back to
 * Overview") is a real Overview visit even under `/apicatalog/ui/v1/`. A validated session returning
 * from an OIDC round trip is sent on to the internal destination remembered before the redirect, on the
 * legacy entry point too.
 *
 * The navigation is decided once per page load and the remembered destination is read, not removed: a
 * repeated effect (StrictMode, a re-render after the entry was handled) never falls back to the entry
 * target, and the entry itself is forgotten by the route the visitor actually arrives at
 * (`RequireSession`), so a page load that only decides to navigate leaves it for the one that lands.
 */
function OverviewRoute({ entryTarget, onEntryHandled }: OverviewRouteProps) {
    const session = useSession();
    const navigate = useNavigate();
    const handled = useRef(false);

    useEffect(() => {
        if (session.status === 'loading') {
            return;
        }
        if (handled.current) {
            if (entryTarget !== null) {
                onEntryHandled();
            }
            return;
        }
        const remembered = session.status === 'authenticated' ? peekDestination() : null;
        const next = entryTarget !== null ? (remembered ?? entryTarget) : remembered;
        if (next === null) {
            return;
        }
        handled.current = true;
        if (entryTarget !== null) {
            onEntryHandled();
        }
        navigateQuietly(navigate, next, { replace: true });
    }, [entryTarget, onEntryHandled, session.status, navigate]);

    if (entryTarget !== null) {
        return <RouteLoading label="Opening the API Catalog…" />;
    }
    if (session.status === 'loading') {
        return <RouteLoading label="Checking your session…" />;
    }
    return <OverviewPage />;
}

/** Legacy `#/dashboard` links map to the Catalog, keeping their query values, without leaving the alias in history. */
function CatalogAliasRoute() {
    const location = useLocation();
    return <Navigate to={`${catalogPath()}${location.search}`} replace />;
}

function UnknownRoute() {
    const location = useLocation();
    return (
        <DiagnosticAlert
            diagnostic={diagnoseUnknownRoute(location.pathname)}
            testId="unknown-route"
            className="not-found"
            headingLevel="h1"
        >
            <p>
                <Link to={overviewPath()}>Go to Overview</Link>
                {' · '}
                <Link to={catalogPath()}>Open API Catalog</Link>
            </p>
        </DiagnosticAlert>
    );
}

function Layout({ docLink }: { docLink: [string, string] | null }) {
    return (
        <>
            <ProductHeader docLink={docLink} />
            {/* A div with role="main" keeps the existing `.content` layout hook the Catalog Cypress selectors rely on. */}
            <div id="main-content" role="main" tabIndex={-1} className="content app-content">
                <Outlet />
            </div>
        </>
    );
}

/** Title and focus follow the route (brief §5 "Interaction quality"). */
function useRouteTitleAndFocus() {
    const location = useLocation();
    const firstRender = useRef(true);

    useEffect(() => {
        document.title = documentTitle(location.pathname);
        if (firstRender.current) {
            firstRender.current = false;
            return;
        }
        const main = document.getElementById('main-content');
        if (main !== null) {
            main.focus();
        }
    }, [location.pathname]);
}

function ShellRoutes({ docLink }: { docLink: [string, string] | null }) {
    useRouteTitleAndFocus();
    // The legacy entry behaviour is snapshotted once when the shell mounts (one page load), so a later
    // in-app visit to `#/` under `/apicatalog/ui/v1/` stays on the Overview instead of bouncing to the
    // Catalog (or back to the login page).
    const [entryTarget, setEntryTarget] = useState<string | null>(() =>
        legacyEntryRedirect(window.location.pathname, window.location.hash)
    );
    const handleEntry = useCallback(() => setEntryTarget(null), []);

    return (
        <Routes>
            <Route
                path="/login"
                element={
                    <RouteBoundary name="Sign in">
                        <LoginRoute />
                    </RouteBoundary>
                }
            />
            <Route element={<Layout docLink={docLink} />}>
                <Route
                    index
                    element={
                        <RouteBoundary name="Overview">
                            <OverviewRoute entryTarget={entryTarget} onEntryHandled={handleEntry} />
                        </RouteBoundary>
                    }
                />
                <Route path="dashboard" element={<CatalogAliasRoute />} />
                <Route
                    path="catalog"
                    element={
                        <RouteBoundary name="API Catalog">
                            <RequireSession>
                                <Suspense fallback={<RouteLoading label="Loading the API Catalog…" />}>
                                    <AsyncCatalogPage />
                                </Suspense>
                            </RequireSession>
                        </RouteBoundary>
                    }
                />
                <Route
                    path="service/:serviceId/compare"
                    element={
                        <RouteBoundary name="API version comparison">
                            <RequireSession>
                                <Suspense fallback={<RouteLoading label="Loading API version comparison…" />}>
                                    <AsyncComparePage />
                                </Suspense>
                            </RequireSession>
                        </RouteBoundary>
                    }
                />
                <Route
                    path="service/:serviceId"
                    element={
                        <RouteBoundary name="Service details">
                            <RequireSession>
                                <Suspense fallback={<RouteLoading label="Loading service details…" />}>
                                    <AsyncServiceDetailsPage />
                                </Suspense>
                            </RequireSession>
                        </RouteBoundary>
                    }
                />
                <Route
                    path="onboarding"
                    element={
                        <RouteBoundary name="Onboarding wizard">
                            <RequireSession>
                                <Suspense fallback={<RouteLoading label="Loading the onboarding wizard…" />}>
                                    <AsyncOnboardingPage />
                                </Suspense>
                            </RequireSession>
                        </RouteBoundary>
                    }
                />
                <Route
                    path="*"
                    element={
                        <RouteBoundary name="Page not found">
                            <UnknownRoute />
                        </RouteBoundary>
                    }
                />
            </Route>
        </Routes>
    );
}

/**
 * Application shell: one product header, the hash routes of the URL contract, the session provider and
 * route-level error boundaries. The Catalog, service, comparison and Admin screens own their server data
 * through TanStack Query (the onboarding wizard keeps its draft state in a screen-scoped reducer); the
 * session context owns the signed-in user.
 */
/** Drops cached catalog answers and the remembered catalog filters when the session ends or another account signs in (brief §4 "State and lifecycle"). */
function PrivateCacheBoundary() {
    const session = useSession();
    const queryClient = useQueryClient();
    const seenGeneration = useRef(session.generation);

    useEffect(() => {
        if (seenGeneration.current === session.generation) {
            return;
        }
        seenGeneration.current = session.generation;
        resetCatalogMemory();
        clearPendingStaticChanges();
        queryClient.removeQueries({ predicate: (query) => query.queryKey[0] !== session.generation });
    }, [session.generation, queryClient]);

    return null;
}

export function AppShell() {
    const docLink = useCatalogDocLink();

    return (
        <SessionProvider>
            <div className="App app-shell">
                <ToastContainer />
                <PrivateCacheBoundary />
                <ShellRoutes docLink={docLink} />
            </div>
        </SessionProvider>
    );
}
