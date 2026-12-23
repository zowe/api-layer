/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { Typography, Button, Snackbar } from '@material-ui/core';
import { Alert } from '@mui/material';
import React, {useEffect} from 'react';
import Footer from '../Footer/Footer';
import SearchCriteria from '../Search/SearchCriteria';
import SearchSuggestions from '../Search/SearchSuggestions';
import Shield from '../ErrorBoundary/Shield/Shield';
import Tile from '../Tile/Tile';
import Spinner from '../Spinner/Spinner';
import formatError from '../Error/ErrorFormatter';
import ErrorDialog from '../Error/ErrorDialog';
import WizardContainer from '../Wizard/WizardContainer';
import DialogDropdown from '../Wizard/DialogDropdown';
import { enablerData } from '../Wizard/configs/wizard_onboarding_methods';
import ConfirmDialogContainer from '../Wizard/ConfirmDialogContainer';
import { customUIStyle } from '../../utils/utilFunctions';
import { sortServices } from '../../selectors/selectors';
import {useNavigate} from "react-router";

function Dashboard({
                       tiles,
                       searchCriteria,
                       searchCatalog,
                       searchResults,
                       searching,
                       searchFailed,
                       isLoading,
                       fetchTilesError,
                       fetchTilesStop,
                       fetchTilesStart,
                       clearService,
                       refreshedStaticApisError,
                       clearError,
                       authentication,
                       selectEnabler,
                       clear,
                       refreshedStaticApi,
                       wizardToggleDisplay,
                       filterText,
                       closeAlert,
                       selectService,
                       fetchNewService
                   }) {
    const navigate = useNavigate();

    useEffect(() => {
        if (authentication.user) {
            searchCatalog?.(searchCriteria ?? '');
        }
    }, [authentication.user, searchCatalog, searchCriteria]);

    useEffect(() => {
        if (!authentication.user) {
            navigate('/login');
            return;
        }
        clearService();
        fetchTilesStart();
        return function cleanup () {
            fetchTilesStop();
            clear();
        }
    }, [authentication.user, navigate]);

        if (!authentication.user) {
            return null;
        }
        const hasSearchCriteria = Boolean(searchCriteria?.trim());
        const hasTiles = !fetchTilesError && tiles && tiles.length > 0;
        const noSearchResults = hasSearchCriteria && !hasTiles && !searchResults?.length && !isLoading;
        let searchStatus = '';
        if (hasSearchCriteria) {
            if (searching) {
                searchStatus = 'Searching endpoints…';
            } else if (searchFailed) {
                searchStatus = 'Endpoint search is unavailable.';
            } else if (noSearchResults) {
                searchStatus = 'No services found matching search criteria';
            }
        }
        let error = null;
        if (fetchTilesError !== undefined && fetchTilesError !== null) {
            fetchTilesStop();
            error = formatError(fetchTilesError);
        }

        if (hasTiles && 'customStyleConfig' in tiles[0] && tiles[0].customStyleConfig) {
            customUIStyle(tiles[0].customStyleConfig);
        }
        let allServices;
        if (hasTiles) {
            allServices = sortServices(tiles);
        }
        return (
            <div className="main-content dashboard-content">
                <div id="dash-buttons">
                    <DialogDropdown
                        selectEnabler={selectEnabler}
                        data={enablerData}
                        toggleWizard={wizardToggleDisplay}
                        visible
                    />
                    <Button
                        id="refresh-api-button"
                        size="medium"
                        variant="outlined"
                        onClick={refreshedStaticApi}
                    >
                        Refresh Static APIs
                    </Button>
                </div>
                <WizardContainer />
                <Snackbar
                    anchorOrigin={{ vertical: 'top', horizontal: 'right' }}
                    open={authentication.showUpdatePassSuccess}
                    onClose={closeAlert}
                >
                    <Alert onClose={closeAlert} severity="success" sx={{ width: '100%' }}>
                        Your mainframe password was successfully changed.
                    </Alert>
                </Snackbar>
                <ConfirmDialogContainer />
                <Spinner isLoading={isLoading} />
                {fetchTilesError && (
                    <div className="no-tiles-container">
                        <br />
                        <br />
                        <Typography data-testid="error" variant="subtitle1">
                            Tile details could not be retrieved, the following error was returned:
                        </Typography>
                        {error}
                    </div>
                )}
                <ErrorDialog refreshedStaticApisError={refreshedStaticApisError} clearError={clearError} />
                {!fetchTilesError && (
                    <div className="apis">
                        <div
                            id="grid-container"
                        >
                            <div className="filtering-container">
                                <div id="search">
                                    <Shield title="Search Bar is broken !">
                                        <SearchCriteria
                                            id="search-input"
                                            placeholder="Search..."
                                            criteria={searchCriteria ?? ''}
                                            doSearch={filterText}
                                            ariaExpanded={hasSearchCriteria}
                                            ariaControls="search-suggestions"
                                        />
                                    </Shield>
                                    {hasSearchCriteria && (
                                        <Typography component="output" variant="subtitle2" className="search-status">
                                            {searchStatus}
                                        </Typography>
                                    )}
                                    <SearchSuggestions
                                        searchCriteria={searchCriteria}
                                        services={allServices}
                                        searchResults={searchResults}
                                        onClear={() => filterText('')}
                                    />
                                </div>
                            </div>

                            <div className="tile-container">
                                {isLoading && <div className="loadingDiv" />}

                                {hasTiles &&
                                    allServices.map((service) =>
                                        tiles
                                            .filter((tile) => tile.services.includes(service))
                                            .map((tile) => (
                                                <Tile
                                                    service={service}
                                                    searchCriteria={searchCriteria}
                                                    matchingOperations={
                                                        searchResults?.find(
                                                            (result) => result.serviceId === service.serviceId
                                                        )?.operations
                                                    }
                                                    key={service.serviceId}
                                                    tile={tile}
                                                    selectService={selectService}
                                                    fetchTilesStart={fetchTilesStart}
                                                    fetchNewService={fetchNewService}
                                                />
                                            ))
                                    )}
                                {/* An installation with nothing registered answered with an empty catalog and
                                    nothing was rendered at all: a blank page says neither that it is still
                                    loading, nor that the Catalog could not be reached, nor that the answer was
                                    simply empty. */}
                                {!hasTiles && !hasSearchCriteria && !isLoading && (
                                    <Typography id="no_services" variant="subtitle2" className="no-content">
                                        No services are registered with the API Mediation Layer. Services appear
                                        here once they are registered.
                                    </Typography>
                                )}
                                {hasTiles && (
                                    <div id="dashboardFooter">
                                        <Footer />
                                    </div>
                                )}
                            </div>
                        </div>
                    </div>
                )}
            </div>
        );

}

export default Dashboard;

