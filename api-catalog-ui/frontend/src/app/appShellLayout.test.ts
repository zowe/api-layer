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

describe('product header layout guard', () => {
    const shellCss = read('app-shell.css');
    const legacyCss = read('..', 'webflow.css');

    it('overrides the legacy header surface and width with a more specific rule', () => {
        // webflow.css is bundled after app-shell.css and styles `.header` (blue background,
        // fixed height, `width: max-content` below 600px). The product header must win at
        // every width, or the sign-in action becomes invisible and narrow screens overflow.
        expect(legacyCss).toMatch(/\.header\s*\{[^}]*background-color:\s*#1d5bbf/);
        const start = shellCss.indexOf('.app-shell .header.apiml-header {');
        expect(start).toBeGreaterThanOrEqual(0);
        const rule = shellCss.slice(start, shellCss.indexOf('}', start) + 1);
        expect(rule).toContain('background: var(--apiml-color-surface)');
        expect(rule).toContain('width: auto');
        expect(rule).toContain('height: auto');
        expect(rule).toContain('padding-right: 0');
    });

    it('gives the header bar and every page the same maximum width and gutter', () => {
        const start = shellCss.indexOf('.apiml-header-bar,\n.apiml-page {');
        expect(start).toBeGreaterThanOrEqual(0);
        const rule = shellCss.slice(start, shellCss.indexOf('}', start) + 1);
        expect(rule).toContain('width: min(var(--apiml-page-max-width), 100% - 2 * var(--apiml-page-gutter))');
        expect(rule).toContain('margin-inline: auto');
        expect(rule).toContain('box-sizing: border-box');
    });

    it.each([
        ['overview', ['..', 'features', 'overview', 'overview.css'], '.overview'],
        ['catalog', ['..', 'features', 'catalog', 'catalog.css'], '.catalog-page'],
        ['service details', ['..', 'features', 'service', 'service.css'], '.service-details-page'],
        ['comparison', ['..', 'features', 'comparison', 'comparison.css'], '.compare-page'],
        ['onboarding', ['..', 'features', 'onboarding', 'onboarding.css'], '.onboarding-page'],
    ])('leaves the width, centring and padding of the %s page to the shared container', (_name, path, selector) => {
        // A page root that sizes or pads itself drifts off the header's left edge again. Rules
        // inside a media query may still re-arrange the page (the narrow service details grid).
        const css = read(...path).replace(/@media[^{]*\{(?:[^{}]*\{[^{}]*\})*[^{}]*\}/g, '');
        const rules = css.match(new RegExp(`(^|\\n)\\${selector} \\{[^}]*\\}`, 'g')) ?? [];
        rules.forEach((rule) => {
            expect(rule).not.toMatch(/(^|\s)(max-)?width\s*:/);
            expect(rule).not.toMatch(/(^|\s)margin(-left|-right|-inline)?\s*:/);
            expect(rule).not.toMatch(/(^|\s)padding(-top|-left|-right|-inline|-block)?\s*:/);
        });
    });

    it('stacks the header into a brand row and a navigation row on phones', () => {
        const phone = shellCss.slice(shellCss.indexOf('@media (max-width: 719px)'));
        expect(phone).toMatch(/\.apiml-header-bar \{[^}]*display: grid/);
        expect(phone).toMatch(/\.apiml-nav \{[^}]*grid-row: 2/);
    });

    it('styles the way back of the detail screens in the shell, where every lazy route finds it', () => {
        // The comparison route does not load service.css, so the link style cannot live there.
        const start = shellCss.indexOf('.apiml-back-link {');
        expect(start).toBeGreaterThanOrEqual(0);
        const rule = shellCss.slice(start, shellCss.indexOf('}', start) + 1);
        expect(rule).toContain('color: var(--apiml-color-primary)');
        expect(rule).toContain('margin-bottom: var(--apiml-space-4)');
    });
});
