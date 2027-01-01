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

    /** The rule that starts a line with exactly this selector (not a longer selector ending with it). */
    function rule(selector: string): string {
        const start = css.indexOf(`\n${selector} {`);
        expect(start).toBeGreaterThanOrEqual(0);
        return css.slice(start, css.indexOf('}', start) + 1);
    }

    function media(query: string): string {
        const start = css.indexOf(`@media ${query} {`);
        expect(start).toBeGreaterThanOrEqual(0);
        const next = css.indexOf('@media', start + 1);
        return css.slice(start, next === -1 ? undefined : next);
    }

    it('sizes form controls with border-box so 100% width inputs stay inside narrow screens', () => {
        expect(rule('.onboarding-page input,\n.onboarding-page select,\n.onboarding-page textarea')).toContain(
            'box-sizing: border-box'
        );
    });

    it('wraps long field paths and addresses instead of widening the page', () => {
        expect(rule('.onboarding-warning code')).toContain('overflow-wrap: anywhere');
        expect(rule('.onboarding-address')).toContain('overflow-wrap: anywhere');
        expect(rule('.onboarding-yaml')).toContain('overflow: auto');
    });

    it('leaves the page width and gutter to the shared page container', () => {
        const page = rule('.onboarding-page');
        expect(page).not.toMatch(/(max-)?width\s*:/);
        expect(page).not.toMatch(/margin\s*:/);
        expect(page).not.toMatch(/padding\s*:/);
    });

    it('puts the preview beside the form on wide screens and below it on narrow ones', () => {
        expect(rule('.onboarding-layout')).toContain('grid-template-columns: minmax(0, 3fr) minmax(0, 2fr)');
        expect(rule('.onboarding-aside')).toContain('position: sticky');
        const narrow = media('(max-width: 899px)');
        expect(narrow).toContain('grid-template-columns: minmax(0, 1fr)');
        expect(narrow).toContain('position: static');
        // The heading action that jumps to the preview only exists where the preview is below the form.
        expect(rule('.onboarding-page .onboarding-preview-jump')).toContain('display: none');
        expect(narrow).toContain('display: inline-flex');
    });

    it('keeps the file input reachable by keyboard while it is visually hidden', () => {
        const hidden = rule('.onboarding-visually-hidden');
        expect(hidden).toContain('clip-path: inset(50%)');
        expect(hidden).not.toContain('display: none');
        expect(css).toContain('.onboarding-import-input:focus-visible + .onboarding-import-label');
    });

    it('gives phones 16px controls and 44px targets', () => {
        const phone = media('(max-width: 719px)');
        expect(phone).toContain('font-size: 16px');
        expect(phone).toContain('min-height: 44px');
        // The stepper collapses to numbers; the step heading names the current step.
        expect(phone).toContain('.onboarding-step-label {');
    });

    it('keeps the step buttons on their own look instead of a page-wide button rule', () => {
        expect(rule('.onboarding-page .onboarding-stepper button')).toContain('background: transparent');
        expect(css).not.toMatch(/(^|\n)\.onboarding-page button \{/);
    });
});
