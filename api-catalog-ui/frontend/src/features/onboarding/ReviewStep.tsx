/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { useEffect, useRef } from 'react';
import type { ReactNode } from 'react';
import { markPendingStaticChanges } from '../catalog/manageApis';
import type { OnboardingApi } from './api';
import { stepCopy } from './methods';
import type { OnboardingMethod } from './methods';
import {
    API_CATEGORY,
    AUTHENTICATION_CATEGORY,
    authSchemeDescription,
    fieldLabel,
    INSTANCES_CATEGORY,
    issueLabel,
    ROUTES_CATEGORY,
    shownIssues,
} from './presentation';
import { mapRoute } from './routeMapping';
import { findUnresolvedPlaceholders, serviceIdFor, validateAll } from './wizardState';
import type { SaveOutcome, WizardAction, WizardState } from './wizardState';
import { yamlTextFor } from './yamlOutput';

function text(value: unknown): string {
    return value === undefined || value === null ? '' : String(value);
}

function address(parts: { prefix: string; route: string; endpoint: string }): string {
    return `${parts.prefix}${parts.route}${parts.endpoint}`;
}

interface SummaryGroupProps {
    title: string;
    stepIndex: number;
    onEdit: (stepIndex: number) => void;
    children: ReactNode;
}

function SummaryGroup({ title, stepIndex, onEdit, children }: SummaryGroupProps) {
    return (
        <div className="onboarding-summary-group">
            <div className="onboarding-summary-head">
                <h3>{title}</h3>
                <button
                    type="button"
                    className="onboarding-button-link"
                    aria-label={`Edit ${title}`}
                    onClick={() => onEdit(stepIndex)}
                >
                    Edit
                </button>
            </div>
            {children}
        </div>
    );
}

function Summary({ state, onEdit }: { state: WizardState; onEdit: (stepIndex: number) => void }) {
    const { sets } = state;
    const basic = sets['Basic info']?.[0] ?? {};
    const description = text(sets.Description?.[0]?.description);
    const instances = (sets[INSTANCES_CATEGORY] ?? [])
        .map((set) => text(set.instanceBaseUrls))
        .filter((url) => url !== '');
    const routes = sets[ROUTES_CATEGORY] ?? [];
    const apis = sets[API_CATEGORY] ?? [];
    const scheme = text(sets[AUTHENTICATION_CATEGORY]?.[0]?.scheme);
    const serviceId = serviceIdFor(state);
    return (
        <div className="onboarding-summary" data-testid="review-summary">
            <SummaryGroup title="Service" stepIndex={0} onEdit={onEdit}>
                <p>
                    <strong>{text(basic.title) || 'No display name'}</strong>{' '}
                    <code>{serviceId || 'no service ID'}</code>
                </p>
                {description !== '' && <p className="onboarding-summary-muted">{description}</p>}
                <ul>
                    {instances.map((url) => (
                        <li key={url}>
                            <code>{url}</code>
                        </li>
                    ))}
                </ul>
            </SummaryGroup>
            <SummaryGroup title="Routes & APIs" stepIndex={1} onEdit={onEdit}>
                <ul>
                    {routes.map((route, index) => {
                        const mapping = mapRoute({
                            serviceId,
                            gatewayUrl: text(route.gatewayUrl),
                            serviceRelativeUrl: text(route.serviceRelativeUrl),
                            baseUrl: instances[0] ?? '',
                            endpoint: '',
                        });
                        return (
                            // eslint-disable-next-line react/no-array-index-key -- routes are numbered by position
                            <li key={`route-${index}`}>
                                <code>{`${address(mapping.gateway)} → ${address(mapping.service)}`}</code>
                            </li>
                        );
                    })}
                    {apis.map((apiSet, index) => (
                        // eslint-disable-next-line react/no-array-index-key -- APIs are numbered by position
                        <li key={`api-${index}`}>{`${text(apiSet.apiId)} · ${text(apiSet.version)}`}</li>
                    ))}
                </ul>
            </SummaryGroup>
            <SummaryGroup title="Authentication" stepIndex={2} onEdit={onEdit}>
                <p>
                    <code>{scheme}</code>{' '}
                    <span className="onboarding-summary-muted">{authSchemeDescription(scheme)}</span>
                </p>
            </SummaryGroup>
        </div>
    );
}

