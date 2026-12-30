/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { useEffect } from 'react';
import { connect } from 'react-redux';
import { Link } from 'react-router';
import { useQueryClient } from '@tanstack/react-query';
import { IconButton, Snackbar } from '@material-ui/core';
import { Alert } from '@mui/material';
import ErrorDialog from '../../components/Error/ErrorDialog';
import { clearError, refreshedStaticApi } from '../../actions/refresh-static-apis-actions';
import { userActions } from '../../actions/user-actions';
import { onboardingPath } from '../../app/routes';

/**
 * Catalog actions. Onboarding opens the protected `/#/onboarding` wizard route; the static API
 * refresh (and its error dialog) is still Redux-owned until the administration milestone. A
 * successful static API refresh invalidates the catalog tiles so the refreshed definitions show
 * without waiting for the next poll.
 */
export function CatalogActions({
    refreshedStaticApi,
    clearError,
    showUpdatePassSuccess,
    closeAlert,
    refreshedStaticApisError,
    refreshTimestamp,
}) {
    const queryClient = useQueryClient();

    useEffect(() => {
        if (refreshTimestamp) {
            queryClient
                .invalidateQueries({
                    predicate: (query) => query.queryKey[query.queryKey.length - 1] === 'containers',
                })
                .catch(() => {});
        }
    }, [refreshTimestamp, queryClient]);

    return (
        <>
            <div className="catalog-actions" data-testid="catalog-actions">
                <Link id="onboard-wizard-button" className="catalog-onboard-link" to={onboardingPath()}>
                    Onboard New API
                </Link>
                <IconButton
                    id="refresh-api-button"
                    size="medium"
                    variant="outlined"
                    onClick={refreshedStaticApi}
                    style={{ borderRadius: '0.1875em' }}
                >
                    Refresh Static APIs
                </IconButton>
            </div>
            <Snackbar
                anchorOrigin={{ vertical: 'top', horizontal: 'right' }}
                open={showUpdatePassSuccess}
                onClose={closeAlert}
            >
                <Alert onClose={closeAlert} severity="success" sx={{ width: '100%' }}>
                    Your mainframe password was successfully changed.
                </Alert>
            </Snackbar>
            <ErrorDialog refreshedStaticApisError={refreshedStaticApisError} clearError={clearError} />
        </>
    );
}

const mapStateToProps = (state) => ({
    showUpdatePassSuccess: Boolean(state.authenticationReducer?.showUpdatePassSuccess),
    refreshedStaticApisError: state.refreshStaticApisReducer?.error ?? null,
    refreshTimestamp: state.refreshStaticApisReducer?.refreshTimestamp ?? null,
});

const mapDispatchToProps = {
    refreshedStaticApi,
    clearError,
    closeAlert: () => userActions.closeAlert(),
};

export default connect(mapStateToProps, mapDispatchToProps)(CatalogActions);
