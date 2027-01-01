/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { render, screen } from '@testing-library/react';
import { RouterProvider, createMemoryRouter, useLocation, useParams } from 'react-router';
import {
    ROUTE_PATHS,
    catalogPath,
    comparePath,
    buildQueryString,
    loginPath,
    onboardingPath,
    overviewPath,
    parseQueryString,
    parseServiceRouteQuery,
    servicePath,
    toHashHref,
    withQuery,
} from './routes';

describe('hash route helpers', () => {
    it('builds the documented static routes', () => {
        expect(overviewPath()).toEqual('/');
        expect(loginPath()).toEqual('/login');
        expect(onboardingPath()).toEqual('/onboarding');
        expect(ROUTE_PATHS.service).toEqual('/service/:serviceId');
        expect(ROUTE_PATHS.compare).toEqual('/service/:serviceId/compare');
    });

    it('builds a catalog path with shareable filters in order', () => {
        expect(catalogPath({ q: 'cache', status: 'UP', sso: true })).toEqual('/catalog?q=cache&status=UP&sso=true');
    });

    it('omits empty filters and an off SSO toggle', () => {
        expect(catalogPath()).toEqual('/catalog');
        expect(catalogPath({ q: '', status: '', sso: false })).toEqual('/catalog');
    });

    it('encodes catalog filter values exactly once including spaces and reserved characters', () => {
        const path = catalogPath({ q: 'a b&c=d', status: 'UP' });

        expect(path).toEqual('/catalog?q=a%20b%26c%3Dd&status=UP');
        expect(parseQueryString(path.slice(path.indexOf('?')))).toEqual({ q: 'a b&c=d', status: 'UP' });
    });

    it('encodes a service id with spaces once and keeps a literal percent sign escaped', () => {
        expect(servicePath('my service')).toEqual('/service/my%20service');
        expect(servicePath('100%')).toEqual('/service/100%25');
    });

    it('adds the optional version query value to a service path', () => {
        expect(servicePath('zosmf')).toEqual('/service/zosmf');
        expect(servicePath('zosmf', { version: 'v 1' })).toEqual('/service/zosmf?version=v%201');
    });

    it('adds the selected operation to a service path with the version, encoding once', () => {
        expect(servicePath('zosmf', { op: 'GET /items {id}' })).toEqual('/service/zosmf?op=GET%20%2Fitems%20%7Bid%7D');
        expect(servicePath('zosmf', { version: 'v 1', op: 'GET /items' })).toEqual(
            '/service/zosmf?version=v%201&op=GET%20%2Fitems'
        );
        expect(servicePath('zosmf', { version: 'v 1', op: '' })).toEqual('/service/zosmf?version=v%201');
    });

    it('parses version and operation back from a service route search, keeping spaces and braces', () => {
        const path = servicePath('zosmf', { version: 'v 1', op: 'DELETE /items/{id} a b' });
        const search = path.slice(path.indexOf('?'));

        expect(parseServiceRouteQuery(search)).toEqual({ version: 'v 1', op: 'DELETE /items/{id} a b' });
        expect(parseServiceRouteQuery('')).toEqual({ version: null, op: null });
        expect(parseServiceRouteQuery('?version=&op=')).toEqual({ version: null, op: null });
        expect(parseServiceRouteQuery('?op=listWidgets')).toEqual({ version: null, op: 'listWidgets' });
    });

    it('builds an ordered comparison path with encoded api key values', () => {
        const path = comparePath('my service', { from: 'zowe.apiml v1', to: 'zowe.apiml/v2' });

        expect(path).toEqual('/service/my%20service/compare?from=zowe.apiml%20v1&to=zowe.apiml%2Fv2');
        expect(parseQueryString(path.slice(path.indexOf('?')))).toEqual({ from: 'zowe.apiml v1', to: 'zowe.apiml/v2' });
    });

    it('keeps a path untouched when there is no query value and decodes keys as well as values', () => {
        expect(withQuery('/catalog', {})).toEqual('/catalog');
        expect(buildQueryString({ 'a b': 'c d', skipped: undefined, blank: '' })).toEqual('a%20b=c%20d');
        expect(parseQueryString('?a%20b=c%20d')).toEqual({ 'a b': 'c d' });
    });

    it('creates hash hrefs for in-app links', () => {
        expect(toHashHref(catalogPath({ q: 'cache' }))).toEqual('#/catalog?q=cache');
    });
});

function RouteProbe() {
    const { serviceId } = useParams();
    const location = useLocation();
    return (
        <>
            <span data-testid="service-id">{serviceId}</span>
            <span data-testid="location-search">{location.search}</span>
        </>
    );
}

describe('hash route patterns', () => {
    function renderAt(entry: string) {
        const router = createMemoryRouter(
            [
                { path: ROUTE_PATHS.service, element: <RouteProbe /> },
                { path: ROUTE_PATHS.compare, element: <RouteProbe /> },
            ],
            { initialEntries: [entry] }
        );
        render(<RouterProvider router={router} />);
    }

    it('matches a service path and exposes the decoded service id', () => {
        renderAt(servicePath('my service & more'));

        expect(screen.getByTestId('service-id').textContent).toEqual('my service & more');
    });

    it('matches a comparison path with its decoded pair', () => {
        renderAt(comparePath('100% api', { from: 'api v1', to: 'api/v2' }));

        expect(screen.getByTestId('service-id').textContent).toEqual('100% api');
        expect(screen.getByTestId('location-search').textContent).toEqual('?from=api%20v1&to=api%2Fv2');
    });
});
