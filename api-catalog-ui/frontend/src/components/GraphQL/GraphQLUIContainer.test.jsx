/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { render } from '@testing-library/react';
import '@testing-library/jest-dom';
import GraphQLUIApiml from './GraphQLUIApiml';

describe('GraphQLUI Container', () => {
    let container;

    // mock codemirror getBoundingClientRect()
    document.createRange = () => {
        const range = new Range();
        range.getBoundingClientRect = jest.fn();
        range.getClientRects = jest.fn(() => ({
            item: () => null,
            length: 0,
        }));
        return range;
    };

    beforeEach(() => {
        container = render(<GraphQLUIApiml graphqlUrl="http://localhost:4000/graphql" />);
    });

    it('should render the container', () => {
        expect(container).not.toBeNull();
    });
});
