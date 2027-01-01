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
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router';
import '@testing-library/jest-dom';
import OnboardingPage from './OnboardingPage';
import type { OnboardingApi, StaticSaveResult } from './api';
import { clearPendingStaticChanges, getPendingStaticChanges } from '../catalog/manageApis';

const FIXTURES = join(__dirname, '..', '..', '..', 'cypress', 'fixtures', 'enabler-test-files');

function fixtureFile(name: string): File {
    return new File([readFileSync(join(FIXTURES, name), 'utf8')], name, { type: 'application/yaml' });
}

function LocationProbe() {
    const location = useLocation();
    return <div data-testid="location">{`${location.pathname}${location.search}`}</div>;
}

function fakeApi(overrides: Partial<OnboardingApi> = {}) {
    const api = {
        checkAuthorization: jest.fn().mockResolvedValue({ granted: true }),
        generateStaticDefinition: jest.fn().mockResolvedValue({ status: 'created', statusCode: 201 }),
        overrideStaticDefinition: jest.fn().mockResolvedValue({ status: 'created', statusCode: 201 }),
        ...overrides,
    };
    return api;
}

function renderPage(api: OnboardingApi = fakeApi(), entry = '/onboarding') {
    const result = render(
        <MemoryRouter initialEntries={[entry]}>
            <Routes>
                <Route
                    path="/onboarding"
                    element={
                        <>
                            <OnboardingPage api={api} />
                            <LocationProbe />
                        </>
                    }
                />
                <Route path="/catalog" element={<LocationProbe />} />
            </Routes>
        </MemoryRouter>
    );
    return { api, ...result };
}

function isDisabled(button: HTMLElement): boolean {
    return (button as HTMLButtonElement).disabled;
}

function inputValue(element: HTMLElement): string {
    return (element as HTMLInputElement).value;
}

function type(label: string, value: string) {
    fireEvent.change(screen.getByLabelText(label), { target: { value } });
}

function continueButton(): HTMLElement {
    return screen.getByRole('button', { name: /^Continue to/ });
}

function next() {
    fireEvent.click(continueButton());
}

function stepButton(name: string): HTMLElement {
    return within(screen.getByRole('navigation', { name: 'Onboarding steps' })).getByRole('button', { name });
}

async function importFixture(name: string) {
    fireEvent.change(screen.getByLabelText('Import YAML'), { target: { files: [fixtureFile(name)] } });
    await screen.findByTestId('import-status');
}

function fillService() {
    type('Service ID', 'inventory');
    type('Display name', 'Inventory API');
    type('Description', 'Look up stock by warehouse and SKU.');
    type('Base URL', 'https://inventory.example.org:8443');
}

async function goToStaticReview(api: OnboardingApi) {
    const utils = renderPage(api);
    await importFixture('testEnabler5.yaml');
    // Service -> Routes & APIs -> Authentication -> Review
    next();
    next();
    fireEvent.click(screen.getByRole('button', { name: 'Continue to review' }));
    await screen.findByRole('heading', { name: 'Review definition', level: 2 });
    return utils;
}