function SaveStatus({ state, serviceId }: { state: WizardState; serviceId: string }) {
    const outcome: SaveOutcome = state.saveOutcome;
    return (
        <>
            {state.authorization === 'checking' && (
                <p role="status" className="onboarding-note" data-testid="save-checking">
                    Checking your permission to save…
                </p>
            )}
            {state.authorization === 'granted' && outcome.kind !== 'saved' && (
                <p className="onboarding-note">
                    Saving writes a static definition file for service ID{' '}
                    <code>{serviceId === '' ? '(missing)' : serviceId}</code>. It does not refresh the API Catalog;
                    refresh static APIs afterwards to display the service.
                </p>
            )}
            {(state.authorization === 'denied' ||
                state.authorization === 'failed' ||
                state.authorization === 'unknown') && (
                <p role="status" className="onboarding-warning" data-testid="save-unavailable">
                    Direct saving requires the ZOWE APIML.SERVICES READ permission, which the server did not confirm.
                    Copy or download the YAML and pass it to your administrator.
                </p>
            )}
            {outcome.kind === 'saving' && (
                <p role="status" className="onboarding-note" data-testid="save-saving">
                    Saving the static definition…
                </p>
            )}
            {outcome.kind === 'saved' && (
                <div role="status" className="onboarding-success" data-testid="save-success">
                    <p>
                        Saved the static definition for service ID <code>{outcome.serviceId}</code>. Saving and
                        reloading are separate: refresh static APIs in the API Catalog to display the saved service.
                    </p>
                    <p>
                        <strong>Next:</strong> in the API Catalog, open <strong>Manage APIs</strong> and choose{' '}
                        <strong>Refresh static APIs</strong>.
                    </p>
                </div>
            )}
            {outcome.kind === 'error' && (
                <p role="alert" className="onboarding-error" data-testid="save-error">
                    The static definition was not saved: {outcome.message}. Your inputs are unchanged.
                </p>
            )}
            {outcome.kind === 'permission' && (
                <p role="alert" className="onboarding-error" data-testid="save-permission-error">
                    Direct saving is not permitted: {outcome.message} The existing definition was not changed and your
                    inputs are unchanged.
                </p>
            )}
        </>
    );
}

export interface ReviewStepProps {
    state: WizardState;
    dispatch: (action: WizardAction) => void;
    method: OnboardingMethod;
    api: OnboardingApi;
    /** Latest committed wizard state, so an in-flight save can be matched against current inputs. */
    latestState: { current: WizardState };
    onGoTo: (stepIndex: number) => void;
    onLeave: () => void;
}

