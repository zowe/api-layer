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

    it('keeps the catalog actions in the page flow instead of overlaying the product header', () => {
        // The wrapper adds no box of its own (`display: contents`): the menu takes the right end of
        // the title row, the refresh result and errors take full rows below it.
        const rule = ruleBlock(catalogCss, '.catalog-actions');

        expect(rule).toContain('display: contents');
        expect(rule).not.toMatch(/(^|\s)float\s*:/);
        expect(rule).not.toMatch(/margin[^:]*:\s*-/);
        expect(rule).not.toMatch(/position\s*:\s*(absolute|fixed|sticky)/);
        expect(rule).not.toMatch(/z-index\s*:/);
    });

    it('puts the heading, the result count and the Manage APIs menu on one title row', () => {
        const header = ruleBlock(catalogCss, '.catalog-header');
        expect(header).toContain('display: grid');
        expect(header).toContain('grid-template-columns: auto minmax(0, 1fr) auto');

        const menu = ruleBlock(catalogCss, '.catalog-actions > .manage-apis');
        expect(menu).toContain('grid-column: 3');
        expect(menu).toContain('grid-row: 1');
        expect(menu).toContain('justify-self: end');

        // Everything else the actions render (results, pending changes, errors) spans the page.
        expect(ruleBlock(catalogCss, '.catalog-actions > :not(.manage-apis)')).toContain('grid-column: 1 / -1');
        // The menu hangs off the right edge of the page, so it must open towards the page.
        const dropdown = ruleBlock(catalogCss, '.manage-apis-menu');
        expect(dropdown).toContain('right: 0');
        expect(dropdown).not.toMatch(/(^|\s)left\s*:/);
    });

    it('gives the service ID, the group, the status and SSO their own fixed columns', () => {
        expect(ruleBlock(catalogCss, '.catalog-table')).toContain('table-layout: fixed');
        ['.catalog-col-id', '.catalog-col-group', '.catalog-col-status', '.catalog-col-sso'].forEach((column) => {
            expect(ruleBlock(catalogCss, column)).toMatch(/width:\s*\d+%/);
        });
    });

    it('sizes the filter controls from the shared control height so they share one baseline', () => {
        const controls = ruleBlock(catalogCss, ".catalog-field input[type='search'],\n.catalog-field select");
        expect(controls).toContain('height: var(--apiml-control-height)');
        expect(controls).toContain('box-sizing: border-box');
        expect(ruleBlock(catalogCss, '.catalog-field-checkbox')).toContain('height: var(--apiml-control-height)');
    });

    it('turns the rows into a grid below 960px and into cards below 720px', () => {
        const tablet = catalogCss.slice(catalogCss.indexOf('@media (max-width: 959px)'));
        expect(tablet).toMatch(/\.catalog-table tr \{[^}]*display: grid/);
        const phone = catalogCss.slice(catalogCss.indexOf('@media (max-width: 719px)'));
        expect(phone).toMatch(/\.catalog-table tbody \.catalog-col-sso::before \{[^}]*content: 'SSO: '/);
    });

    it('no longer ships the legacy negative-margin float that pulled the catalog actions into the header', () => {
        expect(legacyDashboardCss).not.toContain('#dash-buttons');
    });
});
