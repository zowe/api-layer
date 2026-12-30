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

describe('built index startup fallback', () => {
    const html = readFileSync(join(__dirname, '..', '..', 'index.html'), 'utf8');

    it('keeps the application title and the module entry', () => {
        expect(html).toContain('<title>API Catalog</title>');
        expect(html).toContain('<div id="root">');
        expect(html).toContain('src="/src/index.jsx"');
    });

    it('shows a no-JavaScript message with a recovery link', () => {
        const noscript = html.slice(html.indexOf('<noscript>'), html.indexOf('</noscript>'));
        expect(noscript).toContain('needs JavaScript');
        expect(noscript).toContain('href="/apicatalog/ui/v1/"');
    });

    it('shows accessible startup text and a recovery link inside the root element while the bundle loads', () => {
        const root = html.slice(html.indexOf('<div id="root">'), html.indexOf('</div>', html.indexOf('app-startup')));
        expect(root).toContain('id="app-startup"');
        expect(root).toContain('role="status"');
        expect(root).toContain('Loading the API Catalog');
        expect(root).toContain('reload the API Catalog');
        expect(root).toContain('href="/apicatalog/ui/v1/"');
    });
});
