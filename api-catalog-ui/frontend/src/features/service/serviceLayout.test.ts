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

function ruleBlock(css: string, selector: string): string {
    const start = css.indexOf(`${selector} {`);
    expect(start).toBeGreaterThanOrEqual(0);
    return css.slice(start, css.indexOf('}', start) + 1);
}

describe('service details layout guard', () => {
    const serviceCss = read('service.css');
    const legacyServiceTabCss = read('..', '..', 'components', 'ServiceTab', 'ServiceTab.css');
    const legacyDetailPageCss = read('..', '..', 'components', 'DetailPage', 'DetailPage.css');
    const legacySwaggerCss = read('..', '..', 'components', 'Swagger', 'Swagger.css');
    const legacyFooterCss = read('..', '..', 'components', 'Footer', 'footer.css');

    it('no longer ships the legacy offsets that pushed the docs panel, the title and the back link off the grid', () => {
        // ServiceTab.css offset the panel by 86px and forced `width: 600px` below 600px.
        expect(legacyServiceTabCss).not.toContain('width: 600px');
        expect(legacyServiceTabCss).not.toContain('margin-left: 86px');
        expect(legacyServiceTabCss).not.toMatch(/#(swagger-label|version-label|version-menu|compare-button)\b/);
        // DetailPage.css offset the back link by 56px and the title by 85px, and narrowed the description.
        expect(legacyDetailPageCss).not.toMatch(/#(go-back-button|title|description)\b/);
        // footer.css pushed the version line 45% to the right of the details column.
        expect(legacyFooterCss).not.toContain('margin-left: 45%');
    });

    it('keeps Swagger UI on the docs panel edge instead of indenting it a second time', () => {
        expect(ruleBlock(legacySwaggerCss, '#swaggerContainer')).toContain('padding: 0');
        const wrapper = ruleBlock(legacySwaggerCss, '.swagger-ui .wrapper');
        expect(wrapper).toContain('margin: 0;');
        expect(wrapper).toContain('padding: 0;');
    });

    it('drops the Swagger UI rules the Explorer layout replaces (E8)', () => {
        // The 500px description width, the 230px select minimum and the pseudo content that put a
        // version-colon label on the document format badge mislabelled the format and overflowed phones.
        expect(legacySwaggerCss).not.toContain('width: 500px');
        expect(legacySwaggerCss).not.toMatch(/\.opblock-body select \{[^}]*min-width: 230px/);
        expect(legacySwaggerCss).not.toContain('API Version');
        // The default layout's topbar and download-url rules have no element to style any more.
        expect(legacySwaggerCss).not.toContain('.topbar');
        expect(legacySwaggerCss).not.toContain('download-url');
        // Positional id-chains into the default layout DOM break as soon as the layout changes.
        expect(legacySwaggerCss).not.toMatch(/#swaggerContainer > div > div:nth-child/);
        // The operation filter bar and the info block belong to the Explorer header and its own
        // search field now; the docs panel no longer restyles them.
        expect(serviceCss).not.toContain('.service-docs .swagger-ui');
    });

    it('keeps the docs panel inside its column and scrolls wide content inside the panel', () => {
        const rule = ruleBlock(serviceCss, '.service-details-content .serviceTab.service-docs');
        expect(rule).toContain('width: auto');
        expect(rule).toContain('max-width: 100%');
        expect(rule).toContain('min-width: 0');
        expect(rule).toContain('margin: 0');
        expect(rule).toContain('overflow-x: auto');
    });

    it('offers the service list as a Switch service popover at every width, giving the docs the full page', () => {
        expect(ruleBlock(serviceCss, '.service-details-layout')).toContain('display: contents');
        expect(serviceCss).not.toContain('grid-template-columns: 16rem minmax(0, 1fr)');
        expect(serviceCss).not.toContain('@media (max-width: 959px)');
        expect(ruleBlock(serviceCss, '.service-sidebar-toggle')).toContain('display: inline-flex');
        expect(ruleBlock(serviceCss, '.service-sidebar-body')).toContain('display: none');

        const open = ruleBlock(serviceCss, '.service-sidebar.is-open .service-sidebar-body');
        expect(open).toContain('display: flex');
        expect(open).toContain('position: absolute');
    });

    it('folds the service facts below 720px', () => {
        const phone = serviceCss.slice(serviceCss.indexOf('@media (max-width: 719px)'));
        expect(phone).toMatch(/\.service-facts-toggle \{[^}]*display: flex/);
        expect(phone).toMatch(/\.service-facts \.service-meta \{[^}]*display: none/);
        expect(phone).toMatch(/\.service-facts\.is-open \.service-meta \{[^}]*display: grid/);
    });
});
