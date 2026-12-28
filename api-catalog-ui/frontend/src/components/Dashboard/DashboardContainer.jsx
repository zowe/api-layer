/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { connect } from 'react-redux';
import Dashboard from './Dashboard';
import {
    fetchTilesFailed,
    fetchTilesStart,
    fetchTilesSuccess,
    fetchTilesStop,
    fetchNewService,
} from '../../actions/catalog-tile-actions';
import {clearService, selectService} from '../../actions/selected-service-actions';
import { filterText, clear } from '../../actions/filter-actions';
import { searchCatalog } from '../../actions/search-actions';
import { createLoadingSelector, getFilteredServices } from '../../selectors/selectors';
import { clearError, refreshedStaticApi } from '../../actions/refresh-static-apis-actions';
import { selectEnabler, wizardToggleDisplay } from '../../actions/wizard-actions';
import { userActions } from '../../actions/user-actions';

const loadingSelector = createLoadingSelector(['FETCH']);

const mapStateToProps = (state) => {
    const searchCriteria = state.filtersReducer.text;
    const searchQuery = (searchCriteria ?? '').trim();
    const searchState = state.searchReducer;
    const isCurrentSearch = Boolean(searchQuery) && searchState?.query === searchQuery;
    const searchResults = isCurrentSearch ? searchState.results : [];

    return {
        searchCriteria,
        tiles: getFilteredServices(state.tilesReducer.tiles, searchCriteria, searchResults),
        searchResults,
        searching: Boolean(searchQuery) && (!isCurrentSearch || searchState.searching),
        searchFailed: isCurrentSearch && searchState.failed,
        fetchTilesError: state.tilesReducer.error,
        services: state.tilesReducer.services,
        isLoading: loadingSelector(state),
        refreshedStaticApisError: state.refreshStaticApisReducer.error,
        refreshTimestamp: state.refreshStaticApisReducer.refreshTimestamp,
        authentication: state.authenticationReducer,
    };
};

const mapDispatchToProps = {
    searchCatalog,
    clearService,
    fetchTilesStart,
    fetchTilesSuccess,
    fetchTilesFailed,
    fetchTilesStop,
    filterText,
    clear,
    refreshedStaticApi,
    clearError,
    wizardToggleDisplay,
    selectEnabler,
    closeAlert: () => userActions.closeAlert(),
    selectService: (service, tileId) => selectService(service, tileId),
    fetchNewService: (id) => fetchNewService(id)
};

export default connect(mapStateToProps, mapDispatchToProps)(Dashboard);
