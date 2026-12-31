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

describe('service docs layout guard', () => {
    const serviceCss = read('service.css');
    const legacyCss = read('..', '..', 'components', 'ServiceTab', 'ServiceTab.css');

    it('overrides the legacy 86px offset and 600px narrow-screen width of .serviceTab', () => {
        expect(legacyCss).toContain('width: 600px');
        expect(legacyCss).toContain('margin-left: 86px');
        const start = serviceCss.indexOf('.service-details-content .serviceTab.service-docs {');
        expect(start).toBeGreaterThanOrEqual(0);
        const rule = serviceCss.slice(start, serviceCss.indexOf('}', start) + 1);
        expect(rule).toContain('width: auto');
        expect(rule).toContain('max-width: 100%');
        expect(rule).toContain('margin: 0');
        expect(rule).toContain('overflow-x: auto');
    });
});
