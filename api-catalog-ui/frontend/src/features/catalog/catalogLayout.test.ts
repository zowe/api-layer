/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

// Layout guard for the catalog page action bar: it must stay in the page flow (see F1).

import { readFileSync } from 'fs';
import { join } from 'path';

function read(...parts: string[]): string {
    return readFileSync(join(__dirname, ...parts), 'utf8');
}

function ruleBlock(css: string, selector: string): string {
    const start = css.indexOf(`${selector} {`);
    expect(start).toBeGreaterThanOrEqual(0);
    return css.slice(start, css.indexOf('}', start) + 1);
}

describe('catalog page layout guard', () => {
    const catalogCss = read('catalog.css');
    const legacyDashboardCss = read('..', '..', 'components', 'Dashboard', 'Dashboard.css');

    it('lays the catalog actions bar out in the page flow instead of overlaying the product header', () => {
        const rule = ruleBlock(catalogCss, '.catalog-actions');

        expect(rule).toContain('display: flex');
        expect(rule).not.toMatch(/(^|\s)float\s*:/);
        expect(rule).not.toMatch(/margin[^:]*:\s*-/);
        expect(rule).not.toMatch(/position\s*:\s*(absolute|fixed|sticky)/);
        expect(rule).not.toMatch(/z-index\s*:/);
    });

    it('no longer ships the legacy negative-margin float that pulled the catalog actions into the header', () => {
        expect(legacyDashboardCss).not.toContain('#dash-buttons');
    });
});
