/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { readFileSync } from 'fs';
import { join } from 'path';

function read(...parts: string[]): string {
    return readFileSync(join(__dirname, ...parts), 'utf8');
}

describe('legacy stylesheet leak guard', () => {
    const stripComments = (css: string) => css.replace(/\/\*[\s\S]*?\*\//g, '');

    it('scopes the element rules of the change log to the change log', () => {
        // Unscoped `ol>li`, `ul` and `ul>li` rules gave every list in the application the margins
        // of the server-rendered change log (the onboarding steps sat 24px off the page edge).
        const css = stripComments(read('..', 'components', 'ServiceVersionDiff', 'ServiceVersionDiff.css'));
        const selectors = (css.match(/[^{}]+(?=\{)/g) ?? []).flatMap((list) => list.split(',').map((s) => s.trim()));

        expect(selectors.length).toBeGreaterThan(10);
        expect(selectors.filter((selector) => /^(hr|ol|ul|li|s|del)\b/.test(selector))).toEqual([]);
        expect(css).toContain('.api-diff-content ol>li');
    });

    it('no longer sizes the Manage APIs menu items with the retired dashboard button rule', () => {
        // `height: 2em` on these ids collapsed the two text lines of each menu item onto each other.
        const css = stripComments(read('..', 'components', 'Dashboard', 'Dashboard.css'));

        expect(css).not.toMatch(/#(refresh-api-button|onboard-wizard-button)\b/);
    });
});
