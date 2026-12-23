/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import {useState} from 'react';
import {Button, Typography} from '@material-ui/core';
import ArrowBackIosNewIcon from '@material-ui/icons/ArrowBackIos';
import {useLocation, useNavigate} from 'react-router';
import './BigShield.css';
import {ErrorBoundary} from "react-error-boundary";

function BigShield({children, disableButton}) {

    const [error, setError] = useState(false);
    const path = '/dashboard';
    const location = useLocation();
    const navigate = useNavigate();

    const handleGoToHome = () => {
        setError(false);
        navigate(path);
    };

    if (error) {
        const iconBack = <ArrowBackIosNewIcon/>;

        if (typeof disableButton === 'undefined') {
            disableButton = location.pathname === path;
        }

        return (
            <div>
                <div style={{marginLeft: '100px', marginRight: '100px'}}>
                    <br/>
                    <br/>
                    {!disableButton && (
                        <div>
                            <Button
                                id="go-back-button"
                                data-testid="go-home-button"
                                primary
                                onClick={handleGoToHome}
                                size="medium"
                                iconStart={iconBack}
                            >
                                Go to Dashboard
                            </Button>
                        </div>
                    )}
                    <br/>
                    <div className="local-dev-debug">
                        <Typography variant="h4" style={{color: 'var(--apiml-danger)'}}>
                            An unexpected browser error occurred
                        </Typography>
                        <br/>
                        <Typography variant="h6" style={{color: 'black', fontWeight: 'semiBold'}}>
                            You are seeing this page because an unexpected error occurred while rendering your page.
                            <br/>
                            <br/>
                            {disableButton && (
                                <b>The Dashboard is broken, you cannot navigate away from this page.</b>
                            )}
                            {!disableButton && (
                                <b>You can return to the Dashboard by clicking on the button above.</b>
                            )}
                        </Typography>
                        <Typography variant="h6" style={{color: 'var(--apiml-danger)'}}>
                            <pre>
                                <code>{"An error has occurred. Please refer to the browser console or contact your administrator for details."}</code>
                            </pre>
                        </Typography>

                        <br/>
                        <br/>
                    </div>
                </div>
            </div>
        );
    } else {
        return <ErrorBoundary FallbackComponent={(error) => {
            setError(error?.error);
        }}>{children}</ErrorBoundary>;
    }
}
export default BigShield

