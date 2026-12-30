/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { render, screen } from '@testing-library/react';
import '@testing-library/jest-dom';
import ServiceVersionDiff from './ServiceVersionDiff';

describe('ServiceVersionDiff', () => {
    it('renders the server HTML of the comparison as returned', () => {
        render(
            <ServiceVersionDiff html="<header><h1>Api Change Log</h1></header><div><h2>What's New</h2><ol><li><span>Get a greeting</span></li></ol></div>" />
        );

        const content = screen.getByTestId('compare-content');
        expect(content.querySelector('header > h1')).toHaveTextContent('Api Change Log');
        expect(content.querySelector('h2')).toHaveTextContent("What's New");
        expect(content.querySelector('li > span')).toHaveTextContent('Get a greeting');
        expect(content.textContent).toEqual("Api Change LogWhat's NewGet a greeting");
    });

    it('sanitizes scripts, event handlers and dangerous URLs out of the returned HTML', () => {
        render(
            <ServiceVersionDiff
                html={
                    '<h1>Api Change Log</h1><script>window.__injected = true;</script>' +
                    '<img src="x" onerror="window.__injected = true" />' +
                    `<a href="${'java'}script:alert(1)">bad link</a><p>safe text</p>`
                }
            />
        );

        const content = screen.getByTestId('compare-content');
        expect(content.querySelector('h1')).toHaveTextContent('Api Change Log');
        expect(content.querySelector('script')).toBeNull();
        expect(content.querySelector('img')?.getAttribute('onerror')).toBeNull();
        expect(content.innerHTML).not.toContain('onerror');
        expect(content.innerHTML).not.toContain(['java', 'script:'].join(''));
        expect(content.querySelector('a')?.getAttribute('href')).toBeNull();
        expect(content).toHaveTextContent('safe text');
    });

    it('adds no summary counts of its own', () => {
        render(<ServiceVersionDiff html="<div><ol><li>one</li><li>two</li></ol></div>" />);

        const content = screen.getByTestId('compare-content');
        expect(content.textContent).toEqual('onetwo');
        expect(content.textContent).not.toMatch(/\d+\s*(changes?|breaking)/i);
    });
});
