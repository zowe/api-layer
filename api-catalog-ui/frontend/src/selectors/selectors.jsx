/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import _ from 'lodash';
import { serviceMatches } from '../utils/service-search';

// check the current action against any states which are requests
export const createLoadingSelector = (actions) => (state) =>
    _(actions).some((action) => _.get(state.loadingReducer, action));

function filterService(searchCriteria, service, answeredByTheCatalog) {
    if (!searchCriteria || searchCriteria.length === 0) {
        return true;
    }
    // Not the title alone: a service is looked for by the id it is registered under and by what its description
    // says. The endpoints are in the API documents, which the browser does not hold, so a service found by one of
    // those is named by the Catalog and taken here on its word.
    return serviceMatches(searchCriteria, service) || answeredByTheCatalog.has(service.serviceId);
}

/**
 * Whether the tile itself answers: what it is called and what it says it groups.
 * <p>
 * 'Services which demonstrate how to make an API service discoverable' is said by a tile and by none of the
 * services under it, so looking for those words found nothing. A tile that answers brings its services with it,
 * which is what the user asked to see.
 */
function tileMatches(searchCriteria, tile) {
    const words = searchCriteria.trim().toLowerCase().split(/\s+/).filter(Boolean);
    const text = `${tile.title ?? ''} ${tile.description ?? ''}`.toLowerCase();
    return words.every((word) => text.includes(word));
}

// eslint-disable-next-line
/**
 * Filters the services in the dashboard and navigation bar based on the search criteria
 * @param tiles
 * @param searchCriteria
 * @returns services the filtered services that matches the criteria
 */
export const getFilteredServices = (tiles, searchCriteria, searchResults) => {
    if (!tiles || tiles.length === 0) {
        return [];
    }

    const answeredByTheCatalog = new Set((searchResults ?? []).map((result) => result.serviceId));

    const filteredTiles = JSON.parse(JSON.stringify(tiles));

    return filteredTiles
        .filter((tile) => tile?.title)
        .filter((tile) => {
            const searched = searchCriteria && searchCriteria.length > 0;
            const filteredServices =
                searched && tileMatches(searchCriteria, tile)
                    ? tile.services
                    : tile.services.filter((service) =>
                          filterService(searchCriteria, service, answeredByTheCatalog)
                      );

            if (filteredServices.length === 0) {
                return false;
            }

            tile.services = filteredServices.sort((service1, service2) => service1.title.localeCompare(service2.title));
            return true;
        });
};

export function sortServices(tiles) {
    return tiles
        .flatMap((tile) => tile.services)
        .sort((service1, service2) => service1.title.localeCompare(service2.title));
}
