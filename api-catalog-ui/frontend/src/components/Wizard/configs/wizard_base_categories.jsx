/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { wizRegex } from './wizard_regex_restrictions';

/**
 * `question` is the short field label and `tooltip` the hint under the field (with an example).
 */
export const baseCategories = [
    {
        text: 'Basic info',
        content: {
            serviceId: {
                value: '',
                question: 'Service ID',
                maxLength: 40,
                lowercase: true,
                tooltip: 'Lowercase, up to 40 characters. Used in the gateway path. Example: sampleservice',
            },
            title: {
                value: '',
                question: 'Display name',
                tooltip: 'Shown in the API Catalog. Example: Hello API ML',
            },
        },
    },
    {
        text: 'Description',
        content: {
            description: {
                value: '',
                question: 'Description',
                type: 'textarea',
                tooltip: 'What someone can do with this API. Example: Sample API ML REST Service.',
            },
        },
    },
    {
        text: 'URL',
        content: {
            homePageRelativeUrl: {
                value: '',
                question: 'Home page path',
                optional: true,
                regexRestriction: [wizRegex.validRelativeUrl],
                tooltip: 'A landing page other services can link to. Example: /home',
            },
            statusPageRelativeUrl: {
                value: '',
                question: 'Status page path',
                optional: true,
                regexRestriction: [wizRegex.validRelativeUrl],
                tooltip: 'Example: /application/info',
            },
            healthCheckRelativeUrl: {
                value: '',
                question: 'Health check path',
                optional: true,
                regexRestriction: [wizRegex.validRelativeUrl],
                tooltip: 'Example: /application/health',
            },
        },
    },
    {
        text: 'Authentication',
        content: {
            scheme: {
                value: 'bypass',
                question: 'Authentication scheme',
                options: ['bypass', 'zoweJwt', 'httpBasicPassTicket', 'zosmf', 'x509'],
            },
            applid: {
                value: '',
                question: 'Application ID (APPLID)',
                dependencies: { scheme: 'httpBasicPassTicket' },
                tooltip: 'The APPLID the PassTicket is generated for. Example: ZOWEAPPL',
            },
            headers: {
                value: 'X-Certificate-Public',
                question: 'Certificate header',
                dependencies: { scheme: 'x509' },
                options: ['X-Certificate-Public', 'X-Certificate-DistinguishedName', 'X-Certificate-CommonName'],
                tooltip: 'The client certificate information the gateway sends to the service.',
            },
        },
        helpUrl: {
            title: 'More about service authentication schemes',
            link: 'https://docs.zowe.org/stable/extend/extend-apiml/onboard-plain-java-enabler/#api-catalog-information',
        },
    },
    {
        text: 'API Info',
        content: {
            apiId: {
                value: '',
                question: 'API ID',
                tooltip: 'Unique in the API Mediation Layer. Example: zowe.apiml.sampleservice',
            },
            version: {
                value: '',
                question: 'API version',
                tooltip: 'Semantic version. Example: 1.0.0',
                regexRestriction: [wizRegex.version],
            },
            gatewayUrl: {
                value: '',
                question: 'Gateway path',
                tooltip: 'Format: /api/vX, Example: /api/v1',
                regexRestriction: [wizRegex.gatewayUrl],
            },
            swaggerUrl: {
                value: '',
                question: 'OpenAPI document URL',
                optional: true,
                tooltip: 'Where the API document is available. Example: https://localhost:10012/sampleservice/api-doc',
            },
            documentationUrl: {
                value: '',
                question: 'Documentation URL',
                optional: true,
                tooltip: 'Example: https://www.zowe.org',
            },
        },
    },
];
