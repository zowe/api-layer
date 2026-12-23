/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { Component, createRef } from 'react';
import { Box, Card, CardContent, Link, Step, StepButton, StepLabel, Stepper, Typography } from '@material-ui/core';
import * as YAML from 'yaml';
import { yamlFragmentOf } from '../../../actions/wizard-actions';
import ReportProblemIcon from '@material-ui/icons/ReportProblem';
import WizardInputsContainer from './WizardInputsContainer';
import YAMLVisualizerContainer from '../YAML/YAMLVisualizerContainer';

class WizardNavigation extends Component {
    constructor(props) {
        super(props);
        this.navigationRef = createRef();
        this.handleChange = this.handleChange.bind(this);
        this.returnNavs = this.returnNavs.bind(this);
    }

    componentDidMount() {
        this.revealActiveStep();
    }

    componentDidUpdate(previousProps) {
        if (previousProps.selectedCategory !== this.props.selectedCategory) {
            this.revealActiveStep();
        }
    }

    revealActiveStep() {
        const navigation = this.navigationRef.current;
        const activeStep = navigation?.querySelector('[aria-current="step"]');
        if (!activeStep) {
            return;
        }

        const navigationBounds = navigation.getBoundingClientRect();
        const stepBounds = activeStep.getBoundingClientRect();
        if (stepBounds.top < navigationBounds.top) {
            navigation.scrollTop += stepBounds.top - navigationBounds.top;
        } else if (stepBounds.bottom > navigationBounds.bottom) {
            navigation.scrollTop += stepBounds.bottom - navigationBounds.bottom;
        }
    }

    /**
     * React on a step being selected. The selected step lives in the store, so that the footer
     * buttons of the dialog and the stepper always agree on where the user is.
     * @param value number - index of the step to switch to
     */
    handleChange = (value) => {
        if (typeof value !== 'number') {
            return;
        }
        const navNamesArr = Object.keys(this.props.navsObj ?? {});
        if (this.props.selectedCategory < navNamesArr.length) {
            this.props.validateInput(navNamesArr[this.props.selectedCategory], false);
        }
        if (value === navNamesArr.length) {
            this.props.assertAuthorization();
            navNamesArr.forEach((navName) => {
                this.props.validateInput(navName, false);
            });
        }
        this.props.changeWizardCategory(value);
    };

    /**
     * Handles grouping of multiple categories under a single step
     * @returns {{}} object containing all the categories that should be under the specific step grouped under a bigger object
     */
    returnNavs() {
        const navs = {};
        let index = 0;
        this.props.inputData.forEach((category) => {
            if (!Array.isArray(navs[category.nav])) {
                navs[category.nav] = [];
            }
            if (category.help) {
                navs[category.nav].push(
                    <Card key={`card#${index}`} className="wizardCategoryInfo">
                        <CardContent>{category.help}</CardContent>
                        {category.helpUrl ? (
                            <CardContent>
                                <Link target="_blank" href={category.helpUrl.link}>
                                    {category.helpUrl.title}
                                </Link>
                            </CardContent>
                        ) : null}
                    </Card>
                );
            }
            navs[category.nav].push(<WizardInputsContainer key={`nav#${index}`} data={category} />);
            index += 1;
        });
        return navs;
    }

    a11yProps = (index) => ({
        id: `wizard-step-${index}`,
        'aria-controls': `wizard-step-panel-${index}`,
        'aria-current': index === this.props.selectedCategory ? 'step' : undefined,
    });

    /**
     * Creates a step for the category/categories, plus the closing step that shows the YAML.
     * A step is marked complete once it has been validated without leaving a mandatory field
     * empty, so the stepper doubles as the progress indicator the wizard used to lack.
     * @returns {unknown[]} the steps to be rendered
     */
    loadSteps = () => {
        const navsObj = this.props.navsObj ?? {};
        const steps = Object.keys(this.returnNavs()).map((name, index) => {
            const nav = navsObj[name] ?? {};
            const warn = Boolean(nav.warn);
            // Passing icon={undefined} would clear the step number that Step hands down, so only
            // name the property when there really is an icon to show.
            const problemIcon = warn
                ? { icon: <ReportProblemIcon aria-label="problem" className="wizardStepProblem" /> }
                : {};
            return (
                <Step key={`step#${index}`} completed={!nav.silent && !warn}>
                    <StepButton
                        {...this.a11yProps(index)}
                        {...problemIcon}
                        className="wizardStep"
                        onClick={() => this.handleChange(index)}
                    >
                        <StepLabel error={warn}>{name}</StepLabel>
                    </StepButton>
                </Step>
            );
        });
        const yamlIndex = steps.length;
        steps.push(
            <Step key={`step#${yamlIndex}`} completed={false}>
                <StepButton
                    {...this.a11yProps(yamlIndex)}
                    className="wizardStep"
                    onClick={() => this.handleChange(yamlIndex)}
                >
                    <StepLabel>YAML result</StepLabel>
                </StepButton>
            </Step>
        );
        return steps;
    };

    /**
     * What this step writes into the document, shown under its fields.
     * <p>
     * The whole document is a step of its own, one click away, and it is the thing the user leaves with: what is
     * hard to see is which field goes where, which is the question someone onboarding a service for the first time
     * actually has. Only the lines of the step on screen are shown, so that the fields keep their width and a
     * narrow dialog does not have to hold two columns.
     */
    renderStepYaml = (navName) => {
        let fragment;
        try {
            fragment = yamlFragmentOf(navName, this.props.inputData);
        } catch {
            // The document is built from a step that is still being filled in, which the builder is not written
            // for: a category can be half there. This is an aid beside the fields, so when it cannot be built
            // there is simply nothing to show - the YAML step, which is built from the whole, is unaffected.
            return null;
        }
        if (fragment === undefined || Object.keys(fragment).length === 0) {
            return null;
        }
        return (
            <Box className="wizardStepYaml" data-testid={`step-yaml-${navName}`}>
                <Typography className="wizardStepYamlLabel" component="p" variant="caption">
                    This step writes:
                </Typography>
                <pre>{YAML.stringify(fragment)}</pre>
            </Box>
        );
    };

    loadWizard = () => {
        const { selectedCategory } = this.props;
        const panels = Object.entries(this.returnNavs()).map(([navName, categoryArr], index) => (
            <div
                key={`panel#${index}`}
                role="region"
                hidden={selectedCategory !== index}
                id={`wizard-step-panel-${index}`}
                aria-labelledby={`wizard-step-${index}`}
            >
                {selectedCategory === index && (
                    <div className="wizardFieldsPanel">
                        {categoryArr}
                        {this.renderStepYaml(navName)}
                    </div>
                )}
            </div>
        ));
        const yamlIndex = panels.length;
        panels.push(
            <div
                key={`panel#${yamlIndex}`}
                role="region"
                hidden={selectedCategory !== yamlIndex}
                id={`wizard-step-panel-${yamlIndex}`}
                aria-labelledby={`wizard-step-${yamlIndex}`}
                className="wizardYamlPanel"
            >
                {selectedCategory === yamlIndex && <YAMLVisualizerContainer />}
            </div>
        );
        return panels;
    };

    render() {
        return (
            <div className="wizardLayout">
                <Stepper
                    id="wizard-navigation"
                    ref={this.navigationRef}
                    nonLinear
                    activeStep={this.props.selectedCategory}
                    orientation="vertical"
                >
                    {this.loadSteps()}
                </Stepper>
                {this.loadWizard()}
            </div>
        );
    }
}

export default WizardNavigation;
