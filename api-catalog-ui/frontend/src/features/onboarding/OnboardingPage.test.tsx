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

function renderPage(api: OnboardingApi = fakeApi()) {
    const result = render(
        <MemoryRouter initialEntries={['/onboarding']}>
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

function chooseMethod(name: string) {
    fireEvent.click(screen.getByRole('radio', { name }));
}

async function importFixture(name: string) {
    fireEvent.change(screen.getByLabelText('YAML file'), { target: { files: [fixtureFile(name)] } });
    await screen.findByTestId('import-status');
}

async function goToStaticReview(api: OnboardingApi) {
    const utils = renderPage(api);
    chooseMethod('Static Onboarding');
    await importFixture('testEnabler5.yaml');
    // Method -> Basics -> URL -> Routes -> Authentication -> API Info -> Review
    fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
    fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
    fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
    fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
    fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
    fireEvent.click(screen.getByRole('button', { name: 'Continue to review' }));
    await screen.findByText('Generated configuration');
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

    it('lists the six onboarding methods with stable ids and describes the selected one', () => {
        renderPage();
        const radios = screen.getAllByRole('radio');
        expect(radios.map((radio) => radio.getAttribute('data-method-id'))).toEqual([
            'plain-java',
            'spring',
            'node-js',
            'python',
            'static-onboarding',
            'direct-eureka',
        ]);
        expect(screen.getByRole('radio', { name: 'Plain Java Enabler' })).toBeInTheDocument();
        expect(screen.queryByRole('radio', { name: /micronaut/i })).toBeNull();
        expect(isDisabled(screen.getByRole('button', { name: 'Continue' }))).toBe(true);
        chooseMethod('Static Onboarding');
        expect(screen.getByTestId('method-description').textContent).toContain('static definition');
        expect(isDisabled(screen.getByRole('button', { name: 'Continue' }))).toBe(false);
        // Forward steps stay unreachable until they are validated.
        expect(isDisabled(screen.getByRole('button', { name: 'Review' }))).toBe(true);
    });

    it('groups the methods in the method step and takes the page position from the shared container', () => {
        const { container } = renderPage();

        expect(container.querySelector('.onboarding-page')).toHaveClass('apiml-page');
        const group = screen.getByRole('group', { name: 'Integration method' });
        expect(group).toHaveClass('onboarding-methods');
        expect(within(group).getAllByRole('radio')).toHaveLength(6);
        const step = group.closest('.onboarding-method-step') as HTMLElement;
        expect(step).toContainElement(screen.getByRole('heading', { name: 'Choose an integration method', level: 2 }));
        // The optional import is part of the same step, after the required choice.
        expect(step).toContainElement(screen.getByLabelText('YAML file'));
        expect(group.compareDocumentPosition(screen.getByLabelText('YAML file'))).toBe(
            Node.DOCUMENT_POSITION_FOLLOWING
        );

        chooseMethod('Static Onboarding');
        fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
        expect(container.querySelector('.onboarding-page')).toHaveClass('apiml-page');
    });

    it('leaves the wizard for the catalog on Cancel without any request', () => {
        const api = fakeApi();
        renderPage(api);
        chooseMethod('Plain Java Enabler');
        fireEvent.click(screen.getByRole('button', { name: 'Cancel' }));
        expect(screen.getByTestId('location').textContent).toBe('/catalog');
        expect(api.checkAuthorization).not.toHaveBeenCalled();
        expect(api.generateStaticDefinition).not.toHaveBeenCalled();
    });

    it('never writes draft values into the route', () => {
        renderPage();
        chooseMethod('Plain Java Enabler');
        fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
        fireEvent.change(screen.getByLabelText('A unique identifier for the API (service ID):'), {
            target: { value: 'my-draft-service' },
        });
        expect(screen.getByTestId('location').textContent).toBe('/onboarding');
    });

    it('blocks Continue on a step with a missing mandatory value and lists the problems', () => {
        renderPage();
        chooseMethod('Plain Java Enabler');
        fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
        expect(screen.getByRole('heading', { name: 'Basics', level: 2 })).toBeInTheDocument();
        fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
        const alert = screen.getByTestId('step-errors');
        expect(alert.textContent).toContain('A unique identifier for the API (service ID):');
        expect(alert.textContent).toContain('A value is required.');
        expect(screen.getByRole('heading', { name: 'Basics', level: 2 })).toBeInTheDocument();
    });

    it('imports a YAML fixture, fills the fields and shows unsupported values on review', async () => {
        const api = fakeApi();
        renderPage(api);
        chooseMethod('Static Onboarding');
        await importFixture('testEnabler5.yaml');
        expect(screen.getByTestId('import-status').textContent).toContain('Loaded testEnabler5.yaml');
        fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
        expect(inputValue(screen.getByLabelText('A unique identifier for the API (service ID):'))).toBe(
            'sampleservice'
        );
        fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
        fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
        fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
        fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
        fireEvent.click(screen.getByRole('button', { name: 'Continue to review' }));
        const output = screen.getByTestId('yaml-output').textContent;
        expect(output).toContain('serviceId: sampleservice');
        expect(output).toContain('instanceBaseUrls:');
        const unsupported = screen.getByTestId('unsupported-fields');
        expect(unsupported.textContent).toContain('catalogUiTiles.apicatalog.title');
        expect(screen.queryByTestId('review-errors')).toBeNull();
    });

    it('reports a malformed YAML file and keeps the previously entered values', async () => {
        renderPage();
        chooseMethod('Plain Java Enabler');
        fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
        fireEvent.change(screen.getByLabelText('A unique identifier for the API (service ID):'), {
            target: { value: 'keptservice' },
        });
        fireEvent.click(screen.getByRole('button', { name: 'Back' }));
        const broken = new File(['serviceId: [broken\n'], 'broken.yaml', { type: 'application/yaml' });
        fireEvent.change(screen.getByLabelText('YAML file'), { target: { files: [broken] } });
        expect((await screen.findByTestId('import-error')).textContent).toContain('The YAML file is not valid');
        fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
        expect(inputValue(screen.getByLabelText('A unique identifier for the API (service ID):'))).toBe('keptservice');
    });

    it('preserves edits when navigating back and forward', async () => {
        renderPage();
        chooseMethod('Static Onboarding');
        await importFixture('testEnabler5.yaml');
        fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
        const description = screen.getByLabelText('A concise description of the service:');
        fireEvent.change(description, { target: { value: 'Edited description' } });
        fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
        expect(screen.getByRole('heading', { name: 'URL', level: 2 })).toBeInTheDocument();
        fireEvent.click(screen.getByRole('button', { name: 'Back' }));
        expect(inputValue(screen.getByLabelText('A concise description of the service:'))).toBe('Edited description');
        fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
        fireEvent.click(screen.getByRole('button', { name: 'Back' }));
        expect(inputValue(screen.getByLabelText('A concise description of the service:'))).toBe('Edited description');
    });

    it('moves focus to the new step heading on Continue, Back and the stepper', async () => {
        renderPage();
        chooseMethod('Static Onboarding');
        await importFixture('testEnabler5.yaml');
        fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
        expect(screen.getByRole('heading', { name: 'Basics', level: 2 })).toHaveFocus();

        fireEvent.click(screen.getByRole('button', { name: 'Back' }));
        expect(screen.getByRole('heading', { name: 'Choose an integration method', level: 2 })).toHaveFocus();

        fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
        expect(screen.getByRole('heading', { name: 'Basics', level: 2 })).toHaveFocus();

        fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
        expect(screen.getByRole('heading', { name: 'URL', level: 2 })).toHaveFocus();

        fireEvent.click(screen.getByRole('button', { name: 'Basics' }));
        expect(screen.getByRole('heading', { name: 'Basics', level: 2 })).toHaveFocus();

        fireEvent.click(screen.getByRole('button', { name: 'URL' }));
        expect(screen.getByRole('heading', { name: 'URL', level: 2 })).toHaveFocus();
    });

    it('moves focus to the review heading and to the target step from a correction jump', async () => {
        const api = fakeApi();
        await goToStaticReview(api);
        expect(screen.getByRole('heading', { name: 'Review', level: 2 })).toHaveFocus();

        await screen.findByRole('button', { name: 'Save definition' });
        fireEvent.click(screen.getByRole('button', { name: 'Basics' }));
        expect(screen.getByRole('heading', { name: 'Basics', level: 2 })).toHaveFocus();

        fireEvent.change(screen.getByLabelText('A unique identifier for the API (service ID):'), {
            target: { value: '' },
        });
        fireEvent.click(screen.getByRole('button', { name: 'Review' }));
        expect(screen.getByRole('heading', { name: 'Review', level: 2 })).toHaveFocus();

        fireEvent.click(screen.getByRole('button', { name: 'Fix in Basics' }));
        expect(screen.getByRole('heading', { name: 'Basics', level: 2 })).toHaveFocus();
    });

    it('adds and removes a repeatable group through the form', async () => {
        renderPage();
        chooseMethod('Plain Java Enabler');
        await importFixture('testEnabler1.yaml');
        // Method -> Basics -> IP info -> URL -> Discovery -> Routes
        fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
        fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
        fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
        fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
        fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
        expect(screen.getByRole('heading', { name: 'Routes', level: 2 })).toBeInTheDocument();
        const routes = screen.getByTestId('category-routes');
        expect(within(routes).getAllByRole('group')).toHaveLength(2);
        fireEvent.click(screen.getByRole('button', { name: 'Add another Routes group' }));
        expect(within(routes).getAllByRole('group')).toHaveLength(3);
        fireEvent.click(screen.getByRole('button', { name: 'Remove Routes #3' }));
        expect(within(routes).getAllByRole('group')).toHaveLength(2);
    });

    it('shows a readable output and copies it to the clipboard', async () => {
        const { api } = await goToStaticReview(fakeApi());
        const output = screen.getByTestId('yaml-output').textContent;
        expect(output).toContain('serviceId: sampleservice');
        fireEvent.click(screen.getByRole('button', { name: 'Copy YAML' }));
        await waitFor(() => expect(screen.getByTestId('copy-status')).toHaveTextContent('Copied to clipboard.'));
        expect(navigator.clipboard.writeText).toHaveBeenCalledWith(output);
        expect(api.generateStaticDefinition).not.toHaveBeenCalled();
    });

    it('checks the save permission and saves an authorized static definition with the reviewed YAML and service ID', async () => {
        const api = fakeApi();
        await goToStaticReview(api);
        await waitFor(() => expect(api.checkAuthorization).toHaveBeenCalledTimes(1));
        const output = screen.getByTestId('yaml-output').textContent ?? '';
        fireEvent.click(screen.getByRole('button', { name: 'Save definition' }));
        await screen.findByTestId('save-success');
        expect(api.generateStaticDefinition).toHaveBeenCalledWith(output, 'sampleservice');
        expect(api.overrideStaticDefinition).not.toHaveBeenCalled();
        expect(screen.getByTestId('save-success').textContent).toContain('Saving and reloading are separate');
        // A confirmed save leaves the definition pending until the Catalog refreshes static APIs.
        expect(getPendingStaticChanges()).toEqual({ serviceId: 'sampleservice' });
        // Inputs are still there after the save.
        expect(screen.getByTestId('yaml-output').textContent).toContain('serviceId: sampleservice');
    });

    it('keeps copying available and offers no save when the permission check does not return 204', async () => {
        const api = fakeApi({
            checkAuthorization: jest.fn().mockResolvedValue({
                granted: false,
                reason: 'The authorization check answered 403; direct saving is unavailable.',
            }),
        });
        await goToStaticReview(api);
        await screen.findByTestId('save-unavailable');
        expect(screen.queryByRole('button', { name: 'Save definition' })).toBeNull();
        expect(screen.getByRole('button', { name: 'Copy YAML' })).toBeInTheDocument();
        expect(api.generateStaticDefinition).not.toHaveBeenCalled();
    });

    it('asks for explicit confirmation on 409 with the exact reviewed service ID and payload before overriding', async () => {
        const api = fakeApi({
            generateStaticDefinition: jest.fn().mockResolvedValue({ status: 'conflict', statusCode: 409 }),
        });
        await goToStaticReview(api);
        await waitFor(() => expect(api.checkAuthorization).toHaveBeenCalledTimes(1));
        const reviewedYaml = screen.getByTestId('yaml-output').textContent ?? '';
        fireEvent.click(screen.getByRole('button', { name: 'Save definition' }));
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
        await screen.findByRole('button', { name: 'Save definition' });
        fireEvent.click(screen.getByRole('button', { name: 'Save definition' }));
        await screen.findByTestId('override-confirmation');
        fireEvent.click(screen.getByRole('button', { name: 'Keep editing' }));
        expect(screen.queryByTestId('override-confirmation')).toBeNull();
        expect(api.overrideStaticDefinition).not.toHaveBeenCalled();
        expect(screen.getByRole('button', { name: 'Save definition' })).toHaveFocus();
        expect(screen.getByTestId('yaml-output').textContent).toContain('serviceId: sampleservice');
        expect(isDisabled(screen.getByRole('button', { name: 'Save definition' }))).toBe(false);
    });

    it('dismisses the overwrite confirmation on Escape and returns focus to Save definition', async () => {
        const api = fakeApi({
            generateStaticDefinition: jest.fn().mockResolvedValue({ status: 'conflict', statusCode: 409 }),
        });
        await goToStaticReview(api);
        await screen.findByRole('button', { name: 'Save definition' });
        fireEvent.click(screen.getByRole('button', { name: 'Save definition' }));
        const confirmation = await screen.findByTestId('override-confirmation');
        expect(screen.getByTestId('override-heading')).toHaveFocus();

        fireEvent.keyDown(confirmation, { key: 'Escape' });
        expect(screen.queryByTestId('override-confirmation')).toBeNull();
        expect(api.overrideStaticDefinition).not.toHaveBeenCalled();
        expect(screen.getByRole('button', { name: 'Save definition' })).toHaveFocus();
        expect(screen.getByTestId('yaml-output').textContent).toContain('serviceId: sampleservice');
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
        await screen.findByRole('button', { name: 'Save definition' });
        const reviewedYaml = screen.getByTestId('yaml-output').textContent ?? '';
        fireEvent.click(screen.getByRole('button', { name: 'Save definition' }));
        await waitFor(() => expect(generateStaticDefinition).toHaveBeenCalledWith(reviewedYaml, 'sampleservice'));
        expect(screen.getByTestId('save-saving')).toBeInTheDocument();

        // Go back, change the configuration, and return to review while the save is still in flight.
        fireEvent.click(screen.getByRole('button', { name: 'Back' }));
        fireEvent.change(screen.getByLabelText('A unique identifier to the API in the API ML:'), {
            target: { value: 'zowe.apiml.changed' },
        });
        fireEvent.click(screen.getByRole('button', { name: 'Continue to review' }));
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
        await screen.findByRole('button', { name: 'Save definition' });
        fireEvent.click(screen.getByRole('button', { name: 'Save definition' }));
        await waitFor(() => expect(generateStaticDefinition).toHaveBeenCalled());
        fireEvent.click(screen.getByRole('button', { name: 'Back' }));
        fireEvent.change(screen.getByLabelText('A unique identifier to the API in the API ML:'), {
            target: { value: 'zowe.apiml.changed' },
        });
        fireEvent.click(screen.getByRole('button', { name: 'Continue to review' }));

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
        await screen.findByRole('button', { name: 'Save definition' });
        fireEvent.click(screen.getByRole('button', { name: 'Save definition' }));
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
        await screen.findByRole('button', { name: 'Save definition' });
        fireEvent.click(screen.getByRole('button', { name: 'Save definition' }));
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
        await screen.findByRole('button', { name: 'Save definition' });
        fireEvent.click(screen.getByRole('button', { name: 'Save definition' }));
        const error = await screen.findByTestId('save-permission-error');
        expect(error.textContent).toContain('Access is denied');
        expect(error.textContent).toContain('The existing definition was not changed');
        expect(api.overrideStaticDefinition).not.toHaveBeenCalled();
    });

    it('validates on final review and offers a correction jump when an earlier answer breaks', async () => {
        const api = fakeApi();
        await goToStaticReview(api);
        await screen.findByRole('button', { name: 'Save definition' });
        fireEvent.click(screen.getByRole('button', { name: 'Basics' }));
        fireEvent.change(screen.getByLabelText('A unique identifier for the API (service ID):'), {
            target: { value: '' },
        });
        fireEvent.click(screen.getByRole('button', { name: 'Review' }));
        const errors = screen.getByTestId('review-errors');
        expect(errors.textContent).toContain('A value is required.');
        const save = await screen.findByRole('button', { name: 'Save definition' });
        expect(isDisabled(save)).toBe(true);
        fireEvent.click(screen.getByRole('button', { name: 'Fix in Basics' }));
        expect(screen.getByRole('heading', { name: 'Basics', level: 2 })).toBeInTheDocument();
    });

    it('shows Direct Call to Eureka instructions and a copyable request example without saving', async () => {
        const api = fakeApi();
        renderPage(api);
        chooseMethod('Direct Call to Eureka');
        fireEvent.click(screen.getByRole('button', { name: 'Continue' }));
        expect(screen.getByText(/Send a POST request to the Discovery Service/)).toBeInTheDocument();
        const example = screen.getByTestId('direct-eureka-example').textContent ?? '';
        expect(example).toContain('<serviceId>');
        fireEvent.click(screen.getByRole('button', { name: 'Copy request example' }));
        await waitFor(() => expect(screen.getByTestId('copy-status')).toHaveTextContent('Copied to clipboard.'));
        expect(navigator.clipboard.writeText).toHaveBeenCalledWith(example);
        expect(screen.queryByRole('button', { name: 'Save definition' })).toBeNull();
        expect(screen.queryByTestId('yaml-output')).toBeNull();
        expect(api.checkAuthorization).not.toHaveBeenCalled();
        expect(api.generateStaticDefinition).not.toHaveBeenCalled();
    });
});
