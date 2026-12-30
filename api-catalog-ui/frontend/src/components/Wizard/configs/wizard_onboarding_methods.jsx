/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import {
    defaultPJE,
    defaultSpring,
    defaultNonJava
} from './wizard_defaults';

/**
 * Define which categories each enabler needs. Properties indentation and multiple can be used here as well.(override)
 *
 * The `id` of each method is the stable identifier the router, the tests and the generated
 * configuration use; the human-readable `text` is a label and may be reworded.
 */
export const enablerData = [
    {
        id: 'plain-java',
        text: 'Plain Java Enabler',
        categories: [
            { name: 'Basic info', nav: 'Basics' },
            { name: 'Description', nav: 'Basics' },
            { name: 'Base URL', nav: 'Basics' },
            { name: 'IP address info', nav: 'IP info' },
            { name: 'Prefer IP address', nav: 'IP info' },
            { name: 'URL' },
            { name: 'Discovery Service URL', indentation: 'discoveryServiceUrls', multiple: true },
            { name: 'Routes', indentation: 'routes', minions: { 'API Info': ['gatewayUrl'] } },
            { name: 'Authentication', indentation: 'authentication' },
            { name: 'API Info', indentation: 'apiInfo', multiple: true },
            { name: 'SSL', indentation: 'ssl' },
        ],
        defaults: defaultPJE,
    },
    {
        id: 'spring',
        text: 'Spring Enabler',
        categories: [
            { name: 'Spring', indentation: 'spring/application', nav: 'Basics' },
            { name: 'Enable', indentation: 'apiml', nav: 'Basics' },
            { name: 'Basic info', indentation: 'apiml/service', nav: 'Basics' },
            { name: 'Description', indentation: 'apiml/service', nav: 'Basics' },
            { name: 'Scheme info', indentation: 'apiml/service' },
            { name: 'Base URL', indentation: 'apiml/service', nav: 'IP & URL' },
            { name: 'IP address info', indentation: 'apiml/service', nav: 'IP & URL' },
            { name: 'URL', indentation: 'apiml/service', nav: 'IP & URL' },
            { name: 'Discovery Service URL', indentation: 'apiml/service/discoveryServiceUrls', multiple: true },
            {
                name: 'Routes',
                indentation: 'apiml/service/routes',
                multiple: true,
                minions: { 'API Info': ['gatewayUrl'] },
            },
            { name: 'API Info', indentation: 'apiml/service/apiInfo', multiple: true },
            { name: 'Authentication', indentation: 'apiml/service/authentication', nav: 'Auth & SSL' },
            { name: 'SSL', indentation: 'apiml/service/ssl', nav: 'Auth & SSL' },
        ],
        defaults: defaultSpring,
    },
    {
        id: 'node-js',
        text: 'Node JS Enabler',
        categories: [
            { name: 'Eureka', indentation: 'eureka', nav: 'Basics' },
            { name: 'Instance', indentation: 'instance', nav: 'Instance' },
            { name: 'Metadata', indentation: 'instance/metadata', nav: 'Instance metadata' },
            { name: 'SSL for Python', indentation: 'ssl', nav: 'SSL' },
        ],
        defaults: defaultNonJava,
    },
    {
        id: 'python',
        text: 'Python Enabler',
        categories: [
            { name: 'Eureka', indentation: 'eureka', nav: 'Basics' },
            { name: 'Instance', indentation: 'instance', nav: 'Instance' },
            { name: 'Metadata', indentation: 'instance/metadata', nav: 'Instance metadata' },
            { name: 'SSL for Python', indentation: 'ssl', nav: 'SSL' },
        ],
        defaults: defaultNonJava,
    },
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
    {
        id: 'direct-eureka',
        text: 'Direct Call to Eureka',
    },
];
