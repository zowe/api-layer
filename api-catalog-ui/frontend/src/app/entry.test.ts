/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { legacyEntryRedirect } from './entry';
import { documentTitle, routeTitle } from './routeMeta';

describe('entry behaviour of the two HTML entry points', () => {
    it('opens the Overview at the root URL with no hash or an empty hash route', () => {
        expect(legacyEntryRedirect('/', '')).toBeNull();
        expect(legacyEntryRedirect('/', '#')).toBeNull();
        expect(legacyEntryRedirect('/', '#/')).toBeNull();
    });

    it('keeps hash routes at the root URL untouched', () => {
        expect(legacyEntryRedirect('/', '#/catalog')).toBeNull();
        expect(legacyEntryRedirect('/', '#/login')).toBeNull();
        expect(legacyEntryRedirect('/', '#/service/zosmf')).toBeNull();
    });

    it('sends the legacy catalog entry points without a hash route to the catalog, not the Overview', () => {
        expect(legacyEntryRedirect('/apicatalog/ui/v1/', '')).toEqual('/catalog');
        expect(legacyEntryRedirect('/apicatalog/ui/v1/index.html', '')).toEqual('/catalog');
        expect(legacyEntryRedirect('/apicatalog/ui/v1/index.html', '#')).toEqual('/catalog');
        expect(legacyEntryRedirect('/apicatalog/ui/v1/index.html', '#/')).toEqual('/catalog');
        expect(legacyEntryRedirect('/apicatalog/ui/v1/index.html', '#/dashboard')).toBeNull();
        expect(legacyEntryRedirect('/apicatalog/ui/v1/index.html', '#/service/zosmf')).toBeNull();
    });
});

describe('route titles', () => {
    it('names each documented route and the not-found page', () => {
        expect(routeTitle('/')).toEqual('Overview');
        expect(routeTitle('/login')).toEqual('Sign in');
        expect(routeTitle('/catalog')).toEqual('API Catalog');
        expect(routeTitle('/service/zosmf')).toEqual('Service details');
        expect(routeTitle('/nothing-here')).toEqual('Page not found');
        expect(documentTitle('/catalog')).toEqual('API Catalog · API Catalog');
        expect(documentTitle('/login')).toEqual('Sign in · API Catalog');
    });
});
