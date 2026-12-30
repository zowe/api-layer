/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { lazy, Suspense, useEffect, useRef } from 'react';
import type { ReactNode } from 'react';
import { Link, Navigate, Outlet, Route, Routes, useLocation, useNavigate } from 'react-router';
import { ErrorBoundary } from 'react-error-boundary';
import type { FallbackProps } from 'react-error-boundary';
import { ToastContainer } from 'react-toastify';
import * as log from 'loglevel';
import ErrorContainer from '../components/Error/ErrorContainer';
import { SessionProvider, useSession } from '../features/auth/session';
import { LoginRoute } from '../features/auth/LoginRoute';
import { consumeDestination } from '../features/auth/destination';
import { OverviewPage } from '../features/overview/OverviewPage';
import { catalogPath, loginPath, overviewPath } from './routes';
import { legacyEntryRedirect } from './entry';
import { documentTitle } from './routeMeta';
import { ProductHeader } from './ProductHeader';
import { useLegacyAuthSync, useLegacyDocLink, useLegacySessionExpired } from './legacyRedux';
import './app-shell.css';

const AsyncDashboardContainer = lazy(() => import('../components/Dashboard/DashboardContainer'));
const AsyncDetailPageContainer = lazy(() => import('../components/DetailPage/DetailPageContainer'));

interface RouteBoundaryProps {
    name: string;
    children: ReactNode;
}

function RouteFallback({ resetErrorBoundary }: FallbackProps) {
    return (
        <div role="alert" className="route-error" data-testid="route-error">
            <h2>This page could not be loaded</h2>
            <p>
                The rest of the API Catalog is still available. Try loading this page again, or open another page from
                the header.
            </p>
            <button type="button" onClick={resetErrorBoundary} data-testid="route-error-retry">
                Try again
            </button>
            <Link to={overviewPath()} className="route-error-link">
                Go to Overview
            </Link>
        </div>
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

/** Protected routes: an anonymous or unvalidated visitor is sent to `/login`, which returns them here afterwards. */
function RequireSession({ children }: RequireSessionProps) {
    const session = useSession();
    const location = useLocation();

    if (session.status === 'loading') {
        return <RouteLoading label="Checking your session…" />;
    }
    if (session.status !== 'authenticated') {
        const destination = `${location.pathname}${location.search}`;
        return <Navigate to={loginPath()} replace state={{ from: destination }} />;
    }
    return children;
}

/**
 * `/` — the public Overview, except on the legacy Catalog entry points without a hash route, where the
 * existing Catalog entry behaviour is kept (`legacyEntryRedirect`). A validated session returning from
 * an OIDC round trip is sent on to the internal destination remembered before the redirect.
 */
function OverviewRoute() {
    const session = useSession();
    const navigate = useNavigate();
    const legacyTarget = legacyEntryRedirect(window.location.pathname, window.location.hash);

    useEffect(() => {
        if (legacyTarget !== null) {
            navigate(legacyTarget, { replace: true });
            return;
        }
        if (session.status === 'authenticated') {
            const destination = consumeDestination();
            if (destination !== null) {
                navigate(destination, { replace: true });
            }
        }
    }, [legacyTarget, session.status, navigate]);

    if (legacyTarget !== null) {
        return <RouteLoading label="Opening the API Catalog…" />;
    }
    return <OverviewPage />;
}

/** Legacy `#/dashboard` links map to the Catalog, keeping their query values, without leaving the alias in history. */
function CatalogAliasRoute() {
    const location = useLocation();
    return <Navigate to={`${catalogPath()}${location.search}`} replace />;
}

function UnknownRoute() {
    return (
        <section className="not-found" aria-labelledby="not-found-title" data-testid="unknown-route">
            <h1 id="not-found-title">Page not found</h1>
            <p>Check the link, or choose a page from the header.</p>
            <p>
                <Link to={overviewPath()}>Go to Overview</Link>
                {' · '}
                <Link to={catalogPath()}>Open API Catalog</Link>
            </p>
        </section>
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
                            <OverviewRoute />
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
                                    <AsyncDashboardContainer />
                                </Suspense>
                            </RequireSession>
                        </RouteBoundary>
                    }
                />
                <Route
                    path="service/*"
                    element={
                        <RouteBoundary name="Service details">
                            <RequireSession>
                                <Suspense fallback={<RouteLoading label="Loading service details…" />}>
                                    <AsyncDetailPageContainer />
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
 * route-level error boundaries. The Catalog and service screens are still the existing Redux-owned
 * components mounted under the new routes (coexistence); their data owner does not change here.
 */
/** Expires the session context once when a Redux-owned catalog request is refused with 401. */
function LegacyExpiryBridge() {
    const legacyExpired = useLegacySessionExpired();
    const session = useSession();

    useEffect(() => {
        if (legacyExpired) {
            session.markSessionExpired();
        }
    }, [legacyExpired, session]);

    return null;
}

export function AppShell() {
    const syncLegacyUser = useLegacyAuthSync();
    const docLink = useLegacyDocLink();

    return (
        <SessionProvider onUserChange={syncLegacyUser}>
            <div className="App app-shell">
                <ToastContainer />
                <ErrorContainer />
                <LegacyExpiryBridge />
                <ShellRoutes docLink={docLink} />
            </div>
        </SessionProvider>
    );
}
