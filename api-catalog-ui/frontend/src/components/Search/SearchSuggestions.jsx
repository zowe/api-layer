/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { Typography } from '@material-ui/core';
import { useState } from 'react';
import { useNavigate } from 'react-router';
import PropTypes from 'prop-types';
import { operationMatchScore, rankOperations, searchTextMatches } from '../../utils/service-search';

const endpointPreviewLimit = 3;

function ServiceSuggestions({ service, open }) {
    const [expanded, setExpanded] = useState(false);
    const { operations, title } = service;
    const visibleOperations = expanded ? operations : operations.slice(0, endpointPreviewLimit);
    const remaining = operations.length - endpointPreviewLimit;
    const endpointLabel = remaining === 1 ? 'endpoint' : 'endpoints';
    const toggleLabel = expanded ? 'Show fewer endpoints' : `Show ${remaining} more ${endpointLabel}`;

    return (
        <li className="search-suggestion-group">
            <button type="button" className="search-suggestion search-suggestion-service" onClick={() => open(service)}>
                {title}
            </button>
            {operations.length > 0 && (
                <ul className="search-suggestion-endpoints">
                    {visibleOperations.map((operation) => (
                        <li key={JSON.stringify([operation.method, operation.path])}>
                            <button
                                type="button"
                                className="search-suggestion"
                                onClick={() => open(service, operation)}
                                data-testid="search-suggestion"
                            >
                                <Typography variant="body2" className="search-suggestion-operation">
                                    <span className="search-suggestion-method">{operation.method.toUpperCase()}</span>
                                    <span className="search-suggestion-path">{operation.path}</span>
                                    {operation.summary && (
                                        <span className="search-suggestion-summary">{operation.summary}</span>
                                    )}
                                </Typography>
                            </button>
                        </li>
                    ))}
                </ul>
            )}
            {remaining > 0 && (
                <button
                    type="button"
                    className="search-results-more"
                    aria-expanded={expanded}
                    onClick={() => setExpanded(!expanded)}
                >
                    {toggleLabel}
                </button>
            )}
        </li>
    );
}

function SearchSuggestions({ searchCriteria, services, searchResults, limit, onClear }) {
    const navigate = useNavigate();
    const [expandedQuery, setExpandedQuery] = useState('');
    const typed = (searchCriteria ?? '').trim();
    if (!typed) return null;

    const open = ({ serviceId, operations = [] }, operation) => {
        const query = new URLSearchParams();
        // The service is shown filtered to what answered only where its endpoints answered: a service found by
        // its name or its description opens its whole document, since those words need not be in any operation.
        if (operations.length > 0) {
            query.set('q', typed);
        }
        if (operation) {
            query.set('method', operation.method);
            query.set('path', operation.path);
        }
        const parameters = query.toString();
        const target = parameters ? `/service/${serviceId}?${parameters}` : `/service/${serviceId}`;
        void navigate(target);
    };

    const servicesById = new Map(services.map((service) => [service.serviceId, { ...service, operations: [] }]));
    searchResults.forEach(({ serviceId, title, operations }) => {
        servicesById.set(serviceId, {
            serviceId,
            title: servicesById.get(serviceId)?.title ?? title ?? serviceId,
            operations: rankOperations(typed, operations ?? []),
        });
    });

    const score = ({ serviceId, title, operations }) => {
        if (searchTextMatches(typed, `${serviceId} ${title}`)) return 3;
        return operations.length ? operationMatchScore(typed, operations[0]) : 0;
    };
    const groups = [...servicesById.values()].sort((a, b) => score(b) - score(a));
    if (groups.length === 0) return null;

    const allServicesVisible = expandedQuery === typed;
    const visibleGroups = allServicesVisible ? groups : groups.slice(0, limit);

    return (
        <section
            className="search-suggestions"
            id="search-suggestions"
            data-testid="search-suggestions"
            aria-label="Search results"
            aria-live="polite"
        >
            {onClear && (
                <header className="search-suggestions-header">
                    <span>Search results</span>
                    <button type="button" className="search-results-clear" onClick={onClear}>
                        Clear search
                    </button>
                </header>
            )}
            <ul className="search-suggestions-list">
                {visibleGroups.map((service) => (
                    <ServiceSuggestions
                        key={JSON.stringify([typed, service.serviceId])}
                        service={service}
                        open={open}
                    />
                ))}
                {!allServicesVisible && groups.length > limit && (
                    <li>
                        <button type="button" className="search-results-more" onClick={() => setExpandedQuery(typed)}>
                            Show more services
                        </button>
                    </li>
                )}
            </ul>
        </section>
    );
}

SearchSuggestions.propTypes = {
    searchCriteria: PropTypes.string,
    services: PropTypes.arrayOf(PropTypes.shape({ serviceId: PropTypes.string, title: PropTypes.string })),
    searchResults: PropTypes.arrayOf(
        PropTypes.shape({
            serviceId: PropTypes.string,
            title: PropTypes.string,
            operations: PropTypes.arrayOf(
                PropTypes.shape({ path: PropTypes.string, method: PropTypes.string, summary: PropTypes.string }),
            ),
        }),
    ),
    limit: PropTypes.number,
    onClear: PropTypes.func,
};

SearchSuggestions.defaultProps = {
    searchCriteria: '',
    services: [],
    searchResults: [],
    limit: 8,
};

export default SearchSuggestions;
