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
import { markPendingStaticChanges } from '../catalog/manageApis';
import { onboardingApi } from './api';
import type { OnboardingApi } from './api';
import {
    DIRECT_EUREKA_INSTRUCTIONS,
    DIRECT_EUREKA_REQUEST_EXAMPLE,
    methodById,
    methodDescription,
    ONBOARDING_METHODS,
    reviewStepIndex,
} from './methods';
import type { CategoryConfig, FieldConfig, FieldValue, OnboardingMethod, OnboardingStep } from './methods';
import { yamlTextFor } from './yamlOutput';
import type { SetValues } from './yamlOutput';
import { importYaml } from './yamlImport';
import {
    findUnresolvedPlaceholders,
    initialState,
    isReviewStep,
    serviceIdFor,
    touchedFieldKey,
    validateAll,
    validateStep,
    visibleFields,
    wizardReducer,
} from './wizardState';
import type { FieldIssue, WizardAction, WizardState } from './wizardState';
import './onboarding.css';

export interface OnboardingPageProps {
    /** API adapter; the application uses the Gateway and static-definition endpoints. */
    api?: OnboardingApi;
}

function slug(value: string): string {
    return value
        .toLowerCase()
        .replace(/[^a-z0-9]+/g, '-')
        .replace(/^-+|-+$/g, '');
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

function fieldCaption(field: FieldConfig): string {
    const parts: string[] = [];
    if (field.optional === true) {
        parts.push('Optional field');
    }
    if (field.lowercase === true) {
        parts.push('Field must be lowercase');
    }
    if (typeof field.maxLength === 'number') {
        parts.push(`Max length is ${field.maxLength} characters`);
    }
    return parts.join('; ');
}

interface FieldRowProps {
    category: CategoryConfig;
    field: FieldConfig;
    setIndex: number;
    values: SetValues;
    showErrors: boolean;
    issue: FieldIssue | undefined;
    onChange: (value: FieldValue) => void;
}

function FieldRow({ category, field, setIndex, values, showErrors, issue, onChange }: FieldRowProps) {
    const id = `onboarding-${slug(category.text)}-${setIndex}-${slug(field.key)}`;
    const caption = fieldCaption(field);
    const describedBy: string[] = [];
    if (field.tooltip !== undefined) {
        describedBy.push(`${id}-help`);
    }
    if (caption !== '') {
        describedBy.push(`${id}-caption`);
    }
    if (showErrors && issue !== undefined) {
        describedBy.push(`${id}-error`);
    }
    const value = values[field.key] === undefined ? field.value : values[field.key];
    const invalid = showErrors && issue !== undefined;

    let control;
    if (typeof field.value === 'boolean') {
        control = (
            <div className="onboarding-checkbox">
                <input
                    id={id}
                    type="checkbox"
                    checked={value === true}
                    aria-invalid={invalid}
                    aria-describedby={describedBy.length === 0 ? undefined : describedBy.join(' ')}
                    onChange={(event) => onChange(event.target.checked)}
                />
                <label htmlFor={id}>{field.question}</label>
            </div>
        );
    } else if (field.options !== undefined) {
        control = (
            <>
                <label htmlFor={id}>{field.question}</label>
                <select
                    id={id}
                    value={String(value)}
                    aria-invalid={invalid}
                    aria-describedby={describedBy.length === 0 ? undefined : describedBy.join(' ')}
                    onChange={(event) => onChange(event.target.value)}
                >
                    {field.options.map((option) => (
                        <option key={option} value={option}>
                            {option}
                        </option>
                    ))}
                </select>
            </>
        );
    } else {
        control = (
            <>
                <label htmlFor={id}>{field.question}</label>
                <input
                    id={id}
                    type={field.type === 'password' ? 'password' : 'text'}
                    value={String(value)}
                    aria-invalid={invalid}
                    aria-describedby={describedBy.length === 0 ? undefined : describedBy.join(' ')}
                    onChange={(event) => onChange(event.target.value)}
                />
            </>
        );
    }

    return (
        <div className="onboarding-field" data-testid={`field-${slug(category.text)}-${setIndex}-${slug(field.key)}`}>
            {control}
            {field.tooltip !== undefined && (
                <p id={`${id}-help`} className="onboarding-help">
                    {field.tooltip}
                </p>
            )}
            {caption !== '' && (
                <p id={`${id}-caption`} className="onboarding-help">
                    {caption}
                </p>
            )}
            {showErrors && issue !== undefined && (
                <p id={`${id}-error`} className="onboarding-field-error">
                    {issue.message}
                </p>
            )}
        </div>
    );
}

interface CategorySectionProps {
    category: CategoryConfig;
    sets: SetValues[];
    touched: Record<string, boolean>;
    showAllErrors: boolean;
    stepIssues: FieldIssue[];
    dispatch: (action: WizardAction) => void;
}

function CategorySection({ category, sets, touched, showAllErrors, stepIssues, dispatch }: CategorySectionProps) {
    const headingId = `onboarding-category-${slug(category.text)}`;
    return (
        <section
            className="onboarding-category"
            aria-labelledby={headingId}
            data-testid={`category-${slug(category.text)}`}
        >
            <h3 id={headingId}>{category.text}</h3>
            {category.help !== undefined && <p className="onboarding-category-help">{category.help}</p>}
            {category.helpUrl !== undefined && (
                <p className="onboarding-category-help">
                    <a href={category.helpUrl.link} target="_blank" rel="noreferrer">
                        {category.helpUrl.title}
                    </a>
                </p>
            )}
            {sets.map((values, setIndex) => (
                // eslint-disable-next-line react/no-array-index-key -- a repeated group is identified by its position in the wizard state
                <fieldset className="onboarding-set" key={`${category.text}-${setIndex}`}>
                    <legend>{category.multiple ? `${category.text} #${setIndex + 1}` : category.text}</legend>
                    {category.multiple && setIndex > 0 && (
                        <button
                            type="button"
                            className="onboarding-secondary"
                            aria-label={`Remove ${category.text} #${setIndex + 1}`}
                            onClick={() => dispatch({ type: 'remove-set', category: category.text, setIndex })}
                        >
                            Remove this group
                        </button>
                    )}
                    {visibleFields(category, values).map((field) => {
                        const issue = stepIssues.find(
                            (entry) =>
                                entry.category === category.text &&
                                entry.field === field.key &&
                                entry.setIndex === setIndex
                        );
                        const showErrors =
                            showAllErrors || touched[touchedFieldKey(category.text, setIndex, field.key)] === true;
                        return (
                            <FieldRow
                                key={field.key}
                                category={category}
                                field={field}
                                setIndex={setIndex}
                                values={values}
                                showErrors={showErrors}
                                issue={issue}
                                onChange={(value) =>
                                    dispatch({
                                        type: 'edit-field',
                                        category: category.text,
                                        setIndex,
                                        field: field.key,
                                        value,
                                    })
                                }
                            />
                        );
                    })}
                </fieldset>
            ))}
            {category.multiple && (
                <button
                    type="button"
                    className="onboarding-secondary"
                    onClick={() => dispatch({ type: 'add-set', category: category.text })}
                >
                    Add another {category.text} group
                </button>
            )}
        </section>
    );
}

interface StepperProps {
    method: OnboardingMethod;
    state: WizardState;
    maxReached: number;
    onGoTo: (index: number) => void;
}

function Stepper({ method, state, maxReached, onGoTo }: StepperProps) {
    return (
        <nav aria-label="Onboarding steps">
            <ol className="onboarding-stepper">
                {method.steps.map((step: OnboardingStep) => {
                    const current = step.index === state.stepIndex;
                    const reachable = step.index === 0 || step.index <= maxReached;
                    return (
                        <li key={step.key} aria-current={current ? 'step' : undefined}>
                            <button
                                type="button"
                                className={current ? 'onboarding-step-current' : undefined}
                                disabled={!reachable}
                                onClick={() => onGoTo(step.index)}
                            >
                                {step.label}
                            </button>
                        </li>
                    );
                })}
            </ol>
        </nav>
    );
}

interface MethodStepProps {
    state: WizardState;
    dispatch: (action: WizardAction) => void;
    onFile: (file: File) => void;
}

function MethodStep({ state, dispatch, onFile }: MethodStepProps) {
    const selected = state.methodId === null ? null : methodById(state.methodId);
    return (
        <section className="onboarding-method-step" aria-labelledby="onboarding-method-heading">
            <h2 id="onboarding-method-heading" tabIndex={-1} data-step-heading>
                Choose an integration method
            </h2>
            <fieldset className="onboarding-methods">
                <legend>Integration method</legend>
                {ONBOARDING_METHODS.map((method) => (
                    <div className="onboarding-method-option" key={method.id}>
                        <input
                            type="radio"
                            id={`method-${method.id}`}
                            name="onboarding-method"
                            value={method.id}
                            checked={state.methodId === method.id}
                            data-method-id={method.id}
                            onChange={() => dispatch({ type: 'select-method', methodId: method.id })}
                        />
                        <label htmlFor={`method-${method.id}`}>{method.name}</label>
                    </div>
                ))}
            </fieldset>
            {selected !== null && (
                <p className="onboarding-method-description" data-testid="method-description">
                    {methodDescription(selected)}
                </p>
            )}
            <section className="onboarding-import" aria-labelledby="onboarding-import-heading">
                <h3 id="onboarding-import-heading">Import a YAML configuration</h3>
                <p>
                    Load a configuration file to prefill the fields of the selected method. The file is read in your
                    browser only.
                </p>
                <label htmlFor="yaml-upload">YAML file</label>
                <input
                    id="yaml-upload"
                    type="file"
                    accept=".yaml,.yml,application/yaml,text/yaml"
                    disabled={selected === null}
                    onChange={(event) => {
                        const input = event.target;
                        const file = input.files && input.files[0];
                        if (file !== undefined && file !== null) {
                            onFile(file);
                        }
                    }}
                />
                {state.importError !== null && (
                    <p role="alert" className="onboarding-error" data-testid="import-error">
                        {state.importError}
                    </p>
                )}
                {state.importReport !== null && (
                    <p role="status" data-testid="import-status">
                        Loaded {state.importReport.fileName}.
                        {state.importReport.unsupported.length > 0
                            ? ` ${state.importReport.unsupported.length} value(s) in the file are not supported by this method; the review step lists them.`
                            : ''}
                    </p>
                )}
            </section>
        </section>
    );
}

interface ReviewProps {
    state: WizardState;
    dispatch: (action: WizardAction) => void;
    method: OnboardingMethod;
    api: OnboardingApi;
    copied: boolean;
    /** Latest committed wizard state, so an in-flight save can be matched against current inputs. */
    latestState: { current: WizardState };
    onCopy: (text: string) => void;
    onLeave: () => void;
}

function ReviewStep({ state, dispatch, method, api, copied, latestState, onCopy, onLeave }: ReviewProps) {
    const reviewIndex = reviewStepIndex(method);
    const isStatic = method.id === 'static-onboarding';
    const issues = validateAll(state);
    const unresolved = findUnresolvedPlaceholders(state);
    const serviceId = serviceIdFor(state);
    const yamlText = method.kind === 'direct-eureka' ? '' : yamlTextFor(method, state.sets);
    const outputText = method.kind === 'direct-eureka' ? DIRECT_EUREKA_REQUEST_EXAMPLE : yamlText;
    const saving = state.saveOutcome.kind === 'saving';
    const canSave = isStatic && state.authorization === 'granted' && issues.length === 0 && serviceId !== '' && !saving;
    const conflictOutcome = state.saveOutcome.kind === 'conflict' ? state.saveOutcome : null;
    const conflictVisible = conflictOutcome !== null;
    const saveButtonRef = useRef<HTMLButtonElement>(null);
    const conflictHeadingRef = useRef<HTMLHeadingElement>(null);
    const hadConflictRef = useRef(false);

    // Move focus into the overwrite confirmation when it appears, and back to Save when dismissed.
    useEffect(() => {
        if (conflictVisible) {
            conflictHeadingRef.current?.focus();
        } else if (hadConflictRef.current && state.saveOutcome.kind === 'idle') {
            saveButtonRef.current?.focus();
        }
        hadConflictRef.current = conflictVisible;
    }, [conflictVisible, state.saveOutcome.kind]);

    // Escape closes the overwrite confirmation while it is open.
    useEffect(() => {
        if (!conflictVisible) {
            return undefined;
        }
        const onKeyDown = (event: KeyboardEvent) => {
            if (event.key === 'Escape') {
                event.preventDefault();
                dispatch({ type: 'dismiss-conflict' });
            }
        };
        document.addEventListener('keydown', onKeyDown);
        return () => document.removeEventListener('keydown', onKeyDown);
    }, [conflictVisible, dispatch]);

    /** True while the reviewed service ID and YAML still match the payload a request carried. */
    const reviewStillMatches = (requestedServiceId: string, requestedYaml: string): boolean => {
        const latest = latestState.current;
        return (
            latest.methodId === method.id &&
            serviceIdFor(latest) === requestedServiceId &&
            yamlTextFor(method, latest.sets) === requestedYaml
        );
    };

    const handleSave = async () => {
        if (!canSave) {
            return;
        }
        const requestedServiceId = serviceId;
        const requestedYaml = yamlText;
        dispatch({ type: 'save-outcome', outcome: { kind: 'saving' } });
        const auth = await api.checkAuthorization();
        if (!reviewStillMatches(requestedServiceId, requestedYaml)) {
            return;
        }
        if (!auth.granted) {
            dispatch({ type: 'authorization', state: 'denied' });
            dispatch({
                type: 'save-outcome',
                outcome: {
                    kind: 'permission',
                    message: auth.reason ?? 'The server did not confirm the permission to save.',
                },
            });
            return;
        }
        dispatch({ type: 'authorization', state: 'granted' });
        const result = await api.generateStaticDefinition(requestedYaml, requestedServiceId);
        if (!reviewStillMatches(requestedServiceId, requestedYaml)) {
            return;
        }
        if (result.status === 'created') {
            markPendingStaticChanges(requestedServiceId);
            dispatch({ type: 'save-outcome', outcome: { kind: 'saved', serviceId: requestedServiceId } });
        } else if (result.status === 'conflict') {
            dispatch({
                type: 'save-outcome',
                outcome: { kind: 'conflict', serviceId: requestedServiceId, yaml: requestedYaml },
            });
        } else if (result.statusCode === 401 || result.statusCode === 403) {
            dispatch({ type: 'authorization', state: 'denied' });
            dispatch({
                type: 'save-outcome',
                outcome: {
                    kind: 'permission',
                    message: result.message ?? 'The server refused the request.',
                },
            });
        } else {
            dispatch({
                type: 'save-outcome',
                outcome: {
                    kind: 'error',
                    message: result.message ?? `The server answered ${result.statusCode}.`,
                },
            });
        }
    };

    const handleOverride = async (serviceIdToOverride: string, yamlToOverride: string) => {
        dispatch({ type: 'save-outcome', outcome: { kind: 'saving' } });
        const auth = await api.checkAuthorization();
        if (!reviewStillMatches(serviceIdToOverride, yamlToOverride)) {
            return;
        }
        if (!auth.granted) {
            dispatch({ type: 'authorization', state: 'denied' });
            dispatch({
                type: 'save-outcome',
                outcome: {
                    kind: 'permission',
                    message: auth.reason ?? 'The server did not confirm the permission to save.',
                },
            });
            return;
        }
        dispatch({ type: 'authorization', state: 'granted' });
        const result = await api.overrideStaticDefinition(yamlToOverride, serviceIdToOverride);
        if (!reviewStillMatches(serviceIdToOverride, yamlToOverride)) {
            return;
        }
        if (result.status === 'created') {
            markPendingStaticChanges(serviceIdToOverride);
            dispatch({ type: 'save-outcome', outcome: { kind: 'saved', serviceId: serviceIdToOverride } });
        } else if (result.statusCode === 401 || result.statusCode === 403) {
            dispatch({ type: 'authorization', state: 'denied' });
            dispatch({
                type: 'save-outcome',
                outcome: {
                    kind: 'permission',
                    message: result.message ?? 'The server refused the request.',
                },
            });
        } else {
            dispatch({
                type: 'save-outcome',
                outcome: {
                    kind: 'error',
                    message: result.message ?? `The server answered ${result.statusCode}.`,
                },
            });
        }
    };

    return (
        <section aria-labelledby="onboarding-review-heading">
            <h2 id="onboarding-review-heading" tabIndex={-1} data-step-heading>
                Review
            </h2>

            {method.kind === 'direct-eureka' && (
                <div className="onboarding-direct-eureka">
                    <p>{DIRECT_EUREKA_INSTRUCTIONS}</p>
                    <pre
                        className="onboarding-output"
                        data-testid="direct-eureka-example"
                        aria-label="Direct Call to Eureka request example"
                    >
                        {DIRECT_EUREKA_REQUEST_EXAMPLE}
                    </pre>
                    <button type="button" onClick={() => onCopy(DIRECT_EUREKA_REQUEST_EXAMPLE)}>
                        Copy request example
                    </button>
                    {copied && (
                        <span role="status" data-testid="copy-status">
                            Copied to clipboard.
                        </span>
                    )}
                </div>
            )}

            {method.kind !== 'direct-eureka' && (
                <>
                    {issues.length > 0 && (
                        <section role="alert" className="onboarding-error" data-testid="review-errors">
                            <h3>Fix these problems before saving</h3>
                            <ul>
                                {issues.map((issue) => (
                                    <li key={`${issue.category}-${issue.setIndex}-${issue.field}-${issue.message}`}>
                                        <span>
                                            {issue.label} ({issue.category} #{issue.setIndex + 1}): {issue.message}
                                        </span>{' '}
                                        <button
                                            type="button"
                                            onClick={() => dispatch({ type: 'go-to', stepIndex: issue.stepIndex })}
                                        >
                                            Fix in {method.steps[issue.stepIndex]?.label ?? 'step'}
                                        </button>
                                    </li>
                                ))}
                            </ul>
                        </section>
                    )}

                    {state.importReport !== null && state.importReport.unsupported.length > 0 && (
                        <section className="onboarding-warning" data-testid="unsupported-fields">
                            <h3>Fields not included in the generated definition</h3>
                            <p>
                                These values were found in {state.importReport.fileName} and are not supported by this
                                method. They are left out of the configuration below.
                            </p>
                            <ul>
                                {state.importReport.unsupported.map((entry) => (
                                    <li key={entry.path}>
                                        <code>{entry.path}</code>: {entry.message}
                                    </li>
                                ))}
                            </ul>
                        </section>
                    )}

                    {unresolved.length > 0 && (
                        <section className="onboarding-warning" data-testid="unresolved-placeholders">
                            <h3>Unresolved placeholders</h3>
                            <p>
                                The configuration keeps these placeholders as written. Check that your enabler or
                                deployment supplies them before you use the generated file.
                            </p>
                            <ul>
                                {unresolved.map((entry) => (
                                    <li key={`${entry.category}-${entry.setIndex}-${entry.field}-${entry.token}`}>
                                        <code>{`\${${entry.token}}`}</code> in {entry.category} &rsaquo; {entry.field}
                                        {entry.setIndex > 0 ? ` #${entry.setIndex + 1}` : ''}
                                    </li>
                                ))}
                            </ul>
                        </section>
                    )}

                    <section aria-labelledby="onboarding-output-heading">
                        <h3 id="onboarding-output-heading">Generated configuration</h3>
                        <pre
                            className="onboarding-output"
                            data-testid="yaml-output"
                            aria-label="Generated YAML configuration"
                        >
                            {yamlText}
                        </pre>
                        <button type="button" onClick={() => onCopy(outputText)}>
                            Copy YAML
                        </button>
                        {copied && (
                            <span role="status" data-testid="copy-status">
                                Copied to clipboard.
                            </span>
                        )}
                    </section>

                    {isStatic && (
                        <section aria-labelledby="onboarding-save-heading" className="onboarding-save">
                            <h3 id="onboarding-save-heading">Save the static definition</h3>
                            {state.authorization === 'checking' && (
                                <p role="status" data-testid="save-checking">
                                    Checking your permission to save…
                                </p>
                            )}
                            {state.authorization === 'granted' && (
                                <>
                                    <p>
                                        Saving writes a static definition file for service ID{' '}
                                        <code>{serviceId === '' ? '(missing)' : serviceId}</code>. The API Catalog
                                        reloads static definitions separately; saving does not refresh the Catalog list.
                                    </p>
                                    <button type="button" onClick={handleSave} disabled={!canSave} ref={saveButtonRef}>
                                        Save definition
                                    </button>
                                    {issues.length > 0 && (
                                        <p className="onboarding-help">Fix the problems listed above before saving.</p>
                                    )}
                                </>
                            )}
                            {(state.authorization === 'denied' ||
                                state.authorization === 'failed' ||
                                state.authorization === 'unknown') && (
                                <p role="status" data-testid="save-unavailable">
                                    Direct saving requires the ZOWE APIML.SERVICES READ permission, which the server did
                                    not confirm. The configuration above is still available to copy.
                                </p>
                            )}

                            {state.saveOutcome.kind === 'saving' && (
                                <p role="status" data-testid="save-saving">
                                    Saving the static definition…
                                </p>
                            )}
                            {state.saveOutcome.kind === 'saved' && (
                                <div role="status" className="onboarding-success" data-testid="save-success">
                                    Saved the static definition for service ID{' '}
                                    <code>{state.saveOutcome.serviceId}</code>. Saving and reloading are separate:
                                    refresh static APIs in the API Catalog to display the saved service.
                                </div>
                            )}
                            {state.saveOutcome.kind === 'error' && (
                                <p role="alert" className="onboarding-error" data-testid="save-error">
                                    The static definition was not saved: {state.saveOutcome.message}. Your inputs are
                                    unchanged.
                                </p>
                            )}
                            {state.saveOutcome.kind === 'permission' && (
                                <p role="alert" className="onboarding-error" data-testid="save-permission-error">
                                    Direct saving is not permitted: {state.saveOutcome.message} The existing definition
                                    was not changed and your inputs are unchanged.
                                </p>
                            )}
                            {conflictOutcome !== null && (
                                <section
                                    role="alertdialog"
                                    aria-labelledby="onboarding-override-heading"
                                    className="onboarding-conflict"
                                    data-testid="override-confirmation"
                                >
                                    <h4
                                        id="onboarding-override-heading"
                                        tabIndex={-1}
                                        ref={conflictHeadingRef}
                                        data-testid="override-heading"
                                    >
                                        Overwrite the existing static definition for{' '}
                                        <code>{conflictOutcome.serviceId}</code>?
                                    </h4>
                                    <p>
                                        A static definition with this service ID already exists. Confirm to overwrite it
                                        with exactly the reviewed service ID and payload below; cancel to keep the
                                        existing definition unchanged and continue editing.
                                    </p>
                                    <p>
                                        Service ID: <code>{conflictOutcome.serviceId}</code>
                                    </p>
                                    <pre className="onboarding-output" data-testid="override-payload">
                                        {conflictOutcome.yaml}
                                    </pre>
                                    <button
                                        type="button"
                                        onClick={() => handleOverride(conflictOutcome.serviceId, conflictOutcome.yaml)}
                                        disabled={saving}
                                    >
                                        Overwrite definition
                                    </button>
                                    <button
                                        type="button"
                                        className="onboarding-secondary"
                                        onClick={() => dispatch({ type: 'dismiss-conflict' })}
                                    >
                                        Keep editing
                                    </button>
                                </section>
                            )}
                        </section>
                    )}
                </>
            )}

            <div className="onboarding-actions">
                <button type="button" onClick={() => dispatch({ type: 'back' })} disabled={state.stepIndex <= 0}>
                    Back
                </button>
                <button type="button" className="onboarding-secondary" onClick={onLeave}>
                    Cancel
                </button>
            </div>
            <p className="onboarding-help" aria-hidden="true">
                {`Step ${reviewIndex + 1} of ${method.steps.length}`}
            </p>
        </section>
    );
}

/**
 * `/#/onboarding` — the onboarding wizard (brief §3 "URL contract", §5 "Wizard acceptance").
 *
 * Draft values live only in this screen's reducer: nothing is written to the URL, storage or a
 * global store. The route is protected by the shell (`RequireSession`).
 */
export default function OnboardingPage({ api = onboardingApi }: OnboardingPageProps) {
    const navigate = useNavigate();
    const [state, dispatch] = useReducer(wizardReducer, undefined, initialState);
    const [copied, setCopied] = useState(false);
    const [maxReached, setMaxReached] = useState(0);
    const lastMethodRef = useRef<string | null>(null);
    const pageRef = useRef<HTMLDivElement>(null);
    const lastStepRef = useRef<number>(state.stepIndex);
    const stateRef = useRef<WizardState>(state);
    const method = state.methodId === null ? null : methodById(state.methodId);

    useEffect(() => {
        stateRef.current = state;
    }, [state]);

    // Announce the new step: move focus to its heading whenever the step changes (brief §5).
    useEffect(() => {
        if (lastStepRef.current === state.stepIndex) {
            return;
        }
        lastStepRef.current = state.stepIndex;
        const heading = pageRef.current?.querySelector<HTMLElement>('[data-step-heading]');
        heading?.focus();
    }, [state.stepIndex]);

    useEffect(() => {
        if (state.methodId === lastMethodRef.current) {
            setMaxReached((previous) => Math.max(previous, state.stepIndex));
        } else {
            setMaxReached(state.stepIndex);
        }
        lastMethodRef.current = state.methodId;
    }, [state.methodId, state.stepIndex]);

    const onReview = method !== null && isReviewStep(state);
    const staticReview = onReview && method?.id === 'static-onboarding';

    // A 204 from `/gateway/auth/check` enables direct saving; any other outcome keeps copying only.
    useEffect(() => {
        if (!staticReview) {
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
    }, [staticReview, api]);

    const handleLeave = useCallback(() => {
        navigateQuietly(navigate, catalogPath());
    }, [navigate]);

    const handleCopy = useCallback((text: string) => {
        setCopied(false);
        if (typeof navigator !== 'undefined' && navigator.clipboard && navigator.clipboard.writeText) {
            navigator.clipboard
                .writeText(text)
                .then(() => setCopied(true))
                .catch(() => setCopied(false));
            return;
        }
        try {
            const area = document.createElement('textarea');
            area.value = text;
            area.setAttribute('readonly', '');
            area.style.position = 'fixed';
            area.style.opacity = '0';
            document.body.appendChild(area);
            area.select();
            const successful = typeof document.execCommand === 'function' && document.execCommand('copy');
            document.body.removeChild(area);
            setCopied(successful);
        } catch {
            setCopied(false);
        }
    }, []);

    const handleFile = useCallback(
        (file: File) => {
            if (method === null) {
                return;
            }
            readFileText(file)
                .then((text) => {
                    dispatch({ type: 'import-result', fileName: file.name, outcome: importYaml(text, method) });
                })
                .catch(() => {
                    dispatch({ type: 'import-error', message: 'The file could not be read.' });
                });
        },
        [method]
    );

    if (method === null) {
        return (
            <div className="onboarding-page apiml-page" ref={pageRef}>
                <h1>Onboard a new API</h1>
                <p className="onboarding-intro">
                    Choose the integration method for your service and generate a valid configuration. Draft values stay
                    in this page until you copy or save the result.
                </p>
                <MethodStep state={state} dispatch={dispatch} onFile={handleFile} />
                <div className="onboarding-actions">
                    <button
                        type="button"
                        onClick={() => dispatch({ type: 'continue' })}
                        disabled={state.methodId === null}
                    >
                        Continue
                    </button>
                    <button type="button" className="onboarding-secondary" onClick={handleLeave}>
                        Cancel
                    </button>
                </div>
            </div>
        );
    }

    const step = method.steps[state.stepIndex];
    const stepIssues = validateStep(state);
    const showAllErrors = state.stepAttempted;
    const categories = step === undefined ? [] : method.categories.filter((category) => category.nav === step.label);
    const isLastFieldStep = step !== undefined && step.key !== 'review' && step.index === reviewStepIndex(method) - 1;

    return (
        <div className="onboarding-page apiml-page" ref={pageRef}>
            <h1>Onboard a new API</h1>
            <p className="onboarding-intro">
                Generate a configuration for <strong>{method.name}</strong>. Draft values stay on this page and are
                never written to the address bar.
            </p>
            <Stepper
                method={method}
                state={state}
                maxReached={maxReached}
                onGoTo={(stepIndex) => dispatch({ type: 'go-to', stepIndex })}
            />
            {step !== undefined && step.key === 'review' && (
                <ReviewStep
                    state={state}
                    dispatch={dispatch}
                    method={method}
                    api={api}
                    copied={copied}
                    latestState={stateRef}
                    onCopy={handleCopy}
                    onLeave={handleLeave}
                />
            )}
            {step !== undefined && step.key !== 'review' && step.key !== 'method' && (
                <section aria-labelledby="onboarding-step-heading">
                    <h2 id="onboarding-step-heading" tabIndex={-1} data-step-heading>
                        {step.label}
                    </h2>
                    {state.stepAttempted && stepIssues.length > 0 && (
                        <div role="alert" className="onboarding-error" data-testid="step-errors">
                            <p>Fix these problems before continuing:</p>
                            <ul>
                                {stepIssues.map((issue) => (
                                    <li key={`${issue.category}-${issue.setIndex}-${issue.field}-${issue.message}`}>
                                        {issue.label} ({issue.category} #{issue.setIndex + 1}): {issue.message}
                                    </li>
                                ))}
                            </ul>
                        </div>
                    )}
                    {categories.map((category) => (
                        <CategorySection
                            key={category.text}
                            category={category}
                            sets={state.sets[category.text] ?? [{}]}
                            touched={state.touched}
                            showAllErrors={showAllErrors}
                            stepIssues={stepIssues}
                            dispatch={dispatch}
                        />
                    ))}
                    <div className="onboarding-actions">
                        <button
                            type="button"
                            onClick={() => dispatch({ type: 'back' })}
                            disabled={state.stepIndex <= 0}
                        >
                            Back
                        </button>
                        <button type="button" className="onboarding-secondary" onClick={handleLeave}>
                            Cancel
                        </button>
                        <button type="button" onClick={() => dispatch({ type: 'continue' })}>
                            {isLastFieldStep ? 'Continue to review' : 'Continue'}
                        </button>
                    </div>
                </section>
            )}
            {step !== undefined && step.key === 'method' && (
                <>
                    <MethodStep state={state} dispatch={dispatch} onFile={handleFile} />
                    <div className="onboarding-actions">
                        <button type="button" onClick={() => dispatch({ type: 'continue' })}>
                            Continue
                        </button>
                        <button type="button" className="onboarding-secondary" onClick={handleLeave}>
                            Cancel
                        </button>
                    </div>
                </>
            )}
        </div>
    );
}
