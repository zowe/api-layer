/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import * as enzyme from 'enzyme';
import SearchCriteria from './SearchCriteria';

describe('>>> Search bar component tests', () => {
    it('should render all fields with initial state', () => {
        const wrapper = enzyme.shallow(<SearchCriteria />);
        expect(wrapper.find('.header')).toBeDefined();
        expect(wrapper.find('.search-bar')).toBeDefined();
        expect(wrapper.find('.clear-text-search')).toBeDefined();
        expect(wrapper.find('IconSearch')).toBeDefined();
        expect(wrapper.find('IconClear')).toBeDefined();
        expect(wrapper.find('TextInput')).toBeDefined();
    });

    it('should clear search criteria', () => {
        let searchedText = 'somethingBefore';
        const wrapper = enzyme.shallow(<SearchCriteria doSearch={(criteria) => {searchedText = criteria}} />);
        wrapper.setState({ criteria: 'foo' });
        const instance = wrapper.instance();
        instance.clearSearch();
        expect(wrapper.state().criteria).toEqual('');
        expect(searchedText).toEqual('');
    });

    it('should handle search criteria', () => {
        let searchedText = '';
        const wrapper = enzyme.shallow(<SearchCriteria doSearch={(criteria) => {searchedText = criteria}} />);
        wrapper.setState({ criteria: '' });
        const instance = wrapper.instance();
        const e = {
            currentTarget: {
                value: 'foo',
            },
        };
        instance.handleCriteriaChange(e);
        expect(wrapper.state().criteria).toEqual('foo');
        expect(searchedText).toEqual('foo');
    });

    it('should clear the search when Escape is pressed', () => {
        let searchedText = 'something';
        const wrapper = enzyme.shallow(<SearchCriteria doSearch={(criteria) => {searchedText = criteria}} />);
        wrapper.setState({ criteria: 'foo' });

        wrapper.instance().handleKeyDown({ key: 'Escape' });

        expect(wrapper.state().criteria).toEqual('');
        expect(searchedText).toEqual('');
    });

    it('should leave the search alone for any other key', () => {
        let searchedText = 'something';
        const wrapper = enzyme.shallow(<SearchCriteria doSearch={(criteria) => {searchedText = criteria}} />);
        wrapper.setState({ criteria: 'foo' });

        wrapper.instance().handleKeyDown({ key: 'Enter' });

        expect(wrapper.state().criteria).toEqual('foo');
        expect(searchedText).toEqual('something');
    });

    it('should say that it offers a list of what it found, when it is given one', () => {
        const wrapper = enzyme.shallow(
            <SearchCriteria criteria="foo" ariaControls="search-suggestions" ariaExpanded />
        );

        expect(wrapper.find('.search-bar').prop('inputProps')).toMatchObject({
            role: 'combobox',
            'aria-autocomplete': 'list',
            'aria-expanded': true,
            'aria-controls': 'search-suggestions',
        });
    });

    it('should not claim to offer a list where it offers none', () => {
        const wrapper = enzyme.shallow(<SearchCriteria criteria="foo" />);

        expect(wrapper.find('.search-bar').prop('inputProps')).not.toHaveProperty('role');
    });

});
