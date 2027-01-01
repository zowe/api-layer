/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

/**
 * Define which categories each enabler needs. Properties indentation and multiple can be used here as well.(override)
 *
 * The `id` of each method is the stable identifier the router, the tests and the generated
 * configuration use; the human-readable `text` is a label and may be reworded.
 *
 * The "Onboard a new API" wizard offers Static Onboarding only. The Plain Java, Spring, Node JS
 * and Python enabler methods were removed from this configuration (Q9); their enablers and
 * sample applications are still part of the product.
 */
export const enablerData = [
    {
        id: 'static-onboarding',
        text: 'Static Onboarding',
        categories: [
            { name: 'Basic info', nav: 'Basics', inArr: true },
            { name: 'Description', nav: 'Basics', inArr: true },
            { name: 'Service info', nav: 'Basics', inArr: true },
            {
                name: 'URL for Static',
                indentation: 'instanceBaseUrls',
                multiple: true,
                nav: 'URL',
                inArr: true,
            },
            { name: 'URL', nav: 'URL', inArr: true },
            {
                name: 'Routes for Static & Node',
                nav: 'Routes',
                indentation: 'routes',
                multiple: true,
                inArr: true,
                minions: { 'API Info': ['gatewayUrl'] },
            },
            { name: 'Authentication', indentation: 'authentication', inArr: true },
            { name: 'API Info', indentation: 'apiInfo', multiple: true, inArr: true },
        ],
    },
];
