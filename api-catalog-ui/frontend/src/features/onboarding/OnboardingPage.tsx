/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { useCallback, useEffect, useReducer, useRef, useState } from 'react';
import { useNavigate } from 'react-router';
import { catalogPath } from '../../app/routes';
import { navigateQuietly } from '../../app/navigation';
import { onboardingApi } from './api';
import type { OnboardingApi } from './api';
import { definitionFileName, downloadText } from './download';
import { methodById, reviewStepIndex, stepCopy } from './methods';
import type { OnboardingMethod } from './methods';
import { AuthenticationSection, CategorySection, RoutesSection } from './OnboardingFields';
import type { FormContext } from './OnboardingFields';
import { PreviewPanel, YamlText } from './OnboardingPreview';
import { API_CATEGORY, AUTHENTICATION_CATEGORY, ROUTES_CATEGORY, shownIssues } from './presentation';
import { ReviewStep } from './ReviewStep';
import { yamlTextFor } from './yamlOutput';
import { importYaml } from './yamlImport';
import { initialState, isReviewStep, serviceIdFor, validateStep, wizardReducer } from './wizardState';
import type { ImportReport, WizardState } from './wizardState';
import './onboarding.css';

export interface OnboardingPageProps {
    /** API adapter; the application uses the Gateway and static-definition endpoints. */
    api?: OnboardingApi;
}

function readFileText(file: File): Promise<string> {
    if (typeof file.text === 'function') {
        return file.text();
    }
    return new Promise((resolve, reject) => {
        const reader = new FileReader();
        reader.onload = () => resolve(String(reader.result ?? ''));
        reader.onerror = () => reject(new Error('The file could not be read.'));
        reader.readAsText(file);
    });
}

function importSummary(report: ImportReport): string {
    const count = report.unsupported.length;
    if (count === 0) {
        return `Loaded ${report.fileName}. Check the fields before you continue.`;
    }
    const one = count === 1;
    return `Loaded ${report.fileName}. ${count} ${one ? 'value' : 'values'} in the file ${one ? 'is' : 'are'} not supported by Static Onboarding and ${one ? 'was' : 'were'} left out; the review lists ${one ? 'it' : 'them'}.`;
}

function CheckIcon() {
    return (
        <svg viewBox="0 0 16 16" width="14" height="14" aria-hidden="true" focusable="false">
            <path d="M3 8.5l3 3 7-7" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" />
        </svg>
    );
}

interface StepperProps {
    method: OnboardingMethod;
    stepIndex: number;
    maxReached: number;
    onGoTo: (index: number) => void;
}

function Stepper({ method, stepIndex, maxReached, onGoTo }: StepperProps) {
    return (
        <nav aria-label="Onboarding steps" className="onboarding-steps">
            <ol className="onboarding-stepper">
                {method.steps.map((step) => {
                    const current = step.index === stepIndex;
                    const done = step.index < stepIndex;
                    const classes = ['onboarding-step'];
                    if (current) {
                        classes.push('onboarding-step-current');
                    }
                    if (done) {
                        classes.push('onboarding-step-done');
                    }
                    return (
                        <li key={step.key} className={classes.join(' ')} aria-current={current ? 'step' : undefined}>
                            <button type="button" disabled={step.index > maxReached} onClick={() => onGoTo(step.index)}>
                                <span className="onboarding-step-marker" aria-hidden="true">
                                    {done ? <CheckIcon /> : step.index + 1}
                                </span>
                                <span className="onboarding-step-label">{step.label}</span>
                            </button>
                        </li>
                    );
                })}
            </ol>
        </nav>
    );
}

interface ReviewYamlProps {
    yaml: string;
    fileName: string;
    notice: string | null;
    /** Download is the way forward when the server does not allow saving. */
    downloadIsPrimary: boolean;
    onCopy: () => void;
    onDownload: () => void;
}

function ReviewYaml({ yaml, fileName, notice, downloadIsPrimary, onCopy, onDownload }: ReviewYamlProps) {
    return (
        <div className="onboarding-panel onboarding-yaml-panel">
            <div className="onboarding-yaml-toolbar">
                <span className="onboarding-yaml-file" data-testid="yaml-file-name">
                    {fileName}
                </span>
                <button type="button" className="onboarding-button-secondary" onClick={onCopy}>
                    Copy YAML
                </button>
                <button
                    type="button"
                    className={downloadIsPrimary ? 'onboarding-button-primary' : 'onboarding-button-secondary'}
                    onClick={onDownload}
                >
                    Download YAML
                </button>
            </div>
            <pre className="onboarding-yaml" data-testid="yaml-output" aria-label="Generated YAML configuration">
                <YamlText yaml={yaml} />
            </pre>
            <p role="status" className="onboarding-yaml-status" data-testid="copy-status">
                {notice ?? ''}
            </p>
        </div>
    );
}

