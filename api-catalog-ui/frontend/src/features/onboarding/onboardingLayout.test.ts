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
});
