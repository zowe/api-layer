/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { readdirSync, readFileSync } from 'fs';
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

    it.each([
        ['--apiml-space-1', '4px'],
        ['--apiml-space-2', '8px'],
        ['--apiml-space-3', '12px'],
        ['--apiml-space-4', '16px'],
        ['--apiml-space-5', '24px'],
        ['--apiml-space-6', '32px'],
        ['--apiml-page-max-width', '1140px'],
        ['--apiml-page-gutter', '24px'],
        ['--apiml-control-height', '40px'],
    ])('defines the layout value for %s', (name, expected) => {
        expect(tokenValue(name)).toEqual(expected);
    });

    it('narrows the gutter and enlarges the controls on phones', () => {
        const phone = tokensCss.slice(tokensCss.indexOf('@media (max-width: 719px)'));

        expect(phone).toContain('--apiml-page-gutter: 16px;');
        expect(phone).toContain('--apiml-control-height: 44px;');
    });

    it('uses only defined tokens in the shell and feature stylesheets', () => {
        // An undefined custom property silently falls back (or to nothing), which is how the
        // screens drifted onto slightly different borders, text colours and gaps.
        const defined = new Set((tokensCss.match(/--apiml-[a-z0-9-]+(?=:)/g) ?? []) as string[]);
        const featuresDir = join(__dirname, '..', 'features');
        const stylesheets = [
            join(__dirname, 'app-shell.css'),
            ...readdirSync(featuresDir).flatMap((feature) =>
                readdirSync(join(featuresDir, feature))
                    .filter((file) => file.endsWith('.css'))
                    .map((file) => join(featuresDir, feature, file))
            ),
        ];

        expect(stylesheets.length).toBeGreaterThanOrEqual(8);
        stylesheets.forEach((stylesheet) => {
            const used = readFileSync(stylesheet, 'utf8').match(/var\(\s*--[a-z0-9-]+/g) ?? [];
            const undefinedTokens = used.map((use) => use.replace(/var\(\s*/, '')).filter((name) => !defined.has(name));
            expect({ stylesheet, undefinedTokens }).toEqual({ stylesheet, undefinedTokens: [] });
        });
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
