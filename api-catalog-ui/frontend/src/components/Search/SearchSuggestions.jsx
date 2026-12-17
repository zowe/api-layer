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
import { useNavigate } from 'react-router';
import PropTypes from 'prop-types';

/**
 * What answers to what is being typed, under the search bar.
 * <p>
 * The dashboard behind filters itself as before, but a service is usually looked for by one of its endpoints, and
 * an endpoint cannot be a tile: it is a line of a document. These are the answers themselves - a service, or an
 * operation of its API - so that the one being looked for can be opened from here instead of being hunted for
 * among the tiles.
 */
function SearchSuggestions({ searchCriteria, services, searchResults, limit }) {
    const navigate = useNavigate();

    const typed = (searchCriteria ?? '').trim();
    if (typed.length === 0) {
        return null;
    }

    const open = (serviceId) => navigate(`/service/${serviceId}?q=${encodeURIComponent(typed)}`);

    const byServiceId = new Map((services ?? []).map((service) => [service.serviceId, service]));
    const titleOf = (serviceId, fallback) => byServiceId.get(serviceId)?.title ?? fallback ?? serviceId;

    // A service that answers for itself first, then the operations that answered, which is the order the Catalog
    // puts them in. Both are cut to the same number, so a long document cannot push the services off the list.
    const suggestions = (searchResults ?? [])
        .flatMap((result) =>
            result.operations?.length > 0
                ? result.operations.map((operation) => ({
                      key: `${result.serviceId}#${operation.method}#${operation.path}`,
                      serviceId: result.serviceId,
                      title: titleOf(result.serviceId, result.title),
                      operation,
                  }))
                : [
                      {
                          key: result.serviceId,
                          serviceId: result.serviceId,
                          title: titleOf(result.serviceId, result.title),
                      },
                  ]
        )
        .slice(0, limit);

    if (suggestions.length === 0) {
        return null;
    }

    return (
        <ul className="search-suggestions" id="search-suggestions" data-testid="search-suggestions">
            {suggestions.map((suggestion) => (
                <li key={suggestion.key}>
                    <button
                        type="button"
                        className="search-suggestion"
                        onClick={() => open(suggestion.serviceId)}
                        data-testid="search-suggestion"
                    >
                        <Typography variant="body2" className="search-suggestion-service">
                            {suggestion.title}
                        </Typography>
                        {suggestion.operation && (
                            <Typography variant="body2" className="search-suggestion-operation">
                                <span className="search-suggestion-method">
                                    {suggestion.operation.method.toUpperCase()}
                                </span>
                                <span className="search-suggestion-path">{suggestion.operation.path}</span>
                                {suggestion.operation.summary && (
                                    <span className="search-suggestion-summary">{suggestion.operation.summary}</span>
                                )}
                            </Typography>
                        )}
                    </button>
                </li>
            ))}
        </ul>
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
                PropTypes.shape({ path: PropTypes.string, method: PropTypes.string, summary: PropTypes.string })
            ),
        })
    ),
    limit: PropTypes.number,
};

SearchSuggestions.defaultProps = {
    searchCriteria: '',
    services: [],
    searchResults: [],
    limit: 8,
};

export default SearchSuggestions;
