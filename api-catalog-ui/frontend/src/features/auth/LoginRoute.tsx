/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { lazy, Suspense, useState } from 'react';
import { Link, Navigate, useLocation } from 'react-router';
import { overviewPath } from '../../app/routes';
import { consumeDestination, resolveDestination } from './destination';
import { useSession } from './session';

const AsyncLoginContainer = lazy(() => import('../../components/Login/LoginContainer'));

interface LoginLocationState {
    from?: unknown;
}

/** Authenticated visit to `/login`: resume the validated session and return to where the user was going. */
function ResumeSessionRedirect() {
    const location = useLocation();
    const [destination] = useState(() =>
        resolveDestination((location.state as LoginLocationState | null)?.from, consumeDestination())
    );
    return <Navigate to={destination} replace />;
}

/** `/login` — the login page, or a validated session resumed straight to its destination. */
export function LoginRoute() {
    const session = useSession();

    if (session.status === 'loading') {
        return (
            <p role="status" data-testid="login-session-check">
                Checking your session…
            </p>
        );
    }

    if (session.status === 'authenticated') {
        return <ResumeSessionRedirect />;
    }

    return (
        <div className="login-page">
            <p className="login-back">
                <Link to={overviewPath()} data-testid="login-back-link">
                    Back to Overview
                </Link>
            </p>
            <Suspense fallback={<p role="status">Loading sign in…</p>}>
                <AsyncLoginContainer />
            </Suspense>
        </div>
    );
}