/**
 * `/#/onboarding` — the onboarding wizard (brief §3 "URL contract", §5 "Wizard acceptance").
 *
 * Four steps (Service, Routes & APIs, Authentication, Review) with a live preview beside the form.
 * Draft values live only in this screen's reducer: nothing is written to the URL, storage or a
 * global store. The route is protected by the shell (`RequireSession`).
 */
export default function OnboardingPage({ api = onboardingApi }: OnboardingPageProps) {
    const navigate = useNavigate();
    const [state, dispatch] = useReducer(wizardReducer, undefined, initialState);
    const [notice, setNotice] = useState<string | null>(null);
    const [maxReached, setMaxReached] = useState(0);
    const [invalidAttempt, setInvalidAttempt] = useState(0);
    const [focusRequest, setFocusRequest] = useState<{ id: string } | null>(null);
    const pageRef = useRef<HTMLDivElement>(null);
    const previewRef = useRef<HTMLElement>(null);
    const lastStepRef = useRef<number>(state.stepIndex);
    const stateRef = useRef<WizardState>(state);
    const method = methodById(state.methodId);
    const onReview = isReviewStep(state);
    const yaml = yamlTextFor(method, state.sets);

    useEffect(() => {
        stateRef.current = state;
    }, [state]);

    // Announce the new step: move focus to its heading whenever the step changes (brief §5).
    useEffect(() => {
        if (lastStepRef.current === state.stepIndex) {
            return;
        }
        lastStepRef.current = state.stepIndex;
        setMaxReached((previous) => Math.max(previous, state.stepIndex));
        setNotice(null);
        pageRef.current?.querySelector<HTMLElement>('[data-step-heading]')?.focus();
    }, [state.stepIndex]);

    // A blocked Continue moves focus to the first field with a problem, opening its disclosure.
    useEffect(() => {
        if (invalidAttempt === 0) {
            return;
        }
        const invalid = pageRef.current?.querySelector<HTMLElement>('.onboarding-form [aria-invalid="true"]');
        const disclosure = invalid?.closest('details');
        if (disclosure !== null && disclosure !== undefined) {
            disclosure.open = true;
        }
        invalid?.focus();
    }, [invalidAttempt]);

    useEffect(() => {
        if (focusRequest !== null) {
            document.getElementById(focusRequest.id)?.focus();
        }
    }, [focusRequest]);

    // A 204 from `/gateway/auth/check` enables direct saving; any other outcome keeps copying only.
    useEffect(() => {
        if (!onReview) {
            return undefined;
        }
        let cancelled = false;
        dispatch({ type: 'authorization', state: 'checking' });
        api.checkAuthorization()
            .then((result) => {
                if (!cancelled) {
                    dispatch({ type: 'authorization', state: result.granted ? 'granted' : 'denied' });
                }
            })
            .catch(() => {
                if (!cancelled) {
                    dispatch({ type: 'authorization', state: 'failed' });
                }
            });
        return () => {
            cancelled = true;
        };
    }, [onReview, api]);

    const handleLeave = useCallback(() => {
        navigateQuietly(navigate, catalogPath());
    }, [navigate]);

    const goTo = useCallback((stepIndex: number) => dispatch({ type: 'go-to', stepIndex }), []);

    const requestFocus = useCallback((id: string) => setFocusRequest({ id }), []);

    const handleContinue = () => {
        if (shownIssues(validateStep(state), state.sets).length > 0) {
            setInvalidAttempt((count) => count + 1);
        }
        dispatch({ type: 'continue' });
    };

    const handleCopy = useCallback(() => {
        setNotice(null);
        if (typeof navigator !== 'undefined' && navigator.clipboard && navigator.clipboard.writeText) {
            navigator.clipboard
                .writeText(yaml)
                .then(() => setNotice('Copied to clipboard.'))
                .catch(() => setNotice('The YAML could not be copied. Select the text and copy it.'));
            return;
        }
        setNotice('The YAML could not be copied. Select the text and copy it.');
    }, [yaml]);

    const fileName = definitionFileName(serviceIdFor(state));
    const handleDownload = useCallback(() => {
        downloadText(yaml, fileName);
        setNotice(`Downloaded ${fileName}.`);
    }, [yaml, fileName]);

    const handleFile = (input: HTMLInputElement) => {
        const file = input.files?.[0];
        if (file === undefined) {
            return;
        }
        readFileText(file)
            .then((content) => {
                dispatch({ type: 'import-result', fileName: file.name, outcome: importYaml(content, method) });
            })
            .catch(() => dispatch({ type: 'import-error', message: 'The file could not be read.' }))
            .finally(() => {
                // Let the same file be chosen again after it was edited.
                input.value = '';
            });
    };

    const showPreview = () => {
        previewRef.current?.focus();
        previewRef.current?.scrollIntoView?.({ block: 'start' });
    };

    const step = method.steps[state.stepIndex];
    const copy = stepCopy(step);
    const stepIssues = shownIssues(validateStep(state), state.sets);
    const context: FormContext = {
        sets: state.sets,
        touched: state.touched,
        showAllErrors: state.stepAttempted,
        issues: stepIssues,
        dispatch,
        requestFocus,
    };
    const categories = method.categories.filter((category) => category.nav === step.label);
    const nextStep = method.steps[state.stepIndex + 1];
    const continueLabel =
        nextStep === undefined || nextStep.index === reviewStepIndex(method)
            ? 'Continue to review'
            : `Continue to ${nextStep.label}`;

    return (
        <div className="onboarding-page apiml-page" ref={pageRef}>
            <div className="onboarding-header">
                <div>
                    <h1>Onboard a new API</h1>
                    <p className="onboarding-intro">
                        Create a static service definition for the API Mediation Layer. Your draft stays on this page
                        until you copy, download or save it.
                    </p>
                </div>
                <div className="onboarding-header-actions">
                    <button
                        type="button"
                        className="onboarding-button-secondary onboarding-preview-jump"
                        onClick={showPreview}
                    >
                        {onReview ? 'Show YAML' : 'Show preview'}
                    </button>
                    <input
                        id="yaml-upload"
                        type="file"
                        className="onboarding-visually-hidden onboarding-import-input"
                        accept=".yaml,.yml,application/yaml,text/yaml"
                        onChange={(event) => handleFile(event.target)}
                    />
                    <label htmlFor="yaml-upload" className="onboarding-button-secondary onboarding-import-label">
                        Import YAML
                    </label>
                </div>
            </div>

            {state.importError !== null && (
                <p role="alert" className="onboarding-error" data-testid="import-error">
                    {state.importError}
                </p>
            )}
            {state.importError === null && state.importReport !== null && (
                <p role="status" className="onboarding-note onboarding-import-status" data-testid="import-status">
                    {importSummary(state.importReport)}
                </p>
            )}

            <Stepper method={method} stepIndex={state.stepIndex} maxReached={maxReached} onGoTo={goTo} />

            <div className={`onboarding-layout${onReview ? ' onboarding-layout-review' : ''}`}>
                <div className="onboarding-panel onboarding-form">
                    {onReview ? (
                        <ReviewStep
                            state={state}
                            dispatch={dispatch}
                            method={method}
                            api={api}
                            latestState={stateRef}
                            onGoTo={goTo}
                            onLeave={handleLeave}
                        />
                    ) : (
                        <section aria-labelledby="onboarding-step-heading">
                            <h2 id="onboarding-step-heading" tabIndex={-1} data-step-heading>
                                {copy.title}
                            </h2>
                            <p className="onboarding-step-intro">{copy.description}</p>
                            {state.stepAttempted && stepIssues.length > 0 && (
                                <p role="alert" className="onboarding-error-summary" data-testid="step-errors">
                                    {`Check the ${stepIssues.length} highlighted ${
                                        stepIssues.length === 1 ? 'field' : 'fields'
                                    } before continuing.`}
                                </p>
                            )}
                            {categories.map((category) => {
                                if (category.text === ROUTES_CATEGORY) {
                                    return <RoutesSection key={category.text} method={method} context={context} />;
                                }
                                if (category.text === API_CATEGORY) {
                                    return null;
                                }
                                if (category.text === AUTHENTICATION_CATEGORY) {
                                    return (
                                        <AuthenticationSection
                                            key={category.text}
                                            category={category}
                                            context={context}
                                        />
                                    );
                                }
                                return <CategorySection key={category.text} category={category} context={context} />;
                            })}
                            <div className="onboarding-actions">
                                {state.stepIndex > 0 && (
                                    <button
                                        type="button"
                                        className="onboarding-button-quiet"
                                        onClick={() => dispatch({ type: 'back' })}
                                    >
                                        Back
                                    </button>
                                )}
                                <button type="button" className="onboarding-button-quiet" onClick={handleLeave}>
                                    Cancel
                                </button>
                                <button type="button" className="onboarding-button-primary" onClick={handleContinue}>
                                    {continueLabel}
                                </button>
                            </div>
                        </section>
                    )}
                </div>
                <aside
                    className="onboarding-aside"
                    aria-label={onReview ? 'Generated YAML' : 'Preview'}
                    tabIndex={-1}
                    ref={previewRef}
                >
                    {onReview ? (
                        <ReviewYaml
                            yaml={yaml}
                            fileName={fileName}
                            notice={notice}
                            downloadIsPrimary={state.authorization !== 'granted' && state.authorization !== 'checking'}
                            onCopy={handleCopy}
                            onDownload={handleDownload}
                        />
                    ) : (
                        <PreviewPanel stepIndex={state.stepIndex} sets={state.sets} yaml={yaml} />
                    )}
                </aside>
            </div>
        </div>
    );
}
