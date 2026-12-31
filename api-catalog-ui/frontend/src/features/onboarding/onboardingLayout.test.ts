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

describe('onboarding layout guard', () => {
    const css = readFileSync(join(__dirname, 'onboarding.css'), 'utf8');

    it('sizes form controls with border-box so 100% width inputs stay inside narrow screens', () => {
        const start = css.indexOf('.onboarding-page input,\n.onboarding-page select,\n.onboarding-page textarea {');
        expect(start).toBeGreaterThanOrEqual(0);
        const rule = css.slice(start, css.indexOf('}', start) + 1);
        expect(rule).toContain('box-sizing: border-box');
    });

    it('wraps long field paths in the unsupported-fields warning on narrow screens', () => {
        const start = css.indexOf('.onboarding-warning code {');
        expect(start).toBeGreaterThanOrEqual(0);
        const rule = css.slice(start, css.indexOf('}', start) + 1);
        expect(rule).toContain('overflow-wrap: anywhere');
    });

    it('lays the six integration methods out as an even grid: three, two, then one column', () => {
        const start = css.indexOf('.onboarding-page .onboarding-methods {');
        expect(start).toBeGreaterThanOrEqual(0);
        const rule = css.slice(start, css.indexOf('}', start) + 1);
        expect(rule).toContain('grid-template-columns: repeat(3, minmax(0, 1fr))');
        expect(rule).not.toContain('auto-fit');

        const tablet = css.slice(css.indexOf('@media (max-width: 959px)'), css.indexOf('@media (max-width: 719px)'));
        expect(tablet).toContain('grid-template-columns: repeat(2, minmax(0, 1fr))');
        const phone = css.slice(css.indexOf('@media (max-width: 719px)'));
        expect(phone).toContain('grid-template-columns: minmax(0, 1fr)');
    });

    it('leaves the page width and gutter to the shared page container', () => {
        const start = css.indexOf('.onboarding-page {');
        const rule = css.slice(start, css.indexOf('}', start) + 1);
        expect(rule).not.toMatch(/(max-)?width\s*:/);
        expect(rule).not.toMatch(/margin\s*:/);
        expect(rule).not.toMatch(/padding\s*:/);
    });

    it('keeps the step buttons on their own look instead of the page-wide primary button', () => {
        // `.onboarding-page button` comes later with the same specificity as a bare
        // `.onboarding-stepper button`, which painted every step as a primary action.
        const start = css.indexOf('.onboarding-page .onboarding-stepper button {');
        expect(start).toBeGreaterThanOrEqual(0);
        const rule = css.slice(start, css.indexOf('}', start) + 1);
        expect(rule).toContain('background: var(--apiml-color-surface)');
        expect(css).not.toMatch(/(^|\n)\.onboarding-stepper button \{/);
    });
});
