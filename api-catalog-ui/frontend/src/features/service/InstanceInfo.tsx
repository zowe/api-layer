/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { Tooltip, Typography } from '@material-ui/core';
import Shield from '../../components/ErrorBoundary/Shield/Shield';
import '../../components/ServiceTab/InstanceInfo.css';
import type { CatalogContainer, CatalogService } from '../../api/catalog';

export interface InstanceInfoProps {
    service: CatalogService;
    selectedVersion?: string | null;
    tiles?: CatalogContainer[];
}

/**
 * Instance URL and API ID shown above the Swagger operations. `hideServiceInfo` of a single-tile
 * catalog hides the URL; the API ID of the selected API key is always shown.
 */
export default function InstanceInfo({ service, selectedVersion = null, tiles = [] }: InstanceInfoProps) {
    const key = selectedVersion || service.defaultApiVersion || '';
    const apiInfo = service.apis[key] ?? service.apis.default ?? null;
    const apiId = apiInfo?.apiId ?? '';
    const hideServiceInfo = tiles.length === 1 ? tiles[0].hideServiceInfo : false;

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
                        <span id="appid">{apiId}</span>
                    </Typography>
                </Tooltip>
            </div>
        </Shield>
    );
}
