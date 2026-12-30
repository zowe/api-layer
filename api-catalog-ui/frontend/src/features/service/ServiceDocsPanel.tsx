/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { useState } from 'react';
import type { ComponentType } from 'react';
import { Button, MenuItem, Select, Typography } from '@material-ui/core';
import Shield from '../../components/ErrorBoundary/Shield/Shield';
import SwaggerContainer from '../../components/Swagger/SwaggerContainer';
import ServiceVersionDiffContainer from '../../components/ServiceVersionDiff/ServiceVersionDiffContainer';
import GraphQLUIApiml from '../../components/GraphQL/GraphQLUIApiml';
import type { CatalogContainer, CatalogService } from '../../api/catalog';
import { graphqlUrl } from '../catalog/catalogFilters';

/**
 * The version comparison component is still a Redux-connected JavaScript component whose legacy
 * `versions` propTypes declare an object; this alias types the props the panel really passes.
 */
const VersionDiff = ServiceVersionDiffContainer as unknown as ComponentType<{
    selectedVersion: string | null;
    handleDialog: () => void;
    serviceId: string;
    versions: string[];
    isDialogOpen: boolean;
}>;

export interface ServiceDocsPanelProps {
    service: CatalogService;
    tiles: CatalogContainer[];
}

/**
 * The developer-tools area of the service page: Swagger or GraphiQL for the selected API version
 * and the version comparison dialog. The Swagger, version and comparison behaviour is migrated in
 * the developer-tools milestone; for now the existing components are reused unchanged and fed from
 * the Query-owned service.
 */
export default function ServiceDocsPanel({ service, tiles }: ServiceDocsPanelProps) {
    const [selectedVersion, setSelectedVersion] = useState<string | null>(null);
    const [previousVersion, setPreviousVersion] = useState<string | null>(null);
    const [isDialogOpen, setIsDialogOpen] = useState(false);

    const { apiVersions } = service;
    const hasVersions = apiVersions.length > 0;
    const graphql = graphqlUrl(service);
    const title = graphql === null ? 'Swagger' : 'GraphQL';

    const openCompare = () => {
        setPreviousVersion(selectedVersion ?? service.defaultApiVersion);
        setSelectedVersion('diff');
        setIsDialogOpen(true);
    };

    const closeCompare = () => {
        setIsDialogOpen(false);
        setSelectedVersion(null);
    };

    return (
        <Shield title="The API documentation was retrieved but could not be displayed.">
            <div className="serviceTab service-docs">
                <h2 id="swagger-label" className="service-docs-heading">
                    {title}
                </h2>
                {graphql === null && (
                    <div className="service-docs-toolbar">
                        {hasVersions && (
                            <Typography id="version-label" variant="subtitle2">
                                Service ID and Version:
                            </Typography>
                        )}
                        {hasVersions && apiVersions.length === 1 && (
                            <Typography variant="subtitle2" data-testid="single-api-version">
                                {apiVersions[0]}
                            </Typography>
                        )}
                    </div>
                )}
                {graphql === null && apiVersions.length > 1 && (
                    <div id="version-div">
                        <Select
                            displayEmpty
                            id="version-menu"
                            data-testid="version-menu"
                            value={selectedVersion ?? service.defaultApiVersion ?? ''}
                            onChange={(event) => setSelectedVersion(event.target.value as string)}
                        >
                            {apiVersions.map((version) => (
                                <MenuItem key={version} value={version} data-testid="version">
                                    {version}
                                </MenuItem>
                            ))}
                        </Select>
                        <Button
                            id="compare-button"
                            data-testid="diff-button"
                            style={{ backgroundColor: '#fff', color: '#0056B3' }}
                            onClick={openCompare}
                        >
                            <Typography className="version-text">Compare API Versions</Typography>
                        </Button>
                    </div>
                )}
                {graphql !== null && <GraphQLUIApiml graphqlUrl={graphql} />}
                {graphql === null && selectedVersion !== 'diff' && (
                    <SwaggerContainer service={service} tiles={tiles} selectedVersion={selectedVersion} />
                )}
                {graphql === null && selectedVersion === 'diff' && isDialogOpen && hasVersions && (
                    <VersionDiff
                        selectedVersion={previousVersion}
                        handleDialog={closeCompare}
                        serviceId={service.serviceId}
                        versions={apiVersions}
                        isDialogOpen={isDialogOpen}
                    />
                )}
            </div>
        </Shield>
    );
}
