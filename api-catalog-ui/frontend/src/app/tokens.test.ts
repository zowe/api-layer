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

const tokensCss = readFileSync(join(__dirname, 'tokens.css'), 'utf8');
const indexCss = readFileSync(join(__dirname, '..', 'index.css'), 'utf8');

function tokenValue(name: string): string | undefined {
    const match = new RegExp(`${name}:\\s*([^;]+);`).exec(tokensCss);
    return match?.[1].trim();
}

describe('design tokens', () => {
    it.each([
        ['--apiml-color-navy', '#102f60'],
        ['--apiml-color-primary', '#155bc7'],
        ['--apiml-color-background', '#f4f7fb'],
        ['--apiml-color-surface', '#ffffff'],
    ])('defines the brief palette value for %s', (name, expected) => {
        expect(tokenValue(name)).toEqual(expected);
    });

    it('defines every token inside :root with a non-empty value', () => {
        const declarations = tokensCss.match(/--apiml-[a-z0-9-]+:/g) ?? [];

        expect(tokensCss).toContain(':root {');
        expect(declarations.length).toBeGreaterThanOrEqual(20);
        declarations.forEach((declaration) => {
            expect(tokenValue(declaration.slice(0, -1))).toBeTruthy();
        });
    });

    it('loads the tokens from the application stylesheet before any other rule', () => {
        expect(indexCss).toContain('@import "../src/app/tokens.css";');
        expect(indexCss.indexOf('tokens.css')).toBeLessThan(indexCss.indexOf('components/App/App.css'));
    });
});
