/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { Typography, Tooltip } from '@material-ui/core';
import { Component } from 'react';
import './InstanceInfo.css';
import Shield from '../ErrorBoundary/Shield/Shield';

function InstanceInfo({ service, selectedVersion, tiles }) {

        const apiInfo =
            service.apis[selectedVersion || service.defaultApiVersion] || service.apis.default;
        let apiId = '';
        if (apiInfo !== null) {
            apiId = apiInfo.apiId;
        }
        const apiRoute = apiInfo !== null && apiInfo !== undefined ? apiInfo.gatewayUrl : '';
        const apiVersion = selectedVersion || service.defaultApiVersion || '';
        let ssoSupport = 'No';
        if (service.sso) {
            ssoSupport = service.ssoAllInstances ? 'Yes, all instances' : 'Yes, some instances';
        }
        const instanceCount = Array.isArray(service.instances) ? service.instances.length : 0;
        let hideServiceInfo = false;
        if (tiles !== undefined && tiles.length === 1) {
            hideServiceInfo = tiles[0].hideServiceInfo;
        }
        return (
            <Shield title="Cannot display information about selected instance">
                <div className="apiInfo-item">
                    <Tooltip key={service.baseUrl} title="The instance URL for this service" placement="bottom">
                        <Typography>
                            <label htmlFor="instanceUrl">Instance URL:</label>
                            {!hideServiceInfo && <span id="instanceUrl">{service.baseUrl}</span>}
                        </Typography>
                    </Tooltip>
                </div>
                <div className="apiInfo-item">
                    <Tooltip title="API IDs of the APIs that are provided by this service" placement="bottom">
                        <Typography>
                            <label htmlFor="apiid">API ID:</label>
                            <span id="apiid">{apiId}</span>
                        </Typography>
                    </Tooltip>
                </div>
                {service.serviceId && (
                    <div className="apiInfo-item">
                        <Tooltip title="The service ID this service registered under" placement="bottom">
                            <Typography>
                                <label htmlFor="instanceServiceId">Service ID:</label>
                                <span id="instanceServiceId">{service.serviceId}</span>
                            </Typography>
                        </Tooltip>
                    </div>
                )}
                {service.basePath && (
                    <div className="apiInfo-item">
                        <Tooltip title="The base path API ML routes this service under" placement="bottom">
                            <Typography>
                                <label htmlFor="basePath">Base path:</label>
                                <span id="basePath">{service.basePath}</span>
                            </Typography>
                        </Tooltip>
                    </div>
                )}
                {apiRoute && (
                    <div className="apiInfo-item">
                        <Tooltip title="The route prefix this API was onboarded with" placement="bottom">
                            <Typography>
                                <label htmlFor="apiRoute">Declared route:</label>
                                <span id="apiRoute">{apiRoute}</span>
                            </Typography>
                        </Tooltip>
                    </div>
                )}
                {apiVersion && (
                    <div className="apiInfo-item">
                        <Tooltip title="The API version shown, of those this service provides" placement="bottom">
                            <Typography>
                                <label htmlFor="apiVersion">API version:</label>
                                <span id="apiVersion">{apiVersion}</span>
                            </Typography>
                        </Tooltip>
                    </div>
                )}
                <div className="apiInfo-item">
                    <Tooltip title="Whether this service accepts the API ML single sign-on token" placement="bottom">
                        <Typography>
                            <label htmlFor="ssoSupport">Single sign-on:</label>
                            <span id="ssoSupport">{ssoSupport}</span>
                        </Typography>
                    </Tooltip>
                </div>
                {instanceCount > 0 && (
                    <div className="apiInfo-item">
                        <Tooltip title="How many instances of this service are registered" placement="bottom">
                            <Typography>
                                <label htmlFor="instanceCount">Registered instances:</label>
                                <span id="instanceCount">{instanceCount}</span>
                            </Typography>
                        </Tooltip>
                    </div>
                )}
            </Shield>
        );

}

export default InstanceInfo;
