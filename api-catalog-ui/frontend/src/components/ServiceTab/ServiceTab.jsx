/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { Button, Link, MenuItem, Select, Tooltip, Typography } from '@material-ui/core';
import { useEffect, useMemo, useState } from 'react';
import { useSearchParams } from 'react-router';
import Shield from '../ErrorBoundary/Shield/Shield';
import SwaggerContainer from '../Swagger/SwaggerContainer';
import ServiceVersionDiffContainer from '../ServiceVersionDiff/ServiceVersionDiffContainer';
import GraphQLUIApiml from "../GraphQL/GraphQLUIApiml";
import countDeprecatedOperations from '../../utils/deprecation';
import McpPanel from '../Mcp/McpPanel';

function ServiceTab({service}) {

    const  containsVersion = () => {
        return service && 'apiVersions' in service && service.apiVersions;
    }

    // The version on screen is held in the address bar, so that a link to the documentation of a
    // particular version can be sent to someone else and the browser's Back button returns to the
    // version that was open before. The diff is a view rather than a version and stays out of it.
    const [searchParams, setSearchParams] = useSearchParams();
    const versionInUrl = searchParams.get('version');
    const selectedVersion = service.apiVersions?.includes(versionInUrl) ? versionInUrl : null;
    const [isDialogOpen, setIsDialogOpen] = useState(false);
    const [mcpView, setMcpView] = useState('mcp');

    useEffect(() => {
        setMcpView('mcp');
    }, [service?.serviceId]);

    const setSelectedVersion = (version) => {
        const parameters = new URLSearchParams(searchParams);
        parameters.set('version', version);
        setSearchParams(parameters);
    };

    const basePath = () => {
        if (!service?.basePath) {
            if (service?.instances?.[0]?.includes('gateway')) {
                // Return the basePath right away, since it's a GW instance (either primary or additional)
                return service.basePath;
            } else {
                const version = selectedVersion || service.defaultApiVersion;
                let gatewayUrl = '';
                if (service.apis && service.apis[version]) {
                    gatewayUrl = service.apis[version].gatewayUrl;
                }
                // Take the first part of the basePath and then add the gatewayUrl
                return `/${service.serviceId}/${gatewayUrl}`;
            }
        }
        return service.basePath;
    }

    const hasHomepage = () => {
        return (
            service.homePageUrl !== null &&
            service.homePageUrl !== undefined &&
            service.homePageUrl.length > 0
        );
    }

    const apiVersions = () => {
        let apiVersions = [];
        if (containsVersion()) {
            apiVersions = service.apiVersions.map((version) => {
                // Pre select default version or if only one version exists select that
                let tabStyle = {};
                if (
                    selectedVersion === null &&
                    (service.defaultApiVersion === version || service.apiVersions.length === 1)
                ) {
                    tabStyle = { backgroundColor: 'var(--apiml-surface)' };
                }
                if (selectedVersion === version) {
                    tabStyle = { backgroundColor: 'var(--apiml-surface)' };
                }
                return (
                    <MenuItem
                        key={version}
                        onClick={() => {
                            setSelectedVersion(version)
                        }}
                        value={version}
                        style={tabStyle}
                        data-testid="version"
                    >
                        {version}
                    </MenuItem>
                );
            });
        }
        return apiVersions;
    }

    const av = apiVersions();
    // The catalog summary can already carry the API versions as keys, before service details arrive.
    const registeredVersions = service.apiVersions ?? Object.keys(service.apis ?? {}).filter((key) => key.includes(' v'));
    const singleApiVersion = registeredVersions.length === 1 ? registeredVersions[0] : null;

    const getGraphqlUrl = (apis) => {
        if (!apis || typeof apis !== 'object') {
            return null;
        }
        const apiKey = Object.keys(apis).find((key) => apis[key]?.graphqlUrl);
        return apiKey ? apis[apiKey].graphqlUrl : null;
    };

    const getSwaggerUrl = (apis) => {
        if (!apis || typeof apis !== 'object') {
            return null;
        }
        const apiKey = Object.keys(apis).find((key) => apis[key]?.swaggerUrl);
        return apiKey ? apis[apiKey].swaggerUrl : null;
    };

    const graphqlUrl = getGraphqlUrl(service.apis);
    const swaggerUrl = getSwaggerUrl(service.apis);
    const mcpEnabled = service?.mcp?.enabled === true && graphqlUrl === null;
    const mcpWithSwagger = mcpEnabled && swaggerUrl !== null;
    const showMcpPanel = mcpEnabled && (mcpView === 'mcp' || !mcpWithSwagger);
    let title = 'Swagger';
    if (graphqlUrl) {
        title = 'GraphQL';
    } else if (showMcpPanel) {
        title = 'MCP';
    }
    const showVersionDiv = !graphqlUrl && !showMcpPanel;
    const message = 'The API documentation was retrieved but could not be displayed.';
    const sso = service.ssoAllInstances ? 'supported' : 'not supported';

    // service.apiDoc holds the default version only, so the warning is suppressed while another
    // version - or the version diff - is on screen, where the counts would not describe what is shown.
    const deprecation = useMemo(() => countDeprecatedOperations(service?.apiDoc), [service?.apiDoc]);
    const showsDefaultVersion = selectedVersion === null || selectedVersion === service.defaultApiVersion;
    const deprecationWarning = () => {
        if (isDialogOpen || !showsDefaultVersion || !deprecation?.deprecated) {
            return null;
        }
        const { deprecated, total } = deprecation;
        const operations = deprecated === 1 ? 'operation is' : 'operations are';
        return deprecated === total
            ? `All ${total} ${operations} deprecated in this API version. Check the documentation of the service for a replacement.`
            : `${deprecated} of ${total} ${operations} deprecated in this API version.`;
    };
    const deprecationMessage = deprecationWarning();

    return (
        <>

            <Shield title={message}>
                <div className="serviceTab">
                    <div className="header">
                        <Typography id="service-title" data-testid="service" variant="h4">
                            {service.title}
                        </Typography>
                        {hasHomepage() && (
                            <>
                                {service.status === 'UP' && (
                                    <Tooltip
                                        data-testid="tooltip"
                                        key={service.serviceId}
                                        title="Open Service Homepage"
                                        placement="bottom"
                                    >
                                        <Link data-testid="link" href={service.homePageUrl}>
                                            <strong>Service Homepage</strong>
                                        </Link>
                                    </Tooltip>
                                )}
                                {service.status === 'DOWN' && (
                                    <Tooltip
                                        key={service.serviceId}
                                        title="API Homepage navigation is disabled as the service is not running"
                                        placement="bottom"
                                    >
                                        <Link data-testid="red-homepage" variant="danger">
                                            <strong>Service Homepage</strong>
                                        </Link>
                                    </Tooltip>
                                )}
                            </>
                        )}
                        {deprecationMessage && (
                            <Typography
                                component="output"
                                id="deprecation-warning-text"
                                className="deprecation-warning"
                                data-testid="deprecation-warning"
                                variant="subtitle2"
                            >
                                {deprecationMessage}
                            </Typography>
                        )}
                        <div className="apiInfo-item">
                            <Tooltip
                                key={basePath()}
                                title="The path used by the Gateway to access API endpoints. This can be used to identify a service in client tools like Zowe CLI and Zowe explorer."
                                placement="bottom"
                            >
                                <Typography data-testid="base-path" variant="subtitle2">
                                    <label htmlFor="apiBasePath">API Base Path:</label>
                                    <span id="apiBasePath">{basePath()}</span>
                                </Typography>
                            </Tooltip>
                            <Tooltip
                                key={service.serviceId}
                                title="The identifier for this service"
                                placement="bottom"
                            >
                                <Typography data-testid="service-id" variant="subtitle2">
                                    <label htmlFor="serviceId">Service ID:</label>
                                    <span id="serviceId">{service.serviceId}</span>
                                </Typography>
                            </Tooltip>
                            <Tooltip
                                key={service.ssoAllInstances}
                                title="All the instances of this service claim support of the SSO using Zowe API ML JWT tokens"
                                placement="bottom"
                            >
                                <Typography data-testid="sso" variant="subtitle2">
                                    <label htmlFor="sso">SSO:</label>
                                    <span id="sso">{sso}</span>
                                </Typography>
                            </Tooltip>
                        </div>

                        <Typography data-testid="description" variant="subtitle2" style={{ color: 'black' }}>
                            {service.description}
                        </Typography>
                        <br />
                        <Typography id="swagger-label" className="title1" size="medium" variant="outlined">
                            {title}
                        </Typography>
{mcpWithSwagger && (
                            <div className="mcp-view-toggle" style={{ display: 'flex', alignItems: 'center' }}>
                                <Button
                                    data-testid="mcp-panel-tab"
                                    style={{ backgroundColor: mcpView === 'mcp' ? '#fff' : undefined }}
                                    onClick={() => setMcpView('mcp')}
                                >
                                    MCP
                                </Button>
                                <Button
                                    data-testid="swagger-panel-tab"
                                    style={{ backgroundColor: mcpView === 'swagger' ? '#fff' : undefined }}
                                    onClick={() => setMcpView('swagger')}
                                >
                                    Swagger
                                </Button>
                            </div>
                        )}
                        {showVersionDiv && (av.length > 1 || singleApiVersion) && (
                            <div style={{ display: 'flex', alignItems: 'center' }}>
                                <Typography id="version-label" variant="subtitle2">
                                    Service ID and Version:
                                </Typography>
                                {singleApiVersion && (
                                    <Typography id="single-api-version-label" variant="subtitle2">
                                        {singleApiVersion}
                                    </Typography>
                                )}
                            </div>
                        )}
                    </div>
                    {showVersionDiv && service && av?.length > 1 && (
                        <div id="version-div">
                            <Select
                                displayEmpty
                                id="version-menu"
                                style={{ backgroundColor: 'var(--apiml-surface)', color: 'var(--apiml-accent-dark)' }}
                                value={
                                    selectedVersion
                                        ? selectedVersion
                                        : service.defaultApiVersion
                                }
                                data-testid="version-menu"
                                disableUnderline
                            >
                                {av}
                            </Select>
                            <Button
                                id="compare-button"
                                data-testid="diff-button"
                                style={{ backgroundColor: 'var(--apiml-surface)', color: 'var(--apiml-accent-dark)' }}
                                onClick={() => setIsDialogOpen(true)}
                                key="diff"
                            >
                                <Typography className="version-text">Compare API Versions</Typography>
                            </Button>
                        </div>
                    )}
                    {graphqlUrl !== null && <GraphQLUIApiml graphqlUrl={graphqlUrl} />}
                    {graphqlUrl === null && showMcpPanel && <McpPanel service={service} />}
                    {graphqlUrl === null && !showMcpPanel && !isDialogOpen && (
                        <SwaggerContainer
                            selectedVersion={selectedVersion}
                            filterText={searchParams.get('q') ?? ''}
                            operationMethod={searchParams.get('method')}
                            operationPath={searchParams.get('path')}
                        />
                    )}
                    {graphqlUrl === null && !showMcpPanel && isDialogOpen && containsVersion() && (
                        <ServiceVersionDiffContainer
                            selectedVersion={selectedVersion ?? service.defaultApiVersion}
                            handleDialog={() => setIsDialogOpen(false)}
                            serviceId={service.serviceId}
                            versions={service.apiVersions}
                            isDialogOpen={isDialogOpen}
                        />
                    )}
                </div>
            </Shield>
        </>
    );

}

export default ServiceTab;

