/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { documentTitle, routeTitle } from './routeMeta';

describe('route title', () => {
    it('names the service and comparison routes', () => {
        expect(routeTitle('/service/discoverableclient')).toEqual('Service details');
        expect(routeTitle('/service/discoverableclient/compare')).toEqual('Compare API versions');
        expect(documentTitle('/service/discoverableclient/compare')).toEqual('Compare API versions · API Catalog');
    });

    it('keeps the existing names for the other routes', () => {
        expect(routeTitle('/')).toEqual('Overview');
        expect(routeTitle('/login')).toEqual('Sign in');
        expect(routeTitle('/catalog')).toEqual('API Catalog');
        expect(routeTitle('/dashboard')).toEqual('API Catalog');
        expect(routeTitle('/onboarding')).toEqual('Onboard a new API');
        expect(routeTitle('/elsewhere')).toEqual('Page not found');
    });
});
