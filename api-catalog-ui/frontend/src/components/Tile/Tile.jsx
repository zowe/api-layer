/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import {Card, CardActionArea, CardContent, Typography} from '@material-ui/core';
import Brightness1RoundedIcon from '@material-ui/icons/Brightness1Rounded';
import ReportProblemIcon from '@material-ui/icons/ReportProblem';
import HelpOutlineIcon from '@material-ui/icons/HelpOutline';
import {useNavigate} from "react-router";
import { rankOperations } from '../../utils/service-search';

function Tile({service, fetchNewService, searchCriteria, matchingOperations}) {
    const navigate = useNavigate();
    const [bestMatch] = rankOperations(searchCriteria, matchingOperations ?? []);
    const moreMatches = bestMatch ? matchingOperations.length - 1 : 0;
    const getTileStatus = (service) => {
        const unknownIcon = <>
            <HelpOutlineIcon id="unknown" style={{color: 'rgb(51, 56, 64)', fontSize: '12px'}}/>
            Status unknown
        </>;
        if (service === null || service === undefined) {
            return unknownIcon;
        }
        const {status} = service;
        switch (status) {
            case 'UP':
                return <>
                    <Brightness1RoundedIcon data-testid="success-icon" id="success"
                                            style={{color: 'rgb(42, 133, 78)', fontSize: '12px'}}/>
                    The service is running
                </>;
            case 'DOWN':
                return <>
                    <ReportProblemIcon id="danger" data-testid="danger-icon" style={{color: 'rgb(222, 27, 27)', fontSize: '12px'}}/>
                    The service is not running
                </>
            default:
                return unknownIcon;
        }
    };

    const handleClick = () => {
        // What was searched for travels with the link only where the service answered by its endpoints: the
        // document is then shown filtered to the ones that answered. A service found by what it registered - its
        // name, its description - opens its whole document, because the words need not be in any of its
        // operations and a filter that matches nothing would hide all of them.
        const searchedFor = bestMatch ? searchCriteria.trim() : '';
        const tileRoute = searchedFor
            ? `/service/${service.serviceId}?q=${encodeURIComponent(searchedFor)}`
            : `/service/${service.serviceId}`;
        fetchNewService(service.serviceId);
        navigate(tileRoute);
        localStorage.setItem('serviceId', service.serviceId);
    };

    return (
        <Card
            key={service.serviceId}
            className={`grid-tile pop grid-item${bestMatch ? ' grid-tile-with-matches' : ''}`}
            onClick={handleClick}
            data-testid="tile"
        >
            <CardActionArea style={{fontSize: '0.875em', color: 'rgb(88, 96, 110)'}} className="card-action">
                <CardContent style={{fontSize: '0.875em', color: 'rgb(88, 96, 110)'}} className="tile">
                    <div className="tile-ctn">
                        <div className="tile-title">
                            <Typography id="tiles-service-title" variant="subtitle1">
                                {service.title}
                            </Typography>
                        </div>
                        {bestMatch && (
                            <div className="tile-matches" data-testid="tile-matches">
                                <Typography variant="body2" className="tile-match">
                                    <span className="tile-match-method">{bestMatch.method.toUpperCase()}</span>
                                    <span className="tile-match-path" title={bestMatch.path}>{bestMatch.path}</span>
                                    {moreMatches > 0 && (
                                        <span className="tile-match-count">
                                            +{moreMatches} more {moreMatches === 1 ? 'endpoint' : 'endpoints'}
                                        </span>
                                    )}
                                    {bestMatch.summary && (
                                        <span className="tile-match-summary">{bestMatch.summary}</span>
                                    )}
                                </Typography>
                            </div>
                        )}
                        <div className="tile-status-row">
                            <Typography id="tileLabel" className="grid-tile-status">
                                {getTileStatus(service)}
                            </Typography>
                            {service.sso && (
                                <Typography variant="h6" id="grid-tile-sso">
                                    (SSO)
                                </Typography>
                            )}
                            {service.mcp?.enabled && (
                                <Typography variant="h6" id="grid-tile-mcp" data-testid="mcp-chip">
                                    MCP
                                </Typography>
                            )}
                        </div>
                    </div>
                </CardContent>
            </CardActionArea>
        </Card>
    );

}

export default Tile;
