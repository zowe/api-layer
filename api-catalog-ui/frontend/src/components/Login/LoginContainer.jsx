/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { useState } from 'react';
import { useLocation } from 'react-router';
import Login from './Login';
import { useSession } from '../../features/auth/session';
import { signInDestination } from '../../features/auth/destination';

/**
 * Connects the login form to the session context. The return destination is resolved once when the
 * page opens: the expired or protected route the visitor was sent back from (router state), then an
 * internal destination remembered before an OIDC redirect, then the API Catalog. Only internal
 * destinations survive the allowlist in `destination.ts`; the remembered one is read, not removed, so
 * a login page that is reloaded or replaced before the sign-in lands does not lose it.
 */
function LoginContainer() {
    const session = useSession();
    const location = useLocation();
    const [destination] = useState(() => signInDestination(location.state?.from));

    return (
        <Login
            authentication={session.authentication}
            isFetching={session.isFetching}
            login={session.login}
            returnToLogin={session.returnToLogin}
            validateInput={session.validateInput}
            destination={destination}
        />
    );
}

export default LoginContainer;
