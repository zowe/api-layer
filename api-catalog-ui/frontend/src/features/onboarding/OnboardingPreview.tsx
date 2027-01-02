/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { Fragment, useState } from 'react';
import { mapRoute } from './routeMapping';
import type { AddressParts } from './routeMapping';
import { INSTANCES_CATEGORY, ROUTES_CATEGORY } from './presentation';
import type { SetValues } from './yamlOutput';

function text(value: unknown): string {
    return value === undefined || value === null ? '' : String(value);
}

/** The first value of a field across the categories (the service ID and names live in one set). */
function firstValue(sets: Record<string, SetValues[]>, fieldKey: string): string {
    const owner = Object.values(sets).find((categorySets) => categorySets[0]?.[fieldKey] !== undefined);
    return text(owner?.[0]?.[fieldKey]).trim();
}

/** YAML with its keys marked for colour; the text content stays exactly the generated YAML. */
export function YamlText({ yaml }: { yaml: string }) {
    const lines = yaml.split('\n');
    return (
        <>
            {lines.map((line, index) => {
                const match = /^(\s*(?:- )?)([^\s:#][^:]*:)(.*)$/.exec(line);
                const end = index < lines.length - 1 ? '\n' : '';
                if (match === null) {
                    // eslint-disable-next-line react/no-array-index-key -- lines of a read-only text
                    return <Fragment key={index}>{`${line}${end}`}</Fragment>;
                }
                return (
                    // eslint-disable-next-line react/no-array-index-key -- lines of a read-only text
                    <Fragment key={index}>
                        {match[1]}
                        <span className="onboarding-yaml-key">{match[2]}</span>
                        {`${match[3]}${end}`}
                    </Fragment>
                );
            })}
        </>
    );
}

function CatalogPreview({ sets }: { sets: Record<string, SetValues[]> }) {
    const title = firstValue(sets, 'title');
    const description = firstValue(sets, 'description');
    const serviceId = firstValue(sets, 'serviceId');
    return (
        <div className="onboarding-preview-body" data-testid="catalog-preview">
            <p className="onboarding-kicker">How the service appears in the API Catalog</p>
            <div className="onboarding-catalog-card">
                <strong className={title === '' ? 'onboarding-placeholder' : undefined}>
                    {title === '' ? 'Service name' : title}
                </strong>
                <p className={description === '' ? 'onboarding-placeholder' : undefined}>
                    {description === '' ? 'The description appears here.' : description}
                </p>
                <code>{serviceId === '' ? 'service-id' : serviceId}</code>
            </div>
            <p className="onboarding-preview-note">
                Have the gateway path, the service path, the API ID and its version ready for the next step.
            </p>
        </div>
    );
}

function Address({ parts, testId }: { parts: AddressParts; testId: string }) {
    return (
        <code className="onboarding-address" data-testid={testId}>
            {parts.prefix}
            <mark>{parts.route}</mark>
            {parts.endpoint}
        </code>
    );
}

function RoutePreview({ sets }: { sets: Record<string, SetValues[]> }) {
    const [selectedRoute, setSelectedRoute] = useState(0);
    const [selectedInstance, setSelectedInstance] = useState(0);
    const [endpoint, setEndpoint] = useState('');
    const routes = sets[ROUTES_CATEGORY] ?? [];
    const instances = sets[INSTANCES_CATEGORY] ?? [];
    const routeIndex = Math.min(selectedRoute, Math.max(routes.length - 1, 0));
    const instanceIndex = Math.min(selectedInstance, Math.max(instances.length - 1, 0));
    const route = routes[routeIndex] ?? {};
    const mapping = mapRoute({
        serviceId: firstValue(sets, 'serviceId'),
        gatewayUrl: text(route.gatewayUrl),
        serviceRelativeUrl: text(route.serviceRelativeUrl),
        baseUrl: text(instances[instanceIndex]?.instanceBaseUrls),
        endpoint,
    });
    return (
        <div className="onboarding-preview-body" data-testid="route-preview">
            <p className="onboarding-kicker">Where a gateway request goes</p>
            {(routes.length > 1 || instances.length > 1) && (
                <div className="onboarding-preview-choices">
                    {routes.length > 1 && (
                        <div>
                            <label htmlFor="onboarding-preview-route">Route</label>
                            <select
                                id="onboarding-preview-route"
                                value={String(routeIndex)}
                                onChange={(event) => setSelectedRoute(Number(event.target.value))}
                            >
                                {routes.map((_, index) => (
                                    // eslint-disable-next-line react/no-array-index-key -- routes are numbered by position
                                    <option key={index} value={String(index)}>{`Route ${index + 1}`}</option>
                                ))}
                            </select>
                        </div>
                    )}
                    {instances.length > 1 && (
                        <div>
                            <label htmlFor="onboarding-preview-instance">Instance</label>
                            <select
                                id="onboarding-preview-instance"
                                value={String(instanceIndex)}
                                onChange={(event) => setSelectedInstance(Number(event.target.value))}
                            >
                                {instances.map((_, index) => (
                                    // eslint-disable-next-line react/no-array-index-key -- instances are numbered by position
                                    <option key={index} value={String(index)}>{`Instance ${index + 1}`}</option>
                                ))}
                            </select>
                        </div>
                    )}
                </div>
            )}
            <label className="onboarding-endpoint" htmlFor="onboarding-example-endpoint">
                Example endpoint
            </label>
            <input
                id="onboarding-example-endpoint"
                className="onboarding-endpoint-input"
                value={endpoint}
                placeholder="/items"
                spellCheck={false}
                autoComplete="off"
                onChange={(event) => setEndpoint(event.target.value)}
            />
            <ol className="onboarding-flow">
                <li>
                    <span className="onboarding-flow-title">Gateway</span>
                    <Address parts={mapping.gateway} testId="gateway-address" />
                </li>
                <li className="onboarding-flow-service">
                    <span className="onboarding-flow-title">Service instance</span>
                    <Address parts={mapping.service} testId="service-address" />
                </li>
            </ol>
            <p className="onboarding-preview-note">
                The gateway replaces the highlighted path and keeps the rest of the request. No request is sent.
            </p>
        </div>
    );
}

interface PreviewPanelProps {
    stepIndex: number;
    sets: Record<string, SetValues[]>;
    yaml: string;
}

/** Live preview next to the form: the catalog entry or the request mapping, and the draft YAML. */
export function PreviewPanel({ stepIndex, sets, yaml }: PreviewPanelProps) {
    const [showYaml, setShowYaml] = useState(false);
    const firstTab = stepIndex === 0 ? 'Catalog entry' : 'Request mapping';
    let body;
    if (showYaml) {
        body = (
            <pre className="onboarding-yaml onboarding-yaml-preview" data-testid="yaml-preview">
                <YamlText yaml={yaml} />
            </pre>
        );
    } else if (stepIndex === 0) {
        body = <CatalogPreview sets={sets} />;
    } else {
        body = <RoutePreview sets={sets} />;
    }
    return (
        <div className="onboarding-panel onboarding-preview">
            <div className="onboarding-tabs">
                <button type="button" aria-pressed={!showYaml} onClick={() => setShowYaml(false)}>
                    {firstTab}
                </button>
                <button type="button" aria-pressed={showYaml} onClick={() => setShowYaml(true)}>
                    YAML
                </button>
            </div>
            {body}
        </div>
    );
}