export function ReviewStep({ state, dispatch, method, api, latestState, onGoTo, onLeave }: ReviewStepProps) {
    const reviewStep = method.steps[method.steps.length - 1];
    const issues = shownIssues(validateAll(state), state.sets);
    const unresolved = findUnresolvedPlaceholders(state);
    const serviceId = serviceIdFor(state);
    const yamlText = yamlTextFor(method, state.sets);
    const saving = state.saveOutcome.kind === 'saving';
    const saved = state.saveOutcome.kind === 'saved';
    const canSave = state.authorization === 'granted' && issues.length === 0 && serviceId !== '' && !saving;
    const offersSave = (state.authorization === 'granted' || state.authorization === 'checking') && !saved;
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
        return serviceIdFor(latest) === requestedServiceId && yamlTextFor(method, latest.sets) === requestedYaml;
    };

    const refuse = (message: string) => {
        dispatch({ type: 'authorization', state: 'denied' });
        dispatch({ type: 'save-outcome', outcome: { kind: 'permission', message } });
    };

    const markSaved = (savedServiceId: string) => {
        // The Catalog shows a saved definition as pending until static APIs are refreshed.
        markPendingStaticChanges(savedServiceId);
        dispatch({ type: 'save-outcome', outcome: { kind: 'saved', serviceId: savedServiceId } });
    };

    /** Check the permission again right before a write, then send exactly the reviewed payload. */
    const write = async (requestedServiceId: string, requestedYaml: string, override: boolean) => {
        dispatch({ type: 'save-outcome', outcome: { kind: 'saving' } });
        const auth = await api.checkAuthorization();
        if (!reviewStillMatches(requestedServiceId, requestedYaml)) {
            return;
        }
        if (!auth.granted) {
            refuse(auth.reason ?? 'The server did not confirm the permission to save.');
            return;
        }
        dispatch({ type: 'authorization', state: 'granted' });
        const result = override
            ? await api.overrideStaticDefinition(requestedYaml, requestedServiceId)
            : await api.generateStaticDefinition(requestedYaml, requestedServiceId);
        if (!reviewStillMatches(requestedServiceId, requestedYaml)) {
            return;
        }
        if (result.status === 'created') {
            markSaved(requestedServiceId);
        } else if (result.status === 'conflict' && !override) {
            dispatch({
                type: 'save-outcome',
                outcome: { kind: 'conflict', serviceId: requestedServiceId, yaml: requestedYaml },
            });
        } else if (result.statusCode === 401 || result.statusCode === 403) {
            refuse(result.message ?? 'The server refused the request.');
        } else {
            dispatch({
                type: 'save-outcome',
                outcome: { kind: 'error', message: result.message ?? `The server answered ${result.statusCode}.` },
            });
        }
    };

    const handleSave = () => {
        if (canSave) {
            write(serviceId, yamlText, false);
        }
    };

    return (
        <section aria-labelledby="onboarding-step-heading" className="onboarding-review">
            <h2 id="onboarding-step-heading" tabIndex={-1} data-step-heading>
                {stepCopy(reviewStep).title}
            </h2>
            <p className="onboarding-step-intro">{stepCopy(reviewStep).description}</p>

            {issues.length > 0 && (
                <section role="alert" className="onboarding-error" data-testid="review-errors">
                    <h3>Fix these problems before saving</h3>
                    <ul>
                        {issues.map((issue) => (
                            <li key={`${issue.category}-${issue.setIndex}-${issue.field}-${issue.message}`}>
                                <span>{`${issueLabel(issue)}: ${issue.message}`}</span>{' '}
                                <button
                                    type="button"
                                    className="onboarding-button-link"
                                    onClick={() => onGoTo(issue.stepIndex)}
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
                    <h3>Left out of the generated definition</h3>
                    <p>
                        {state.importReport.fileName} contains values Static Onboarding does not support. Keep the
                        original file if you still need them.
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
                        The definition keeps these placeholders as written. Make sure your deployment supplies them
                        before you use the file.
                    </p>
                    <ul>
                        {unresolved.map((entry) => (
                            <li key={`${entry.category}-${entry.setIndex}-${entry.field}-${entry.token}`}>
                                <code>{`\${${entry.token}}`}</code> in{' '}
                                {issueLabel({
                                    category: entry.category,
                                    setIndex: entry.setIndex,
                                    label: fieldLabel(method, entry.category, entry.field),
                                })}
                            </li>
                        ))}
                    </ul>
                </section>
            )}

            <Summary state={state} onEdit={onGoTo} />

            <section aria-label="Save the static definition" className="onboarding-save">
                <SaveStatus state={state} serviceId={serviceId} />
                {conflictOutcome !== null && (
                    <section
                        role="alertdialog"
                        aria-labelledby="onboarding-override-heading"
                        className="onboarding-conflict"
                        data-testid="override-confirmation"
                    >
                        <h3
                            id="onboarding-override-heading"
                            tabIndex={-1}
                            ref={conflictHeadingRef}
                            data-testid="override-heading"
                        >
                            Overwrite the existing static definition for <code>{conflictOutcome.serviceId}</code>?
                        </h3>
                        <p>
                            A static definition with this service ID already exists. Confirm to overwrite it with
                            exactly the reviewed service ID and payload below; keep editing to leave the existing
                            definition unchanged.
                        </p>
                        <pre className="onboarding-yaml" data-testid="override-payload">
                            {conflictOutcome.yaml}
                        </pre>
                        <div className="onboarding-actions">
                            <button
                                type="button"
                                className="onboarding-button-quiet"
                                onClick={() => dispatch({ type: 'dismiss-conflict' })}
                            >
                                Keep editing
                            </button>
                            <button
                                type="button"
                                className="onboarding-button-danger"
                                onClick={() => write(conflictOutcome.serviceId, conflictOutcome.yaml, true)}
                                disabled={saving}
                            >
                                Overwrite definition
                            </button>
                        </div>
                    </section>
                )}
            </section>

            <div className="onboarding-actions">
                <button type="button" className="onboarding-button-quiet" onClick={() => onGoTo(state.stepIndex - 1)}>
                    Back
                </button>
                {!saved && (
                    <button type="button" className="onboarding-button-quiet" onClick={onLeave}>
                        Cancel
                    </button>
                )}
                {offersSave && (
                    <button
                        type="button"
                        className="onboarding-button-primary"
                        onClick={handleSave}
                        disabled={!canSave}
                        ref={saveButtonRef}
                    >
                        {saving ? 'Saving…' : 'Save definition'}
                    </button>
                )}
                {saved && (
                    <button type="button" className="onboarding-button-primary" onClick={onLeave}>
                        Open API Catalog
                    </button>
                )}
            </div>
        </section>
    );
}
