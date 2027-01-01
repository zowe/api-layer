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
 * Define which categories each enabler needs; `nav` names the wizard step a category is shown on. Properties indentation and multiple can be used here as well.(override)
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
            { name: 'Basic info', nav: 'Service', inArr: true },
            { name: 'Description', nav: 'Service', inArr: true },
            { name: 'Service info', nav: 'Service', inArr: true },
            {
                name: 'URL for Static',
                indentation: 'instanceBaseUrls',
                multiple: true,
                nav: 'Service',
                inArr: true,
            },
            { name: 'URL', nav: 'Service', inArr: true },
            {
                name: 'Routes for Static & Node',
                nav: 'Routes & APIs',
                indentation: 'routes',
                multiple: true,
                inArr: true,
                minions: { 'API Info': ['gatewayUrl'] },
            },
            { name: 'Authentication', indentation: 'authentication', inArr: true },
            // The category order is the key order of the generated YAML; the step groups API Info with its route.
            { name: 'API Info', nav: 'Routes & APIs', indentation: 'apiInfo', multiple: true, inArr: true },
        ],
    },
];
