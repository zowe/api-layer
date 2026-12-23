/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import React, { Component } from 'react';
import { InputAdornment, TextField } from '@material-ui/core';
import SearchIcon from '@material-ui/icons/Search';
import ClearIcon from '@material-ui/icons/Clear';

export default class SearchCriteria extends Component {

    constructor(props) {
        super(props);
        this.state = {
            criteria: '',
        };
        this.handleCriteriaChange = this.handleCriteriaChange.bind(this);
        this.handleKeyDown = this.handleKeyDown.bind(this);
        this.clearSearch = this.clearSearch.bind(this);
    }

    doSearch() {
        const { doSearch } = this.props;
        const { criteria } = this.state;
        doSearch(criteria);
    }

    handleCriteriaChange(e) {
        this.setState({ criteria: e.currentTarget.value }, () => this.doSearch());
    }

    handleKeyDown(e) {
        // Escape dismisses what the search offers, the way it closes any list a field opens.
        if (e.key === 'Escape') {
            this.clearSearch();
        }
    }

    clearSearch() {
        this.setState({ criteria: '' }, () => this.doSearch());
    }

    render() {
        const { criteria = this.state.criteria, placeholder, ariaExpanded, ariaControls } = this.props;
        const iconSearch = <SearchIcon id="search-icon" />;
        const iconClear = (
            <ClearIcon data-testid="clear-button" className="clear-text-search" onClick={this.clearSearch} />
        );
        const icon = criteria.length > 0 ? iconClear : '';
        // A field that offers a list of what it found is a combobox: it says so, and says whether the list is
        // showing and which list it is, so the list can be reached without seeing it.
        const combobox = ariaControls
            ? {
                  role: 'combobox',
                  'aria-autocomplete': 'list',
                  'aria-expanded': Boolean(ariaExpanded),
                  'aria-controls': ariaControls,
              }
            : {};
        return (
            <TextField
                className="search-bar"
                data-testid="search-bar"
                InputProps={{
                    disableUnderline: true,
                    endAdornment: (
                        <InputAdornment position="end" id="search-input">
                            {icon}
                        </InputAdornment>
                    ),
                    startAdornment: <InputAdornment position="end">{iconSearch}</InputAdornment>,
                }}
                inputProps={{
                    ...combobox,
                    'aria-label': placeholder || 'Search',
                    onKeyDown: this.handleKeyDown,
                }}
                placeholder={placeholder}
                value={criteria}
                onChange={this.handleCriteriaChange}
            />
        );
    }
}