describe('Onboarding page', () => {
    beforeEach(() => {
        clearPendingStaticChanges();
        Object.defineProperty(navigator, 'clipboard', {
            configurable: true,
            value: { writeText: jest.fn().mockResolvedValue(undefined) },
        });
    });

    describe('entry', () => {
        it('starts on the service step without a method choice and offers the import in the heading', () => {
            const { container } = renderPage();
            expect(container.querySelector('.onboarding-page')).toHaveClass('apiml-page');
            expect(screen.getByRole('heading', { name: 'Onboard a new API', level: 1 })).toBeInTheDocument();
            expect(screen.getByRole('heading', { name: 'Service details', level: 2 })).toBeInTheDocument();
            expect(screen.queryAllByRole('radio')).toHaveLength(0);
            expect(screen.queryByText(/integration method/i)).toBeNull();

            const upload = screen.getByLabelText('Import YAML');
            expect(upload).toHaveAttribute('type', 'file');
            expect(upload).toHaveAttribute('id', 'yaml-upload');
            expect(isDisabled(upload)).toBe(false);
        });

        it('numbers the four steps, marks the current one and locks the steps not reached yet', () => {
            renderPage();
            const steps = within(screen.getByRole('navigation', { name: 'Onboarding steps' })).getAllByRole('listitem');
            expect(steps.map((step) => step.textContent)).toEqual([
                '1Service',
                '2Routes & APIs',
                '3Authentication',
                '4Review',
            ]);
            expect(steps[0]).toHaveAttribute('aria-current', 'step');
            expect(isDisabled(stepButton('Service'))).toBe(false);
            ['Routes & APIs', 'Authentication', 'Review'].forEach((name) => {
                expect(isDisabled(stepButton(name))).toBe(true);
            });
            expect(continueButton()).toHaveTextContent('Continue to Routes & APIs');
            expect(screen.queryByRole('button', { name: 'Back' })).toBeNull();
        });

        it('starts on the service step when an old address asks for a removed method', () => {
            renderPage(fakeApi(), '/onboarding?method=direct-eureka');
            expect(screen.getByRole('heading', { name: 'Service details', level: 2 })).toBeInTheDocument();
            expect(screen.queryByText(/direct call to eureka/i)).toBeNull();
            expect(screen.getByTestId('location').textContent).toBe('/onboarding?method=direct-eureka');
        });

        it('leaves the wizard for the catalog on Cancel without any request', () => {
            const api = fakeApi();
            renderPage(api);
            fireEvent.click(screen.getByRole('button', { name: 'Cancel' }));
            expect(screen.getByTestId('location').textContent).toBe('/catalog');
            expect(api.checkAuthorization).not.toHaveBeenCalled();
            expect(api.generateStaticDefinition).not.toHaveBeenCalled();
        });

        it('never writes draft values into the route', () => {
            renderPage();
            type('Service ID', 'my-draft-service');
            expect(screen.getByTestId('location').textContent).toBe('/onboarding');
        });
    });

    describe('service step', () => {
        it('uses short labels with the example in the hint and a multi-line description', () => {
            renderPage();
            const serviceId = screen.getByLabelText('Service ID');
            expect(serviceId).toHaveAttribute('maxLength', '40');
            expect(serviceId).toHaveAccessibleDescription(/Lowercase, up to 40 characters/);
            expect(screen.getByLabelText('Description').tagName).toBe('TEXTAREA');
            expect(screen.getByLabelText('Base URL')).toHaveAccessibleDescription(/Example: https:\/\/localhost:10012/);
        });

        it('keeps the optional paths in a closed disclosure until they are needed', () => {
            renderPage();
            const optional = screen.getByText('Home, status and health paths').closest('details') as HTMLDetailsElement;
            expect(optional.open).toBe(false);
            expect(within(optional).getByLabelText('Health check path')).toBeInTheDocument();
        });

        it('blocks Continue, counts the problems and focuses the first invalid field', () => {
            renderPage();
            next();
            expect(screen.getByRole('heading', { name: 'Service details', level: 2 })).toBeInTheDocument();
            expect(screen.getByTestId('step-errors')).toHaveTextContent(
                'Check the 4 highlighted fields before continuing.'
            );
            const serviceId = screen.getByLabelText('Service ID');
            expect(serviceId).toHaveAttribute('aria-invalid', 'true');
            expect(serviceId).toHaveAccessibleDescription(/A value is required\./);
            expect(serviceId).toHaveFocus();

            type('Service ID', 'inventory');
            type('Display name', 'Inventory API');
            type('Description', 'Stock');
            next();
            expect(screen.getByTestId('step-errors')).toHaveTextContent(
                'Check the 1 highlighted field before continuing.'
            );
            expect(screen.getByLabelText('Base URL')).toHaveFocus();
        });

        it('opens the optional disclosure to focus an invalid optional path', () => {
            renderPage();
            fillService();
            type('Status page path', 'https://example.com/status');
            next();
            const optional = screen.getByText('Home, status and health paths').closest('details') as HTMLDetailsElement;
            expect(optional.open).toBe(true);
            expect(screen.getByLabelText('Status page path')).toHaveFocus();
            expect(screen.getByLabelText('Status page path')).toHaveAccessibleDescription(
                /The relative URL has to be valid/
            );
        });

        it('adds and removes service instances', () => {
            renderPage();
            fireEvent.click(screen.getByRole('button', { name: 'Add instance' }));
            expect(screen.getAllByLabelText('Base URL')).toHaveLength(2);
            expect(screen.getAllByLabelText('Base URL')[1]).toHaveFocus();
            fireEvent.click(screen.getByRole('button', { name: 'Remove instance 2' }));
            expect(screen.getAllByLabelText('Base URL')).toHaveLength(1);
            expect(screen.getByRole('button', { name: 'Add instance' })).toHaveFocus();
        });

        it('previews the catalog entry while typing', () => {
            renderPage();
            const preview = screen.getByTestId('catalog-preview');
            expect(preview).toHaveTextContent('Service name');
            type('Display name', 'Inventory API');
            type('Description', 'Look up stock by warehouse and SKU.');
            type('Service ID', 'inventory');
            expect(preview).toHaveTextContent('Inventory API');
            expect(preview).toHaveTextContent('Look up stock by warehouse and SKU.');
            expect(preview).toHaveTextContent('inventory');
        });

        it('shows the draft YAML on the YAML tab of the preview', () => {
            renderPage();
            type('Service ID', 'inventory');
            fireEvent.click(screen.getByRole('button', { name: 'YAML' }));
            expect(screen.getByRole('button', { name: 'YAML' })).toHaveAttribute('aria-pressed', 'true');
            expect(screen.getByTestId('yaml-preview')).toHaveTextContent('serviceId: inventory');
            fireEvent.click(screen.getByRole('button', { name: 'Catalog entry' }));
            expect(screen.getByTestId('catalog-preview')).toBeInTheDocument();
        });

        it('moves focus to the preview from the heading action on small screens', () => {
            renderPage();
            fireEvent.click(screen.getByRole('button', { name: 'Show preview' }));
            expect(screen.getByRole('complementary', { name: 'Preview' })).toHaveFocus();
        });
    });

    describe('routes and APIs step', () => {
        function openRoutes() {
            renderPage();
            fillService();
            next();
            expect(screen.getByRole('heading', { name: 'Routes & APIs', level: 2 })).toHaveFocus();
        }

        it('pairs each route with its API and derives the API gateway path from the route', () => {
            openRoutes();
            const route = screen.getByRole('group', { name: 'Route 1' });
            fireEvent.change(within(route).getByLabelText('Gateway path'), { target: { value: '/api/v1' } });
            fireEvent.change(within(route).getByLabelText('Service path'), { target: { value: '/stock' } });
            fireEvent.change(within(route).getByLabelText('API ID'), { target: { value: 'acme.inventory' } });
            fireEvent.change(within(route).getByLabelText('API version'), { target: { value: '1.0.0' } });
            // Only one gateway path control: the API follows its route.
            expect(within(route).getAllByLabelText('Gateway path')).toHaveLength(1);
            fireEvent.click(screen.getByRole('button', { name: 'YAML' }));
            const yaml = screen.getByTestId('yaml-preview').textContent ?? '';
            expect(yaml).toContain('apiId: acme.inventory');
            expect(yaml).toMatch(/apiInfo:\n\s+- apiId: acme.inventory\n\s+version: 1.0.0\n\s+gatewayUrl: \/api\/v1/);
        });

        it('previews where a gateway request goes for an example endpoint', () => {
            openRoutes();
            type('Gateway path', '/api/v1');
            type('Service path', '/stock');
            const preview = screen.getByTestId('route-preview');
            type('Example endpoint', 'items/42');
            expect(within(preview).getByTestId('gateway-address')).toHaveTextContent('/inventory/api/v1/items/42');
            expect(within(preview).getByTestId('service-address')).toHaveTextContent(
                'https://inventory.example.org:8443/stock/items/42'
            );
        });

        it('adds a route with its own API, previews the chosen route and removes it again', () => {
            openRoutes();
            type('Gateway path', '/api/v1');
            type('Service path', '/v1');
            fireEvent.click(screen.getByRole('button', { name: 'Add route' }));
            const second = screen.getByRole('group', { name: 'Route 2' });
            expect(within(second).getByLabelText('Gateway path')).toHaveFocus();
            fireEvent.change(within(second).getByLabelText('Gateway path'), { target: { value: '/api/v2' } });
            fireEvent.change(within(second).getByLabelText('Service path'), { target: { value: '/v2' } });
            expect(within(second).getByLabelText('API ID')).toBeInTheDocument();

            const preview = screen.getByTestId('route-preview');
            fireEvent.change(within(preview).getByLabelText('Route'), { target: { value: '1' } });
            expect(within(preview).getByTestId('gateway-address')).toHaveTextContent('/inventory/api/v2');
            expect(within(preview).getByTestId('service-address')).toHaveTextContent('/v2');

            fireEvent.click(within(second).getByRole('button', { name: 'Remove route 2' }));
            expect(screen.queryByRole('group', { name: 'Route 2' })).toBeNull();
            expect(within(screen.getByTestId('route-preview')).queryByLabelText('Route')).toBeNull();
            expect(screen.getByRole('button', { name: 'Add route' })).toHaveFocus();
        });

        it('lets an API that has no route of its own choose one of the gateway paths', async () => {
            renderPage();
            const file = new File(
                [
                    [
                        'services:',
                        '  - serviceId: sampleservice',
                        '    routes:',
                        '      - gatewayUrl: /api/v1',
                        '        serviceRelativeUrl: /v1',
                        '    apiInfo:',
                        '      - apiId: a.one',
                        '        version: 1.0.0',
                        '        gatewayUrl: /api/v1',
                        '      - apiId: a.two',
                        '        version: 2.0.0',
                        '        gatewayUrl: /api/v1',
                        '',
                    ].join('\n'),
                ],
                'two-apis.yaml',
                { type: 'application/yaml' }
            );
            fireEvent.change(screen.getByLabelText('Import YAML'), { target: { files: [file] } });
            await screen.findByTestId('import-status');
            type('Display name', 'Sample');
            type('Description', 'Sample');
            type('Base URL', 'http://localhost:8080');
            next();
            const extra = screen.getByRole('group', { name: 'API 2' });
            const select = within(extra).getByLabelText('Gateway path');
            expect(select.tagName).toBe('SELECT');
            expect(inputValue(select)).toBe('/api/v1');
            fireEvent.click(within(extra).getByRole('button', { name: 'Remove API 2' }));
            expect(screen.queryByRole('group', { name: 'API 2' })).toBeNull();
        });
    });

    describe('authentication step', () => {
        it('explains the selected scheme and asks for the values that scheme needs', () => {
            renderPage();
            fillService();
            next();
            type('Gateway path', '/api/v1');
            type('Service path', '/stock');
            type('API ID', 'acme.inventory');
            type('API version', '1.0.0');
            next();
            expect(screen.getByRole('heading', { name: 'Authentication', level: 2 })).toHaveFocus();
            const scheme = screen.getByLabelText('Authentication scheme');
            expect(inputValue(scheme)).toBe('bypass');
            expect(screen.getByTestId('auth-scheme-description')).toHaveTextContent(/handles authentication itself/);
            expect(screen.queryByLabelText('Application ID (APPLID)')).toBeNull();

            fireEvent.change(scheme, { target: { value: 'httpBasicPassTicket' } });
            expect(screen.getByTestId('auth-scheme-description')).toHaveTextContent(/PassTicket/);
            expect(screen.getByLabelText('Application ID (APPLID)')).toBeInTheDocument();
            fireEvent.click(screen.getByRole('button', { name: 'Continue to review' }));
            expect(screen.getByLabelText('Application ID (APPLID)')).toHaveFocus();

            fireEvent.change(scheme, { target: { value: 'x509' } });
            expect(screen.queryByLabelText('Application ID (APPLID)')).toBeNull();
            expect(inputValue(screen.getByLabelText('Certificate header'))).toBe('X-Certificate-Public');
            expect(screen.getByRole('link', { name: /service authentication schemes/ })).toHaveAttribute(
                'target',
                '_blank'
            );
        });
    });

    describe('import', () => {
        it('imports a YAML file into the draft and reports the values it left out', async () => {
            renderPage();
            await importFixture('testEnabler5.yaml');
            expect(screen.getByTestId('import-status')).toHaveTextContent('Loaded testEnabler5.yaml.');
            expect(screen.getByTestId('import-status')).toHaveTextContent(
                /\d+ values? in the file (is|are) not supported/
            );
            expect(inputValue(screen.getByLabelText('Service ID'))).toBe('sampleservice');
            next();
            next();
            fireEvent.click(screen.getByRole('button', { name: 'Continue to review' }));
            expect(screen.getByTestId('yaml-output').textContent).toContain('serviceId: sampleservice');
            expect(screen.getByTestId('unsupported-fields').textContent).toContain('catalogUiTiles.apicatalog.title');
            expect(screen.queryByTestId('review-errors')).toBeNull();
        });

        it('reports a malformed YAML file and keeps the previously entered values', async () => {
            renderPage();
            type('Service ID', 'keptservice');
            const broken = new File(['serviceId: [broken\n'], 'broken.yaml', { type: 'application/yaml' });
            fireEvent.change(screen.getByLabelText('Import YAML'), { target: { files: [broken] } });
            expect((await screen.findByTestId('import-error')).textContent).toContain('The YAML file is not valid');
            expect(inputValue(screen.getByLabelText('Service ID'))).toBe('keptservice');
        });
    });

    describe('navigation', () => {
        it('preserves edits when navigating back and forward', async () => {
            renderPage();
            await importFixture('testEnabler5.yaml');
            type('Description', 'Edited description');
            next();
            expect(screen.getByRole('heading', { name: 'Routes & APIs', level: 2 })).toBeInTheDocument();
            fireEvent.click(screen.getByRole('button', { name: 'Back' }));
            expect(inputValue(screen.getByLabelText('Description'))).toBe('Edited description');
        });

        it('moves focus to the step heading on Continue, Back and the stepper and marks completed steps', async () => {
            renderPage();
            await importFixture('testEnabler5.yaml');
            next();
            expect(screen.getByRole('heading', { name: 'Routes & APIs', level: 2 })).toHaveFocus();
            expect(stepButton('Service').closest('li')).toHaveClass('onboarding-step-done');

            fireEvent.click(screen.getByRole('button', { name: 'Back' }));
            expect(screen.getByRole('heading', { name: 'Service details', level: 2 })).toHaveFocus();

            fireEvent.click(stepButton('Routes & APIs'));
            expect(screen.getByRole('heading', { name: 'Routes & APIs', level: 2 })).toHaveFocus();
        });
    });

    describe('review', () => {
        it('summarises the definition next to the YAML and jumps back to edit a part', async () => {
            await goToStaticReview(fakeApi());
            expect(screen.getByRole('heading', { name: 'Review definition', level: 2 })).toHaveFocus();
            const summary = screen.getByTestId('review-summary');
            expect(summary).toHaveTextContent('Hello API ML');
            expect(summary).toHaveTextContent('http://localhost:8080');
            expect(summary).toHaveTextContent('/sampleservice/api/v1 → http://localhost:8080/sampleservice/api/v1');
            expect(summary).toHaveTextContent('test.test.test · 1.1.1');
            expect(summary).toHaveTextContent('bypass');
            expect(screen.getByTestId('yaml-output').textContent).toContain('serviceId: sampleservice');
            expect(screen.getByTestId('yaml-file-name')).toHaveTextContent('sampleservice.yaml');

            fireEvent.click(screen.getByRole('button', { name: 'Edit Routes & APIs' }));
            expect(screen.getByRole('heading', { name: 'Routes & APIs', level: 2 })).toHaveFocus();
        });

        it('copies the YAML to the clipboard without saving', async () => {
            const { api } = await goToStaticReview(fakeApi());
            const output = screen.getByTestId('yaml-output').textContent;
            fireEvent.click(screen.getByRole('button', { name: 'Copy YAML' }));
            await waitFor(() => expect(screen.getByTestId('copy-status')).toHaveTextContent('Copied to clipboard.'));
            expect(navigator.clipboard.writeText).toHaveBeenCalledWith(output);
            expect(api.generateStaticDefinition).not.toHaveBeenCalled();
        });

        it('downloads the YAML as a file named after the service ID', async () => {
            await goToStaticReview(fakeApi());
            const blobs: Blob[] = [];
            const createObjectURL = jest.fn((blob: Blob) => {
                blobs.push(blob);
                return 'blob:definition';
            });
            const revokeObjectURL = jest.fn();
            Object.assign(URL, { createObjectURL, revokeObjectURL });
            const downloads: string[] = [];
            const click = jest.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function record(
                this: HTMLAnchorElement
            ) {
                downloads.push(`${this.download} ${this.getAttribute('href')}`);
            });
            try {
                fireEvent.click(screen.getByRole('button', { name: 'Download YAML' }));
                expect(downloads).toEqual(['sampleservice.yaml blob:definition']);
                expect(blobs).toHaveLength(1);
                expect(blobs[0].type).toBe('application/yaml');
                expect(blobs[0].size).toBe(
                    new TextEncoder().encode(screen.getByTestId('yaml-output').textContent ?? '').length
                );
                expect(screen.getByTestId('copy-status')).toHaveTextContent('Downloaded sampleservice.yaml.');
            } finally {
                click.mockRestore();
            }
        });

        it('checks the save permission and saves the reviewed YAML, then points to the refresh', async () => {
            const api = fakeApi();
            await goToStaticReview(api);
            await waitFor(() => expect(api.checkAuthorization).toHaveBeenCalledTimes(1));
            const output = screen.getByTestId('yaml-output').textContent ?? '';
            fireEvent.click(await screen.findByRole('button', { name: 'Save definition' }));
            const success = await screen.findByTestId('save-success');
            expect(api.generateStaticDefinition).toHaveBeenCalledWith(output, 'sampleservice');
            expect(api.overrideStaticDefinition).not.toHaveBeenCalled();
            expect(success.textContent).toContain('Saving and reloading are separate');
            expect(success.textContent).toContain('Manage APIs');
            expect(success.textContent).toContain('Refresh static APIs');
            expect(getPendingStaticChanges()).toEqual({ serviceId: 'sampleservice' });
            expect(screen.getByTestId('yaml-output').textContent).toContain('serviceId: sampleservice');

            expect(screen.queryByRole('button', { name: 'Save definition' })).toBeNull();
            fireEvent.click(screen.getByRole('button', { name: 'Open API Catalog' }));
            expect(screen.getByTestId('location').textContent).toBe('/catalog');
        });

        it('makes downloading the primary action when the permission check does not return 204', async () => {
            const api = fakeApi({
                checkAuthorization: jest.fn().mockResolvedValue({
                    granted: false,
                    reason: 'The authorization check answered 403; direct saving is unavailable.',
                }),
            });
            await goToStaticReview(api);
            const unavailable = await screen.findByTestId('save-unavailable');
            expect(unavailable).toHaveTextContent('ZOWE APIML.SERVICES READ');
            expect(screen.queryByRole('button', { name: 'Save definition' })).toBeNull();
            expect(screen.getByRole('button', { name: 'Copy YAML' })).toBeInTheDocument();
            expect(screen.getByRole('button', { name: 'Download YAML' })).toHaveClass('onboarding-button-primary');
            expect(api.generateStaticDefinition).not.toHaveBeenCalled();
        });

        it('keeps Save disabled while the permission check runs', async () => {
            let resolveCheck: ((result: { granted: boolean }) => void) | undefined;
            const api = fakeApi({
                checkAuthorization: jest.fn(
                    () =>
                        new Promise<{ granted: boolean }>((resolve) => {
                            resolveCheck = resolve;
                        })
                ),
            });
            await goToStaticReview(api);
            expect(screen.getByTestId('save-checking')).toBeInTheDocument();
            expect(isDisabled(screen.getByRole('button', { name: 'Save definition' }))).toBe(true);
            await act(async () => {
                resolveCheck?.({ granted: true });
            });
            expect(isDisabled(screen.getByRole('button', { name: 'Save definition' }))).toBe(false);
        });

        it('asks for explicit confirmation on 409 with the exact reviewed service ID and payload before overriding', async () => {
            const api = fakeApi({
                generateStaticDefinition: jest.fn().mockResolvedValue({ status: 'conflict', statusCode: 409 }),
            });
            await goToStaticReview(api);
            await waitFor(() => expect(api.checkAuthorization).toHaveBeenCalledTimes(1));
            const reviewedYaml = screen.getByTestId('yaml-output').textContent ?? '';
            fireEvent.click(await screen.findByRole('button', { name: 'Save definition' }));
            const confirmation = await screen.findByTestId('override-confirmation');
            expect(confirmation).toHaveAttribute('role', 'alertdialog');
            expect(screen.getByTestId('override-heading')).toHaveFocus();
            expect(confirmation.textContent).toContain('sampleservice');
            expect(screen.getByTestId('override-payload').textContent).toBe(reviewedYaml);
            expect(api.overrideStaticDefinition).not.toHaveBeenCalled();

            fireEvent.click(screen.getByRole('button', { name: 'Overwrite definition' }));
            await screen.findByTestId('save-success');
            expect(api.overrideStaticDefinition).toHaveBeenCalledWith(reviewedYaml, 'sampleservice');
            expect(api.generateStaticDefinition).toHaveBeenCalledTimes(1);
            expect(api.checkAuthorization).toHaveBeenCalledTimes(3);
            expect(screen.getByTestId('save-success').textContent).toContain('sampleservice');
        });

        it('leaves the existing definition untouched when the overwrite confirmation is cancelled', async () => {
            const api = fakeApi({
                generateStaticDefinition: jest.fn().mockResolvedValue({ status: 'conflict', statusCode: 409 }),
            });
            await goToStaticReview(api);
            fireEvent.click(await screen.findByRole('button', { name: 'Save definition' }));
            await screen.findByTestId('override-confirmation');
            fireEvent.click(screen.getByRole('button', { name: 'Keep editing' }));
            expect(screen.queryByTestId('override-confirmation')).toBeNull();
            expect(api.overrideStaticDefinition).not.toHaveBeenCalled();
            expect(screen.getByRole('button', { name: 'Save definition' })).toHaveFocus();
            expect(isDisabled(screen.getByRole('button', { name: 'Save definition' }))).toBe(false);
        });

        it('dismisses the overwrite confirmation on Escape and returns focus to Save definition', async () => {
            const api = fakeApi({
                generateStaticDefinition: jest.fn().mockResolvedValue({ status: 'conflict', statusCode: 409 }),
            });
            await goToStaticReview(api);
            fireEvent.click(await screen.findByRole('button', { name: 'Save definition' }));
            const confirmation = await screen.findByTestId('override-confirmation');
            expect(screen.getByTestId('override-heading')).toHaveFocus();
            fireEvent.keyDown(confirmation, { key: 'Escape' });
            expect(screen.queryByTestId('override-confirmation')).toBeNull();
            expect(api.overrideStaticDefinition).not.toHaveBeenCalled();
            expect(screen.getByRole('button', { name: 'Save definition' })).toHaveFocus();
        });

        it('ignores a save response that arrives after the reviewed inputs changed', async () => {
            let resolveGenerate: ((result: StaticSaveResult) => void) | undefined;
            const generateStaticDefinition = jest.fn(
                () =>
                    new Promise<StaticSaveResult>((resolve) => {
                        resolveGenerate = resolve;
                    })
            );
            const api = fakeApi({ generateStaticDefinition });
            await goToStaticReview(api);
            const reviewedYaml = screen.getByTestId('yaml-output').textContent ?? '';
            fireEvent.click(await screen.findByRole('button', { name: 'Save definition' }));
            await waitFor(() => expect(generateStaticDefinition).toHaveBeenCalledWith(reviewedYaml, 'sampleservice'));
            expect(screen.getByTestId('save-saving')).toBeInTheDocument();

            fireEvent.click(stepButton('Routes & APIs'));
            type('API ID', 'zowe.apiml.changed');
            fireEvent.click(stepButton('Review'));
            expect(screen.getByTestId('yaml-output').textContent).toContain('zowe.apiml.changed');

            await act(async () => {
                resolveGenerate?.({ status: 'created', statusCode: 201 });
            });
            expect(screen.queryByTestId('save-success')).toBeNull();
            expect(isDisabled(screen.getByRole('button', { name: 'Save definition' }))).toBe(false);
        });

        it('does not open the override confirmation for a conflict from changed inputs', async () => {
            let resolveGenerate: ((result: StaticSaveResult) => void) | undefined;
            const generateStaticDefinition = jest.fn(
                () =>
                    new Promise<StaticSaveResult>((resolve) => {
                        resolveGenerate = resolve;
                    })
            );
            const api = fakeApi({ generateStaticDefinition });
            await goToStaticReview(api);
            fireEvent.click(await screen.findByRole('button', { name: 'Save definition' }));
            await waitFor(() => expect(generateStaticDefinition).toHaveBeenCalled());
            fireEvent.click(stepButton('Routes & APIs'));
            type('API ID', 'zowe.apiml.changed');
            fireEvent.click(stepButton('Review'));
            await act(async () => {
                resolveGenerate?.({ status: 'conflict', statusCode: 409 });
            });
            expect(screen.queryByTestId('override-confirmation')).toBeNull();
            expect(api.overrideStaticDefinition).not.toHaveBeenCalled();
        });

        it('preserves the inputs and shows the server message when saving fails', async () => {
            const api = fakeApi({
                generateStaticDefinition: jest
                    .fn()
                    .mockResolvedValue({ status: 'error', statusCode: 500, message: 'ZWEAC999E: Disk is full' }),
            });
            await goToStaticReview(api);
            fireEvent.click(await screen.findByRole('button', { name: 'Save definition' }));
            const error = await screen.findByTestId('save-error');
            expect(error.textContent).toContain('ZWEAC999E: Disk is full');
            expect(error.textContent).toContain('Your inputs are unchanged.');
            expect(getPendingStaticChanges()).toBeNull();
            expect(screen.getByTestId('yaml-output').textContent).toContain('serviceId: sampleservice');
            fireEvent.click(screen.getByRole('button', { name: 'Save definition' }));
            await waitFor(() => expect(api.generateStaticDefinition).toHaveBeenCalledTimes(2));
        });

        it('refuses to save when the permission check fails right before the request', async () => {
            const checkAuthorization = jest
                .fn()
                .mockResolvedValueOnce({ granted: true })
                .mockResolvedValueOnce({ granted: false, reason: 'Permission denied before saving.' });
            const api = fakeApi({ checkAuthorization });
            await goToStaticReview(api);
            fireEvent.click(await screen.findByRole('button', { name: 'Save definition' }));
            const error = await screen.findByTestId('save-permission-error');
            expect(error.textContent).toContain('Permission denied');
            expect(api.generateStaticDefinition).not.toHaveBeenCalled();
            expect(api.overrideStaticDefinition).not.toHaveBeenCalled();
        });

        it('treats a 403 from generate as a permission failure without overwriting', async () => {
            const api = fakeApi({
                generateStaticDefinition: jest.fn().mockResolvedValue({
                    status: 'error',
                    statusCode: 403,
                    message: 'Access is denied',
                } as StaticSaveResult),
            });
            await goToStaticReview(api);
            fireEvent.click(await screen.findByRole('button', { name: 'Save definition' }));
            const error = await screen.findByTestId('save-permission-error');
            expect(error.textContent).toContain('Access is denied');
            expect(error.textContent).toContain('The existing definition was not changed');
            expect(api.overrideStaticDefinition).not.toHaveBeenCalled();
        });

        it('validates on final review and offers a correction jump when an earlier answer breaks', async () => {
            await goToStaticReview(fakeApi());
            await screen.findByRole('button', { name: 'Save definition' });
            fireEvent.click(stepButton('Service'));
            type('Service ID', '');
            fireEvent.click(stepButton('Review'));
            const errors = screen.getByTestId('review-errors');
            expect(errors.textContent).toContain('Service ID: A value is required.');
            expect(isDisabled(await screen.findByRole('button', { name: 'Save definition' }))).toBe(true);
            fireEvent.click(screen.getByRole('button', { name: 'Fix in Service' }));
            expect(screen.getByRole('heading', { name: 'Service details', level: 2 })).toHaveFocus();
        });

        it('lists unresolved placeholders before the definition is used', async () => {
            await goToStaticReview(fakeApi());
            fireEvent.click(stepButton('Service'));
            type('Display name', 'Hello ${environment}');
            fireEvent.click(stepButton('Review'));
            expect(screen.getByTestId('unresolved-placeholders')).toHaveTextContent('${environment}');
            expect(screen.getByTestId('unresolved-placeholders')).toHaveTextContent('Display name');
        });
    });
});
