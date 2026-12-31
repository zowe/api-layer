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
});
