/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { Snackbar } from '@material-ui/core';
import { Alert } from '@mui/material';
import { useSession } from '../auth/session';
import ManageApisMenu from './ManageApisMenu';

/**
 * Catalog actions (brief §5 "Manage APIs"): the keyboard-accessible Manage APIs menu (Onboard new
 * API, Refresh static APIs) in the page flow, and the password-change confirmation the account
 * session reports after a successful password update. The menu owns its busy state, result and
 * errors; the session context owns the signed-in user and the password-change notice.
 */
export default function CatalogActions() {
    const session = useSession();
    const { showUpdatePassSuccess } = session.authentication;
    const closeAlert = session.clearUpdatePassSuccess;

    return (
        <>
            <div className="catalog-actions" data-testid="catalog-actions">
                <ManageApisMenu />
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
        </>
    );
}
