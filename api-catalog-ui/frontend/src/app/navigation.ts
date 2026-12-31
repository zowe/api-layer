/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import type { NavigateFunction, NavigateOptions, To } from 'react-router';

/**
 * Navigate from an event handler or an effect that has nothing to do with the navigation result.
 *
 * <p>`useNavigate` is typed `void | Promise<void>`: the declarative `HashRouter` this application runs
 * navigates synchronously and returns nothing, while a data router returns a promise that resolves once the
 * navigation settled. Consuming that promise here marks the call as deliberately fire-and-forget and keeps a
 * rejection from being reported as unhandled.
 */
export function navigateQuietly(navigate: NavigateFunction, to: To, options?: NavigateOptions): void {
    Promise.resolve(navigate(to, options)).catch(() => {});
}
